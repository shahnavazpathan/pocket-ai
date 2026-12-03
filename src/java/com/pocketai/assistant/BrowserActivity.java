package com.pocketai.assistant;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** The built-in browser that Nova's web agent controls (you can watch, scroll and stop it). */
public class BrowserActivity extends Activity {
    static volatile BrowserActivity current;
    WebView web;
    TextView urlBar, status;
    private volatile CountDownLatch loading;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        float d = getResources().getDisplayMetrics().density;
        boolean dark = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int bg = dark ? Color.parseColor("#171717") : Color.WHITE, fg = dark ? Color.parseColor("#ECECEC") : Color.parseColor("#0D0D0D");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);
        root.setFitsSystemWindows(true);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding((int) (12 * d), (int) (8 * d), (int) (8 * d), (int) (8 * d));
        urlBar = new TextView(this);
        urlBar.setTextColor(fg); urlBar.setTextSize(14); urlBar.setSingleLine(); urlBar.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(urlBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button close = new Button(this);
        close.setText("Close"); close.setAllCaps(false);
        close.setOnClickListener(v -> { Agent.stop(); finish(); });
        top.addView(close);
        root.addView(top);

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true); s.setDisplayZoomControls(false);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView v, String url, Bitmap f) { urlBar.setText(url); }
            @Override public void onPageFinished(WebView v, String url) {
                urlBar.setText(url);
                CountDownLatch l = loading; if (l != null) l.countDown();
            }
        });
        root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding((int) (14 * d), (int) (6 * d), (int) (8 * d), (int) (6 * d));
        bottom.setBackgroundColor(dark ? Color.parseColor("#262626") : Color.parseColor("#F2F2F3"));
        status = new TextView(this);
        status.setTextColor(fg); status.setTextSize(14); status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setText(App.name() + " is ready");
        bottom.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button stop = new Button(this);
        stop.setText("Stop"); stop.setAllCaps(false);
        stop.setOnClickListener(v -> { Agent.stop(); setStatus("Stopped"); });
        bottom.addView(stop);
        root.addView(bottom);
        setContentView(root);
        current = this;
        String url = getIntent().getStringExtra("url");
        web.loadUrl(url != null ? url : "https://duckduckgo.com/");
    }

    @Override public void onBackPressed() { if (web.canGoBack()) web.goBack(); else super.onBackPressed(); }

    @Override protected void onDestroy() {
        if (current == this) current = null;
        web.destroy();
        super.onDestroy();
    }

    void setStatus(String t) { runOnUiThread(() -> status.setText(t)); }

    // ---------- helpers used by the agent (called from its own thread) ----------

    /** Loads a page and waits until it has finished (max 20 s). */
    void loadAndWait(String url) {
        CountDownLatch l = new CountDownLatch(1);
        loading = l;
        runOnUiThread(() -> web.loadUrl(url));
        try { l.await(20, TimeUnit.SECONDS); Thread.sleep(700); } catch (InterruptedException ignored) {}
    }

    /** Runs JavaScript in the page and returns its result (JSON string), waiting up to 8 s. */
    String js(String script) {
        final String[] out = {null};
        CountDownLatch l = new CountDownLatch(1);
        runOnUiThread(() -> web.evaluateJavascript(script, v -> { out[0] = v; l.countDown(); }));
        try { l.await(8, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return out[0];
    }

    /** After a click or typing, wait for a new page if one starts loading. */
    void settle() {
        CountDownLatch l = new CountDownLatch(1);
        loading = l;
        try { l.await(6, TimeUnit.SECONDS); Thread.sleep(600); } catch (InterruptedException ignored) {}
    }

    void back() {
        CountDownLatch l = new CountDownLatch(1);
        loading = l;
        runOnUiThread(() -> { if (web.canGoBack()) web.goBack(); else l.countDown(); });
        try { l.await(10, TimeUnit.SECONDS); Thread.sleep(500); } catch (InterruptedException ignored) {}
    }

    /** Picture of what the browser shows now (JPEG), for vision models. */
    byte[] screenshot() {
        final byte[][] out = {null};
        CountDownLatch l = new CountDownLatch(1);
        runOnUiThread(() -> {
            try {
                View v = web;
                int w = v.getWidth(), h = v.getHeight();
                float scale = Math.min(1f, 896f / Math.max(w, h));
                Bitmap bm = Bitmap.createBitmap(Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)), Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(bm);
                c.scale(scale, scale);
                v.draw(c);
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                bm.compress(Bitmap.CompressFormat.JPEG, 85, bo);
                out[0] = bo.toByteArray();
            } catch (Exception ignored) {}
            l.countDown();
        });
        try { l.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return out[0];
    }

    static void open(String url) {
        Intent i = new Intent(App.I, BrowserActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (url != null) i.putExtra("url", url);
        App.I.startActivity(i);
    }
}
