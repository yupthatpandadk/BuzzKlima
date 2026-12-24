package dk.buzzklima.app.portal;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import dk.buzzklima.app.R;

/** Shows Volkswagen's own sign-in page, or the portal itself, with the real address on top. */
public class LoginActivity extends Activity {
    private static final int GROUND = 0xFF0D1524, SOFT = 0xFF8D9AB2, AMBER = 0xFFF2A33A;
    private WebView web;
    private TextView address;
    private LinearLayout offline;
    private boolean portal;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        portal = getIntent().getBooleanExtra("portal", false);
        LinearLayout root = column();
        root.setBackgroundColor(GROUND);
        root.setOnApplyWindowInsetsListener((v, in) -> { Insets.pad(v, in); return in; });

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(20), dp(4), dp(4), dp(4));
        LinearLayout names = column();
        TextView title = text(getString(portal ? R.string.portal_page : R.string.portal_sign_in), 17, Color.WHITE);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        names.addView(title);
        address = text("", 13, SOFT);
        address.setSingleLine();
        names.addView(address);
        bar.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(button(getString(portal ? R.string.done : R.string.cancel), v -> { setResult(portal ? RESULT_OK : RESULT_CANCELED); finish(); }));
        root.addView(bar);

        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(ColorStateList.valueOf(AMBER));
        root.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        FrameLayout page = new FrameLayout(this);
        web = new WebView(this);
        web.setBackgroundColor(Color.WHITE);
        Session.prepare(web);
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView v, int p) { progress.setProgress(p); progress.setVisibility(p < 100 ? View.VISIBLE : View.INVISIBLE); }
        });
        web.setWebViewClient(portal ? new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return !"https".equals(r.getUrl().getScheme()); }
            @Override public void onPageStarted(WebView v, String url, Bitmap i) { show(url); }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) { failed(r); }
        } : new Session.Watcher(this, () -> { setResult(RESULT_OK); finish(); }) {
            @Override public void onPageStarted(WebView v, String url, Bitmap i) { show(url); super.onPageStarted(v, url, i); }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) { failed(r); }
        });
        page.addView(web);
        offline = column();
        offline.setGravity(Gravity.CENTER);
        offline.setPadding(dp(32), dp(32), dp(32), dp(32));
        offline.setBackgroundColor(GROUND);
        offline.setClickable(true);
        TextView t = text(getString(R.string.portal_offline), 22, Color.WHITE);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        offline.addView(t);
        TextView d = text(getString(R.string.portal_offline_sub), 16, SOFT);
        d.setPadding(0, dp(8), 0, dp(16));
        offline.addView(d);
        offline.addView(button(getString(R.string.try_again), v -> { offline.setVisibility(View.GONE); start(); }));
        offline.setVisibility(View.GONE);
        page.addView(offline);
        root.addView(page, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        if (!portal) { new Store(this).remove("trace"); Trace.add(new Store(this), "sign-in opened"); }
        start();
    }

    private void start() {
        if (portal) web.loadUrl(new Store(this).get("base", Portal.DEFAULT_BASE) + "/de/en/user.html");
        else Session.open(this, web);
    }

    private void failed(WebResourceRequest r) {
        if (!r.isForMainFrame() || isFinishing()) return;
        Trace.add(new Store(this), "page failed: " + Trace.redact(r.getUrl().toString()));
        offline.setVisibility(View.VISIBLE);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private TextView text(String s, int size, int color) { TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); return t; }
    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
        b.setText(s); b.setAllCaps(false); b.setTextSize(16); b.setTextColor(AMBER); b.setOnClickListener(l);
        return b;
    }

    private void show(String url) {
        String h = Uri.parse(url).getHost();
        address.setText(h == null ? "" : h);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { if (web.canGoBack()) web.goBack(); else super.onBackPressed(); }
    @Override protected void onDestroy() { if (portal) Session.keepNewest(this); ((ViewGroup) web.getParent()).removeView(web); web.destroy(); super.onDestroy(); }
}
