package dk.buzzklima.app.portal;

import java.net.URI;

/** Steps of a sign-in for the help report. Only host names and page names, never the values in an address. */
final class Trace {
    static String redact(String url) {
        try {
            URI u = URI.create(url.split("[?#]", 2)[0]);
            StringBuilder b = new StringBuilder(u.getHost() == null ? "?" : u.getHost());
            for (String s : (u.getPath() == null ? "" : u.getPath()).split("/")) {
                if (s.isEmpty()) continue;
                boolean personal = s.contains("@") || s.contains("%") || s.length() > 40 || s.replaceAll("\\D", "").length() >= 4 || s.matches(".*[0-9a-fA-F-]{16,}.*");
                b.append('/').append(personal ? "*" : s);
            }
            return b.toString();
        } catch (RuntimeException e) { return "?"; }
    }

    static void add(Store s, String line) {
        String t = s.get("trace", "");
        if (!t.endsWith(line + "\n")) t += line + "\n";
        s.put("trace", t.length() > 4000 ? t.substring(t.length() - 4000) : t);
    }
}
