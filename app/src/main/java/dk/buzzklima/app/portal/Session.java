package dk.buzzklima.app.portal;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Portal session: watches a WebView for a finished sign-in, renews it quietly, and fetches data. */
final class Session {
    private static final Object LOCK = new Object();

    /** Follows a sign-in and reports once the portal has handed out a new session. */
    static class Watcher extends WebViewClient {
        private final String base, before;
        private final Runnable done;
        private boolean callback, finished;

        Watcher(Context c, Runnable done) {
            base = new Store(c).get("base", Portal.DEFAULT_BASE);
            before = token(base);
            this.done = done;
        }

        static String token(String base) {
            return Portal.parseCookies(CookieManager.getInstance().getCookie(base + Portal.VEHICLES)).get("access_token");
        }

        private void check(WebView v, String url) {
            if (finished || url == null) return;
            Trace.add(new Store(v.getContext()), Trace.redact(url));
            Uri u = Uri.parse(url);
            if (!"https".equals(u.getScheme()) || !Portal.isPortalHost(u.getHost())) return;
            String path = u.getPath() == null ? "" : u.getPath();
            if (path.startsWith(Portal.CALLBACK)) { callback = true; }
            String here = "https://" + u.getHost(), now = token(here);
            if (now == null || now.isEmpty() || !(callback && !path.startsWith(Portal.CALLBACK) || !now.equals(before))) return;
            finished = true;
            Trace.add(new Store(v.getContext()), "session received");
            v.stopLoading();
            Store s = new Store(v.getContext());
            s.put("base", here);
            s.remove("conn");
            s.saveSession(CookieManager.getInstance().getCookie(here + Portal.VEHICLES));
            CookieManager.getInstance().flush();
            done.run();
        }

        @Override public boolean shouldOverrideUrlLoading(WebView v, android.webkit.WebResourceRequest r) {
            if (r.isForMainFrame()) {
                check(v, r.getUrl().toString());
                return finished || !"https".equals(r.getUrl().getScheme());
            }
            return false;
        }
        @Override public void onPageStarted(WebView v, String url, Bitmap icon) { check(v, url); }
        @Override public void onPageFinished(WebView v, String url) { check(v, url); }
    }

    @SuppressLint("SetJavaScriptEnabled")
    static void prepare(WebView w) {
        w.getSettings().setJavaScriptEnabled(true);
        w.getSettings().setDomStorageEnabled(true);
        w.getSettings().setAllowFileAccess(false);
        w.getSettings().setAllowContentAccess(false);
        w.getSettings().setUserAgentString(w.getSettings().getUserAgentString() + " " + Portal.AGENT);
        CookieManager.getInstance().setAcceptCookie(true);
    }

    static void open(Context c, WebView w) {
        String base = new Store(c).get("base", Portal.DEFAULT_BASE);
        Map<String, String> h = Collections.singletonMap("Referer", base + "/de/en/login.html");
        w.loadUrl(base + Portal.AUTH_START, h);
    }

    /** Tries to renew without the user, using Volkswagen's own "still signed in" cookie. Not on the main thread. */
    static boolean renew(Context c) {
        CountDownLatch latch = new CountDownLatch(1);
        boolean[] ok = {false};
        WebView[] w = {null};
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> {
            try {
                w[0] = new WebView(c.getApplicationContext());
                prepare(w[0]);
                w[0].setWebViewClient(new Watcher(c, () -> { ok[0] = true; latch.countDown(); }));
                open(c, w[0]);
            } catch (RuntimeException e) { latch.countDown(); }
        });
        try { latch.await(45, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        main.post(() -> { if (w[0] != null) { w[0].stopLoading(); w[0].destroy(); } });
        Trace.add(new Store(c), ok[0] ? "quiet renewal worked" : "quiet renewal failed");
        new Store(c).put("renew", ok[0] ? "yes" : "no");
        return ok[0];
    }

    /** Fetches the newest data, saves it and returns "ok" or the kind of problem. Not on the main thread. */
    static String fetch(Context c) {
        synchronized (LOCK) {
            Store s = new Store(c);
            String status = "ok", msg = "";
            if (s.session() == null) { status = "auth"; msg = "The saved sign-in can't be read"; }
            else for (int attempt = 0; attempt < 2; attempt++) {
                String cookies = s.session();
                Portal p = new Portal(s.get("base", Portal.DEFAULT_BASE), cookies);
                try {
                    JSONObject snap = p.fetch(s.json("snap"));
                    // The user may have signed out while this was running.
                    if (s.get("session", null) == null) return "signedout";
                    s.put("snap", snap.toString());
                    status = snap.has("soc") ? "ok" : snap.optInt("files") > 0 ? "nolevel" : "nodata"; msg = "";
                } catch (Portal.Problem e) { status = e.kind; msg = e.getMessage(); }
                s.put("base", p.base());
                if (p.cookiesChanged && !status.equals("auth") && s.session() != null) s.saveSession(p.cookieHeader());
                if (!status.equals("auth") || attempt == 1 || !renew(c)) break;
            }
            Trace.add(s, "result: " + status + (msg.isEmpty() ? "" : " (" + msg + ")"));
            try {
                s.put("conn", new JSONObject().put("status", status).put("msg", msg).put("at", System.currentTimeMillis()).toString());
            } catch (JSONException ignored) { }
            return status;
        }
    }

    /** The portal page may have renewed the session, which can make the saved one useless. */
    static void keepNewest(Context c) {
        Store s = new Store(c);
        String base = s.get("base", Portal.DEFAULT_BASE), now = Watcher.token(base);
        if (now != null && !now.isEmpty() && s.get("session", null) != null)
            s.saveSession(CookieManager.getInstance().getCookie(base + Portal.VEHICLES));
    }

    static void signOut(Context c) {
        new Store(c).remove("session", "snap", "conn", "renew", "base", "trace", "applied");
        CookieManager.getInstance().removeAllCookies(null);
        CookieManager.getInstance().flush();
        android.webkit.WebStorage.getInstance().deleteAllData();
    }
}
