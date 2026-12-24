package dk.buzzklima.app.portal;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Read-only client for Volkswagen's EU Data Act portal. Sign-in happens in a WebView on VW's own pages. */
final class Portal {
    static final String DEFAULT_BASE = "https://eu-data-act.vwgroup-datahub.com";
    static final String AUTH_START = "/services/redirect/authentication?brand=VOLKSWAGEN_COMMERCIAL_VEHICLES&method=login";
    static final String CALLBACK = "/services/callbacklogin";
    static final String VEHICLES = "/proxy_api/consent/me/vehicles";
    static final String AGENT = "BuzzKlima/1.0";
    private static final int MAX_BYTES = 20_000_000;
    /** A sleeping car sends files with most values left out, so the newest battery level can be many files back. */
    private static final int MAX_DOWNLOADS = 100;
    /** Once the battery level is found, look only this much further for the range. */
    private static final int MORE_FOR_RANGE = 4;

    /** kind: auth, norequest, nodata, novehicle, throttled, network, portal */
    static final class Problem extends Exception {
        final String kind;
        Problem(String kind, String msg) { super(msg); this.kind = kind; }
    }

    private String base;
    private final Map<String, String> cookies = new LinkedHashMap<>();
    boolean cookiesChanged;

    Portal(String base, String cookieHeader) { this.base = base; this.cookies.putAll(parseCookies(cookieHeader)); }

    String base() { return base; }

    static Map<String, String> parseCookies(String header) {
        Map<String, String> m = new LinkedHashMap<>();
        if (header != null) for (String part : header.split(";")) {
            int i = part.indexOf('=');
            if (i > 0) m.put(part.substring(0, i).trim(), part.substring(i + 1).trim());
        }
        return m;
    }

    String cookieHeader() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : cookies.entrySet()) {
            if (b.length() > 0) b.append("; ");
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        return b.toString();
    }

    static boolean isPortalHost(String host) {
        if (host == null) return false;
        host = host.toLowerCase(Locale.ROOT);
        for (String d : new String[]{"vwgroup-datahub.com", "drivesomethinggreater.com"})
            if (host.equals(d) || host.endsWith("." + d)) return true;
        return false;
    }

    /** One failed answer from a busy portal is not worth telling the user about. */
    private byte[] get(String path, String... headers) throws Problem {
        for (int attempt = 0; ; attempt++) {
            try { return once(path, headers); }
            catch (Problem p) {
                if (attempt >= 2 || !(p.kind.equals("busy") || p.kind.equals("network"))) {
                    if (p.kind.equals("busy")) throw new Problem("portal", p.getMessage());
                    throw p;
                }
                try { Thread.sleep(pause * (attempt + 1)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw p; }
            }
        }
    }
    static long pause = 1500;

    /** An answer that must be JSON. A web page instead means the portal wants a new sign-in. */
    private String json(String path, String... headers) throws Problem {
        String t = text(get(path, headers));
        if (t.startsWith("<")) throw new Problem("auth", "The Volkswagen portal answered with a sign-in page");
        return t;
    }

    private byte[] once(String path, String... headers) throws Problem {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(base + path).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(20_000);
            c.setReadTimeout(45_000);
            c.setRequestProperty("User-Agent", AGENT);
            c.setRequestProperty("Accept", "*/*");
            c.setRequestProperty("Cookie", cookieHeader());
            for (int i = 0; i < headers.length; i += 2) c.setRequestProperty(headers[i], headers[i + 1]);
            int code = c.getResponseCode();
            List<String> set = c.getHeaderFields().get("Set-Cookie");
            if (code < 400 && set != null) for (String s : set) {
                Map<String, String> one = parseCookies(s.split(";", 2)[0]);
                for (Map.Entry<String, String> e : one.entrySet())
                    if (!e.getValue().isEmpty() && !e.getValue().equals(cookies.put(e.getKey(), e.getValue()))) cookiesChanged = true;
            }
            if (code == 401 || code == 403) throw new Problem("auth", "The Volkswagen sign-in has expired");
            if (code == 301 || code == 308) {
                String host = URI.create(base + path).resolve(c.getHeaderField("Location")).getHost();
                if (isPortalHost(host) && !("https://" + host).equals(base)) base = "https://" + host;
                throw new Problem("auth", "Volkswagen moved the data portal. Sign in again");
            }
            if (code >= 300 && code < 400) throw new Problem("auth", "The Volkswagen sign-in has expired");
            if (code == 429) throw new Problem("throttled", "Volkswagen asked the app to slow down");
            if (code >= 400) throw new Problem(code == 404 ? "missing" : code >= 500 ? "busy" : "portal", "The Volkswagen portal answered with error " + code);
            try (InputStream in = c.getInputStream()) { return read(in); }
        } catch (IOException | IllegalArgumentException | NullPointerException e) {
            throw new Problem("network", "Can't reach the Volkswagen portal");
        } finally {
            if (c != null) c.disconnect();
        }
    }

    static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        for (int n; (n = in.read(buf)) > 0; ) {
            out.write(buf, 0, n);
            if (out.size() > MAX_BYTES) throw new IOException("too large");
        }
        return out.toByteArray();
    }

    static String unzipJson(byte[] zip) throws IOException {
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; )
                if (e.getName().toLowerCase(Locale.ROOT).endsWith(".json")) return new String(read(z), StandardCharsets.UTF_8);
        }
        throw new IOException("no json");
    }

    private static String text(byte[] b) { return new String(b, StandardCharsets.UTF_8).trim(); }

    static void findVins(Object node, Map<String, String> out) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            String vin = o.optString("vin", o.optString("vehicleIdentificationNumber"));
            if (vin.length() == 17 && !out.containsKey(vin))
                out.put(vin, o.optString("vehicleNickname", o.optString("nickname", o.optString("modelName", ""))));
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) findVins(o.opt(it.next()), out);
        } else if (node instanceof JSONArray) {
            for (int i = 0; i < ((JSONArray) node).length(); i++) findVins(((JSONArray) node).opt(i), out);
        }
    }

    private static long created(JSONObject f) {
        long t = Dataset.time(f.optString("createdOn"));
        if (t > 0) return t;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{4})(\\d\\d)(\\d\\d)(\\d\\d)(\\d\\d)(\\d\\d)").matcher(f.optString("name"));
        return m.find() ? Dataset.time(m.group(1) + "-" + m.group(2) + "-" + m.group(3) + "T" + m.group(4) + ":" + m.group(5) + ":" + m.group(6) + "Z") : 0;
    }

    private String identifier(String vin) throws Problem {
        try {
            JSONObject m = new JSONObject(json("/proxy_api/euda-apim/datarequest/vehicles/" + vin + "/metadata/partial"));
            String id = m.optString("Identifier", m.optString("identifier"));
            if (!id.isEmpty()) return id;
        } catch (JSONException ignored) {
        } catch (Problem p) {
            if (!p.kind.equals("missing")) throw p;
        }
        throw new Problem("norequest", "The 15-minute data request isn't switched on yet");
    }

    private Map<String, String> vehicles() throws Problem {
        String body = json(VEHICLES + "?viewPosition=FRONT_LEFT");
        Map<String, String> vins = new LinkedHashMap<>();
        try { findVins(body.startsWith("[") ? new JSONArray(body) : new JSONObject(body), vins); }
        catch (JSONException e) { throw new Problem("portal", "The Volkswagen portal sent a car list the app can't read"); }
        if (vins.isEmpty()) throw new Problem("novehicle", "No car is linked to this Volkswagen account on the portal");
        return vins;
    }

    /**
     * Returns an updated copy of {@code old}: {vin, vins, id, last, soc, socAt, range, ...}. Without "soc" the
     * car hasn't sent a battery level yet; "files", "empty", "read" and "names" then tell what was there.
     */
    JSONObject fetch(JSONObject old) throws Problem {
        try {
            JSONObject snap = new JSONObject(old.toString());
            String vin = snap.optString("vin"), id = snap.optString("id");
            boolean cached = !vin.isEmpty() && !id.isEmpty();
            if (vin.isEmpty()) {
                Map<String, String> vins = vehicles();
                // With several cars, take the first one that shares data.
                Problem none = null;
                for (String v : vins.keySet()) {
                    try { id = identifier(v); vin = v; break; }
                    catch (Problem p) { if (!p.kind.equals("norequest")) throw p; none = p; }
                }
                if (vin.isEmpty()) throw none;
                snap.put("vin", vin);
                snap.put("vins", new JSONObject(vins));
            } else if (!cached) id = identifier(vin);
            String body;
            try { body = list(vin, id); }
            catch (Problem p) {
                if (!cached || !(p.kind.equals("missing") || p.kind.equals("portal"))) throw p;
                String now = identifier(vin); // the data request was probably recreated
                if (now.equals(id)) throw p;
                id = now;
                body = list(vin, id);
            }
            snap.put("id", id);

            JSONArray files = body.startsWith("[") ? new JSONArray(body) : new JSONObject(body).optJSONArray("files");
            List<JSONObject> usable = new ArrayList<>();
            int empty = 0;
            for (int i = 0; files != null && i < files.length(); i++) {
                JSONObject f = files.optJSONObject(i);
                if (f == null || f.optString("name").isEmpty()) continue;
                if (f.optString("name").endsWith("_no_content_found.zip")) empty++; else usable.add(f);
            }
            usable.sort((a, b) -> Long.compare(created(b), created(a)));

            String last = snap.optString("last");
            JSONObject fresh = new JSONObject();
            java.util.TreeSet<String> names = new java.util.TreeSet<>();
            int n = 0, read = 0, foundAt = -1;
            for (JSONObject f : usable) {
                String name = f.optString("name");
                if (name.equals(last) || n >= MAX_DOWNLOADS || (fresh.has("soc") && (fresh.has("range") || n - foundAt > MORE_FOR_RANGE))) break;
                n++;
                try {
                    byte[] zip = get("/proxy_api/euda-apim/datadelivery/vehicles/" + vin + "/" + enc(id) + "/download", "filename", name, "type", "partial");
                    Dataset d = Dataset.parse(unzipJson(zip));
                    d.fill(fresh, created(f));
                    if (!fresh.has("soc")) d.names(names);
                    read++;
                } catch (IOException | JSONException ignored) {
                } catch (Problem p) {
                    // One bad file must not hide the others, and a level already found is worth keeping.
                    if (fresh.has("soc")) break;
                    if (!p.kind.equals("missing") && !p.kind.equals("portal")) throw p;
                }
                if (fresh.has("soc") && foundAt < 0) foundAt = n;
            }
            // If nothing could be read, the same files are tried again next time.
            if (read > 0) snap.put("last", usable.get(0).optString("name"));
            snap.put("files", usable.size()); snap.put("empty", empty); snap.put("read", read);
            if (!names.isEmpty()) snap.put("names", String.join(", ", names));
            // An older battery reading must never replace a newer one.
            if (fresh.has("soc") && fresh.optLong("socAt") < snap.optLong("socAt")) { fresh.remove("soc"); fresh.remove("socAt"); }
            for (java.util.Iterator<String> it = fresh.keys(); it.hasNext(); ) { String k = it.next(); snap.put(k, fresh.get(k)); }
            if (snap.has("soc")) snap.remove("names");
            return snap;
        } catch (JSONException e) {
            throw new Problem("portal", "The Volkswagen portal sent something the app can't read");
        }
    }

    private String list(String vin, String id) throws Problem {
        return json("/proxy_api/euda-apim/datadelivery/vehicles/" + vin + "/" + enc(id) + "/list", "type", "partial", "traceid", "buzzklima-" + UUID.randomUUID());
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }
}
