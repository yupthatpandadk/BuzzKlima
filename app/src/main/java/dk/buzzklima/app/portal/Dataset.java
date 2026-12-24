package dk.buzzklima.app.portal;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Reads one EU Data Act delivery: {"vin": "...", "Data": [{key, dataFieldName, value, timestampUtc}]}. */
final class Dataset {
    /** Bare "value" field that only its key identifies as the primary range, always in km. */
    private static final String KEY_RANGE = "0ca40e18-0564-3eda-bcc0-7aee9ef44f04";
    /** Copies of the SoC field that mean "SoC when charging started", not the current one. */
    private static final Set<String> SOC_AT_CHARGE_START = new HashSet<>(Arrays.asList(
            "93b55324-6628-36df-8f76-8eba797fc59c", "7bddd5e7-43a4-3878-bd63-9502782f77a5",
            "bd4b6d50-b574-31e6-8141-8787ca5fec8c"));

    static final class Point {
        String key, name, value;
        long at; // epoch ms, 0 when the field has no time of its own
    }

    private final List<Point> points = new ArrayList<>();
    private long capturedAt;

    static Dataset parse(String json) throws JSONException {
        Dataset d = new Dataset();
        JSONArray data = new JSONObject(json).optJSONArray("Data");
        long newest = 0;
        for (int i = 0; data != null && i < data.length(); i++) {
            JSONObject o = data.optJSONObject(i);
            if (o == null || o.optString("key").isEmpty()) continue;
            Point p = new Point();
            p.key = o.optString("key");
            p.name = o.optString("dataFieldName");
            p.value = o.isNull("value") ? "" : o.optString("value").trim();
            p.at = time(o.isNull("timestampUtc") ? "" : o.optString("timestampUtc"));
            d.points.add(p);
            newest = Math.max(newest, p.at);
            if (p.name.equals("car_captured_time") || p.name.equals("profile_state_report.car_captured_time"))
                d.capturedAt = Math.max(d.capturedAt, time(p.value));
        }
        if (d.capturedAt == 0) d.capturedAt = newest;
        return d;
    }

    static long time(String s) {
        if (s == null || s.trim().isEmpty()) return 0;
        s = s.trim();
        try {
            if (s.matches("\\d{12,}")) return Long.parseLong(s);
            if (s.matches(".*([+-]\\d\\d:?\\d\\d)$")) return OffsetDateTime.parse(s).toInstant().toEpochMilli();
            return Instant.parse(s.endsWith("Z") ? s : s + "Z").toEpochMilli();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** Freshest usable reading of a field; ties go to the smallest key so the choice is stable. */
    Point find(String name) {
        Point best = null;
        for (Point p : points) {
            if (!p.name.equals(name) || p.value.isEmpty()) continue;
            if (name.equals("battery_state_report.soc") && SOC_AT_CHARGE_START.contains(p.key)) continue;
            if (best == null || p.at > best.at || (p.at == best.at && p.key.compareTo(best.key) < 0)) best = p;
        }
        return best;
    }

    static Double num(Point p) {
        if (p == null) return null;
        try {
            double v = Double.parseDouble(p.value);
            // The portal sends integer maxima for "no reading".
            if (v == 2147483647d || v == 4294967294d || v == 4294967295d || Double.isNaN(v)) return null;
            return v;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Double num(String name) { return num(find(name)); }

    private Double first(String... names) {
        for (String n : names) { Double v = num(n); if (v != null) return v; }
        return null;
    }

    private static boolean in(Double v, double lo, double hi) { return v != null && v >= lo && v <= hi; }

    /** Names, never values, of fields about the battery: shows in a help report why no level was found. */
    void names(java.util.Set<String> out) {
        for (Point p : points)
            if (out.size() < 40 && p.name.toLowerCase(java.util.Locale.ROOT).matches(".*(soc|charge|battery|range|energy_content).*"))
                out.add(p.name + (p.value.isEmpty() ? " (empty)" : ""));
    }

    /** Fills only the fields that {@code out} does not have yet, so newer deliveries win. */
    void fill(JSONObject out, long createdOn) throws JSONException {
        long fallback = capturedAt > 0 ? capturedAt : createdOn;
        if (!out.has("soc")) for (String n : new String[]{"battery_state_report.soc", "battery_level_HV.value", "state_of_charge", "hv_soc"}) {
            Point p = find(n);
            Double v = num(p);
            if (in(v, 0, 100)) { out.put("soc", v); out.put("socAt", p.at > 0 ? p.at : fallback); break; }
        }
        if (!out.has("range")) {
            Double r = first("range", "cruising_range_primary_engine", "cruising_range_combined");
            if (r == null) {
                r = num("estimatedcruisingrangeprimary.value");
                Point u = find("estimatedcruisingrangeprimary.unit");
                if (r != null && u != null && u.value.toUpperCase(java.util.Locale.ROOT).startsWith("MILE")) r *= 1.609344;
            }
            if (r == null) for (Point p : points) if (p.key.equals(KEY_RANGE)) r = num(p);
            if (in(r, 0, 900)) out.put("range", Math.round(r));
        }
        if (!out.has("outside")) {
            Double t = num("outside_temperature"); // tenths of a kelvin
            if (t != null) t = t / 10 - 273.15;
            if (t == null) t = first("outdoor_temperature.outdoor_temperature", "outdoor_temperature");
            if (in(t, -60, 60)) out.put("outside", Math.round(t * 10) / 10.0);
        }
        if (!out.has("cabin")) {
            Point state = find("in_cabin_temperature.measurement_state");
            Double t = num("in_cabin_temperature.temperature");
            if (in(t, -60, 90) && (state == null || state.value.equals("MEASUREMENT_STATE_VALID"))) out.put("cabin", t);
        }
        if (!out.has("climate")) {
            Point p = find("climatisation_state");
            if (p != null) {
                String s = p.value.toLowerCase(java.util.Locale.ROOT).replace("climatisation_state_", "").replace("_", "");
                if (s.startsWith("heating")) out.put("climate", "heating");
                else if (s.equals("cooling") || s.equals("ventilation") || s.equals("off")) out.put("climate", s);
            }
        }
        if (!out.has("charging")) {
            Point p = find("charging_state_report.current_charge_state");
            if (p == null) p = find("charging_state");
            if (p != null) {
                String s = p.value.toUpperCase(java.util.Locale.ROOT);
                out.put("charging", s.equals("2") || s.equals("CHARGE_STATE_CHARGING_HV_BATTERY") || s.equals("CHARGINGHVBATTERY"));
            }
        }
        if (!out.has("capacity")) {
            Point best = null;
            for (Point p : points)
                if (p.name.startsWith("energy_contents.maximal_energy_content") && num(p) != null
                        && (best == null || p.key.compareTo(best.key) < 0)) best = p;
            Double v = num(best); // tenths of a kWh
            if (v != null && in(v / 10, 40, 100)) out.put("capacity", v / 10);
        }
    }
}
