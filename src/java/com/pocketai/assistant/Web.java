package com.pocketai.assistant;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The web agent's browser. It works hidden in the background; the user can open a half-screen
 * "watch" panel (floating over any app) to see what Nova is doing, and hide it again.
 */
public class Web {
    private static Web inst;
    final WebView web;
    private volatile CountDownLatch loading;
    private volatile String status = "";
    private volatile String url = "";
    private final int w, h;

    // watch panel
    private LinearLayout panel;
    private FrameLayout holder;
    private TextView statusView, urlView;

    /** The background browser (created on first use). Must be called on the main thread. */
    static Web get() {
        if (inst == null) inst = new Web(App.I);
        return inst;
    }

    /** Creates the browser from any thread and waits for it. */
    static Web obtain() {
        if (inst != null) return inst;
        CountDownLatch l = new CountDownLatch(1);
        App.MAIN.post(() -> { get(); l.countDown(); });
        try { l.await(10, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return inst;
    }

    private Web(Context c) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        w = dm.widthPixels; h = dm.heightPixels;
        web = new WebView(c);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true); s.setDisplayZoomControls(false);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView v, String u, Bitmap f) { url = u; refresh(); }
            @Override public void onPageFinished(WebView v, String u) {
                url = u; refresh();
                CountDownLatch l = loading; if (l != null) l.countDown();
            }
        });
        layoutHidden();
    }

    /** While hidden the browser still needs a size (pages lay out as on a phone screen). */
    private void layoutHidden() {
        web.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        web.layout(0, 0, w, h);
    }

    private void ui(Runnable r) { App.MAIN.post(r); }

    void setStatus(String t) { status = t; refresh(); }

    private void refresh() {
        ui(() -> {
            if (statusView != null) statusView.setText(status);
            if (urlView != null) urlView.setText(url.replaceFirst("^https?://(www\\.)?", ""));
        });
    }

    // ---------------- watch panel ----------------

    static boolean watching() { return inst != null && inst.panel != null; }

    /** Shows the browser in the bottom half of the screen. */
    static void watch() {
        App.MAIN.post(() -> {
            Context c = App.I;
            if (!Settings.canDrawOverlays(c)) { App.emit("toastMsg", App.obj("text", "Allow \"Display over other apps\" for Pocket AI to watch the browser")); return; }
            Web b = get();
            if (b.panel != null) return;
            b.buildPanel(c);
        });
    }

    static void hideWatch() { App.MAIN.post(() -> { if (inst != null) inst.removePanel(); }); }

    private void buildPanel(Context c) {
        float d = c.getResources().getDisplayMetrics().density;
        boolean dark = (c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int bg = dark ? Color.parseColor("#1F1F1F") : Color.WHITE, fg = dark ? Color.parseColor("#ECECEC") : Color.parseColor("#0D0D0D");
        int sub = dark ? Color.parseColor("#9B9B9B") : Color.parseColor("#6B6B6B");

        panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(bg); shape.setCornerRadii(new float[]{20 * d, 20 * d, 20 * d, 20 * d, 0, 0, 0, 0});
        panel.setBackground(shape);
        panel.setClipToOutline(true);
        panel.setElevation(12 * d);

        // grab handle
        View handle = new View(c);
        GradientDrawable hs = new GradientDrawable(); hs.setColor(sub); hs.setCornerRadius(3 * d);
        handle.setBackground(hs);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams((int) (36 * d), (int) (4 * d));
        hp.gravity = Gravity.CENTER_HORIZONTAL; hp.topMargin = (int) (8 * d);
        panel.addView(handle, hp);

        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding((int) (16 * d), (int) (6 * d), (int) (8 * d), (int) (6 * d));
        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        statusView = new TextView(c);
        statusView.setTextColor(fg); statusView.setTextSize(14); statusView.setTypeface(Typeface.DEFAULT_BOLD);
        statusView.setSingleLine(); statusView.setEllipsize(TextUtils.TruncateAt.END);
        urlView = new TextView(c);
        urlView.setTextColor(sub); urlView.setTextSize(12); urlView.setSingleLine(); urlView.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(statusView); texts.addView(urlView);
        top.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        top.addView(pill(c, "Stop", fg, dark, d, v -> { Agent.stop(); setStatus("Stopped"); }));
        top.addView(pill(c, "Hide", fg, dark, d, v -> removePanel()));
        panel.addView(top);

        holder = new FrameLayout(c);
        if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web);
        holder.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        panel.addView(holder, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, (int) (h * 0.5f),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM;
        try { c.getSystemService(WindowManager.class).addView(panel, lp); }
        catch (Exception e) { android.util.Log.w("PocketAI", "watch panel failed", e); panel = null; holder = null; return; }
        refresh();
        App.emit("agentWatch", App.obj("on", true));
    }

    private TextView pill(Context c, String text, int fg, boolean dark, float d, View.OnClickListener l) {
        TextView b = new TextView(c);
        b.setText(text); b.setTextColor(fg); b.setTextSize(13); b.setGravity(Gravity.CENTER);
        b.setPadding((int) (14 * d), (int) (7 * d), (int) (14 * d), (int) (7 * d));
        GradientDrawable s = new GradientDrawable(); s.setCornerRadius(18 * d);
        s.setColor(dark ? Color.parseColor("#333333") : Color.parseColor("#F0F0F0"));
        b.setBackground(s);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = (int) (6 * d);
        b.setLayoutParams(p);
        b.setOnClickListener(l);
        return b;
    }

    private void removePanel() {
        if (panel == null) return;
        try { App.I.getSystemService(WindowManager.class).removeView(panel); } catch (Exception ignored) {}
        if (holder != null) holder.removeView(web);
        panel = null; holder = null; statusView = null; urlView = null;
        layoutHidden();
        App.emit("agentWatch", App.obj("on", false));
    }

    // ---------------- helpers used by the agent (called from its own thread) ----------------

    /** Loads a page and waits until it has finished (max 20 s). */
    void loadAndWait(String u) {
        CountDownLatch l = new CountDownLatch(1);
        loading = l;
        ui(() -> web.loadUrl(u));
        try { l.await(20, TimeUnit.SECONDS); Thread.sleep(700); } catch (InterruptedException ignored) {}
    }

    /** Runs JavaScript in the page and returns its result (JSON string), waiting up to 8 s. */
    String js(String script) {
        final String[] out = {null};
        CountDownLatch l = new CountDownLatch(1);
        ui(() -> web.evaluateJavascript(script, v -> { out[0] = v; l.countDown(); }));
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
        ui(() -> { if (web.canGoBack()) web.goBack(); else l.countDown(); });
        try { l.await(10, TimeUnit.SECONDS); Thread.sleep(500); } catch (InterruptedException ignored) {}
    }

    /** Picture of what the browser shows now (JPEG), for vision models. */
    byte[] screenshot() {
        final byte[][] out = {null};
        CountDownLatch l = new CountDownLatch(1);
        ui(() -> {
            try {
                if (web.getWidth() == 0) layoutHidden();
                int vw = web.getWidth(), vh = web.getHeight();
                float scale = Math.min(1f, 896f / Math.max(vw, vh));
                Bitmap bm = Bitmap.createBitmap(Math.max(1, (int) (vw * scale)), Math.max(1, (int) (vh * scale)), Bitmap.Config.ARGB_8888);
                Canvas cv = new Canvas(bm);
                cv.drawColor(Color.WHITE);
                cv.scale(scale, scale);
                web.draw(cv);
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                bm.compress(Bitmap.CompressFormat.JPEG, 85, bo);
                out[0] = bo.toByteArray();
            } catch (Exception ignored) {}
            l.countDown();
        });
        try { l.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return out[0];
    }

    /** Frees the page when the task is over and nobody is watching. */
    static void idle() {
        App.MAIN.post(() -> { if (inst != null && inst.panel == null) inst.web.loadUrl("about:blank"); });
    }
}
