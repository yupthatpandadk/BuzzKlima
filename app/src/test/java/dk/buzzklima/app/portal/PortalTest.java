package dk.buzzklima.app.portal;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class PortalTest {
    static final String VIN = "WV2ZZZEB1PH000001";
    static String pt(String key, String name, String value, String at) {
        return "{\"key\":\"" + key + "\",\"dataFieldName\":\"" + name + "\",\"value\":\"" + value + "\"" + (at == null ? "" : ",\"timestampUtc\":\"" + at + "\"") + "}";
    }
    static String ds(String... p) { return "{\"vin\":\"" + VIN + "\",\"Data\":[" + String.join(",", p) + "]}"; }
    static JSONObject fill(String... p) throws Exception { JSONObject o = new JSONObject(); Dataset.parse(ds(p)).fill(o, 5); return o; }

    @Test public void readsNewestSocAndIgnoresChargeStartCopy() throws Exception {
        JSONObject o = fill(pt("a", "battery_state_report.soc", "61", "2026-12-24T20:00:00Z"), pt("b", "battery_state_report.soc", "58", "2026-12-24T21:00:00Z"),
                pt("93b55324-6628-36df-8f76-8eba797fc59c", "battery_state_report.soc", "20", "2026-12-24T22:00:00Z"));
        assertEquals(58, o.getDouble("soc"), 0);
        assertEquals(Dataset.time("2026-12-24T21:00:00Z"), o.getLong("socAt"));
        assertEquals(Dataset.time("2026-12-24T21:00:00Z"), Dataset.time("2026-12-24T22:00:00+01:00"));
        assertEquals(1766600000000L, Dataset.time("1766600000000"));
    }
    @Test public void convertsUnitsAndDropsBadValues() throws Exception {
        JSONObject o = fill(pt("a", "outside_temperature", "2752", null), pt("b", "energy_contents.maximal_energy_content.physical", "772.5", null),
                pt("c", "estimatedcruisingrangeprimary.value", "100", null), pt("d", "estimatedcruisingrangeprimary.unit", "MILES", null),
                pt("e", "climatisation_state", "CLIMATISATION_STATE_HEATING", null), pt("f", "charging_state_report.current_charge_state", "2", null),
                pt("g", "range", "4294967294", null), pt("h", "battery_level_HV.value", "66", null), pt("i", "car_captured_time", "2026-12-24T19:00:00Z", null));
        assertEquals(2.1, o.getDouble("outside"), .051); assertEquals(77.25, o.getDouble("capacity"), .001); assertEquals(161, o.getInt("range"));
        assertEquals("heating", o.getString("climate")); assertTrue(o.getBoolean("charging")); assertEquals(66, o.getDouble("soc"), 0);
        assertEquals(Dataset.time("2026-12-24T19:00:00Z"), o.getLong("socAt"));
    }
    @Test public void asksAtSensibleTimes() {
        long now = 1_000_000_000L, min = 60_000L;
        assertFalse(due(false, "", 0, now, true));
        assertTrue(due(true, "", 0, now, true));
        assertFalse(due(true, "ok", now - 5 * min, now, true));
        assertTrue(due(true, "ok", now - 10 * min, now, false));
        assertTrue(due(true, "norequest", now - min, now, true));    // back from the portal
        assertFalse(due(true, "norequest", now - min, now, false));  // but not every minute
        assertFalse(due(true, "auth", 0, now, true));                // only the user can fix that
    }
    static boolean due(boolean in, String status, long at, long now, boolean opened) {
        return PortalDue.INSTANCE.check(in, status, at, now, opened);
    }

    @Test public void helpReportLeavesOutPersonalParts() {
        assertEquals("identity.vwgroup.io/signin-service/v1/*/login/identifier", Trace.redact("https://identity.vwgroup.io/signin-service/v1/9b58543e-1c15-4193-91d5-8a14145bebb0@apps_vw-dilab_com/login/identifier?relayState=secret"));
        assertEquals("a.b/user/*", Trace.redact("https://a.b/user/me@mail.dk#x"));
        assertEquals("a.b/vehicles/*/list", Trace.redact("https://a.b/vehicles/WV2ZZZEB1PH000001/list"));
        assertEquals("?", Trace.redact("not a url"));
    }

    static byte[] zip(String json) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(b)) { z.putNextEntry(new ZipEntry("x.json")); z.write(json.getBytes("UTF-8")); }
        return b.toByteArray();
    }
    static final class Reply { final int code; final byte[] body; Reply(int c, byte[] b) { code = c; body = b; } }
    interface Handler { Reply answer(String path, Map<String, String> headers); }
    /** One request per connection is all these tests need. */
    static final class Server {
        final ServerSocket socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Server(Handler h) throws Exception {
            Thread t = new Thread(() -> {
                while (!socket.isClosed()) try (Socket c = socket.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream()));
                    String path = in.readLine().split(" ")[1].split("\\?")[0];
                    Map<String, String> headers = new HashMap<>();
                    for (String l; !(l = in.readLine()).isEmpty(); ) headers.put(l.substring(0, l.indexOf(':')).toLowerCase(Locale.ROOT), l.substring(l.indexOf(':') + 1).trim());
                    Reply r = h.answer(path, headers);
                    OutputStream out = c.getOutputStream();
                    out.write(("HTTP/1.1 " + r.code + " x\r\nContent-Length: " + r.body.length + "\r\nConnection: close\r\n\r\n").getBytes());
                    out.write(r.body); out.flush();
                } catch (Exception ignored) { }
            });
            t.setDaemon(true); t.start();
        }
    }
    /** A stand-in for the portal that insists on the same headers as the real one. */
    @Test public void fetchesThroughAPretendPortal() throws Exception {
        List<String> got = new ArrayList<>();
        int[] deny = {0}; boolean[] request = {false};
        Portal.pause = 1;
        Server srv = new Server((p, h) -> {
            String file = h.get("filename");
            got.add(p.substring(p.lastIndexOf('/') + 1) + (file == null ? "" : ":" + file));
            byte[] r = new byte[0]; int code = 200;
            try {
                if (deny[0] != 0 || !"access_token=t; other=1".equals(h.get("cookie"))) code = deny[0] == 0 ? 401 : deny[0];
                else if (p.endsWith("/me/vehicles")) r = ("{\"vehicles\":[{\"vin\":\"" + VIN + "\",\"vehicleNickname\":\"Bus\"}]}").getBytes();
                else if (p.endsWith("/metadata/partial")) { if (request[0]) r = "{\"Identifier\":\"id-1\"}".getBytes(); else code = 404; }
                else if (!"partial".equals(h.get("type"))) code = 500;
                else if (p.endsWith("/id-1/list")) r = ("[{\"name\":\"old.zip\",\"createdOn\":\"2026-12-24T20:00:00Z\"},{\"name\":\"q_no_content_found.zip\",\"createdOn\":\"2026-12-24T21:00:00Z\"},"
                        + "{\"name\":\"new.zip\",\"createdOn\":\"2026-12-24T20:30:00Z\"}]").getBytes();
                else if ("new.zip".equals(file)) r = zip(ds(pt("a", "outdoor_temperature", "3.5", null)));
                else if ("old.zip".equals(file)) r = zip(ds(pt("a", "battery_state_report.soc", "71", "2026-12-24T19:55:00Z"), pt("b", "range", "230", null), pt("c", "outdoor_temperature", "9", null)));
            } catch (Exception e) { code = 599; }
            return new Reply(code, r);
        });
        try {
            String base = "http://127.0.0.1:" + srv.socket.getLocalPort();
            Portal p = new Portal(base, "access_token=t; other=1");
            try { p.fetch(new JSONObject()); fail(); } catch (Portal.Problem e) { assertEquals("norequest", e.kind); }
            request[0] = true;
            JSONObject s = p.fetch(new JSONObject());
            assertEquals(71, s.getDouble("soc"), 0); assertEquals(230, s.getInt("range")); assertEquals(3.5, s.getDouble("outside"), 0);
            assertEquals("Bus", s.getJSONObject("vins").getString(VIN));
            got.clear();
            assertEquals(71, p.fetch(s).getDouble("soc"), 0);
            assertEquals("[list]", got.toString()); // nothing new, so nothing downloaded again
            for (Object[] c : new Object[][]{{401, "auth"}, {429, "throttled"}, {503, "portal"}}) {
                deny[0] = (int) c[0];
                try { p.fetch(s); fail(); } catch (Portal.Problem e) { assertEquals(c[1], e.kind); }
            }
            deny[0] = 0;
            try { new Portal(base, "access_token=old").fetch(s); fail(); } catch (Portal.Problem e) { assertEquals("auth", e.kind); }
        } finally { srv.socket.close(); }
        try { new Portal("http://127.0.0.1:1", "a=b").fetch(new JSONObject()); fail(); } catch (Portal.Problem e) { assertEquals("network", e.kind); }
    }

    /** Parked since yesterday: many files, a broken one, and the battery level only in an old one. Two cars, one shared. */
    @Test public void findsTheLevelFarBackInASleepingCarsFiles() throws Exception {
        Portal.pause = 1;
        String other = "WVWZZZE1ZNP000002";
        int[] busy = {2}; boolean[] html = {false}, level = {true};
        Server srv = new Server((p, h) -> {
            try {
                if (html[0]) return new Reply(200, "<html>sign in</html>".getBytes());
                if (busy[0]-- > 0) return new Reply(503, new byte[0]);
                if (p.endsWith("/me/vehicles")) return new Reply(200, ("[{\"vin\":\"" + other + "\"},{\"vin\":\"" + VIN + "\"}]").getBytes());
                if (p.endsWith(other + "/metadata/partial")) return new Reply(404, new byte[0]);
                if (p.endsWith("/metadata/partial")) return new Reply(200, "{\"Identifier\":\"id-1\"}".getBytes());
                if (p.endsWith("/list")) {
                    StringBuilder b = new StringBuilder("[");
                    for (int i = 10; i < 50; i++) b.append(i == 10 ? "" : ",").append("{\"name\":\"").append(i).append(".zip\",\"createdOn\":\"2026-12-24T10:").append(i).append(":00Z\"}");
                    return new Reply(200, b.append("]").toString().getBytes());
                }
                String f = h.get("filename");
                if (f.equals("48.zip")) return new Reply(404, new byte[0]);
                if (f.equals("12.zip") && level[0]) return new Reply(200, zip(ds(pt("a", "battery_level_HV.value", "57", "2026-12-24T10:11:00Z"))));
                return new Reply(200, zip(ds(pt("z", "battery_state_report.soc", "", null), pt("q", "mileage.value", "1", null))));
            } catch (Exception e) { return new Reply(500, new byte[0]); }
        });
        try {
            String base = "http://127.0.0.1:" + srv.socket.getLocalPort();
            JSONObject s = new Portal(base, "a=b").fetch(new JSONObject());
            assertEquals(VIN, s.getString("vin")); assertEquals(57, s.getDouble("soc"), 0); assertFalse(s.has("names"));
            level[0] = false;
            s = new Portal(base, "a=b").fetch(new JSONObject());
            assertFalse(s.has("soc")); assertEquals(40, s.getInt("files")); assertEquals(39, s.getInt("read"));
            assertEquals("battery_state_report.soc (empty)", s.getString("names"));
            html[0] = true;
            try { new Portal(base, "a=b").fetch(new JSONObject()); fail(); } catch (Portal.Problem e) { assertEquals("auth", e.kind); }
        } finally { srv.socket.close(); }
    }
}
