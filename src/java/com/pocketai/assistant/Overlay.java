package com.pocketai.assistant;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;

/**
 * Floating "listening" panel shown over any app when the wake word is heard:
 * four coloured dots that dance with the voice, plus what was heard and the answer.
 */
public class Overlay {
    private static Panel panel;
    private static final Runnable HIDE = Overlay::hideNow;

    public static void show(String text) {
        App.MAIN.post(() -> {
            Context c = App.I;
            if (!Settings.canDrawOverlays(c)) { android.util.Log.w("PocketAI", "overlay: no permission to draw over apps"); return; }
            App.MAIN.removeCallbacks(HIDE);
            if (panel == null) {
                panel = new Panel(c);
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.BOTTOM;
                lp.height = (int) (c.getResources().getDisplayMetrics().density * 150);
                try { c.getSystemService(WindowManager.class).addView(panel, lp); android.util.Log.i("PocketAI", "overlay shown"); }
                catch (Exception e) { android.util.Log.w("PocketAI", "overlay failed", e); panel = null; return; }
                panel.setOnClickListener(v -> hideNow());
            }
            panel.listening = true;
            panel.text = text;
            panel.invalidate();
            App.MAIN.postDelayed(HIDE, 20000);
        });
    }

    public static void partial(String text) {
        App.MAIN.post(() -> { if (panel != null && text != null && !text.isEmpty()) { panel.text = "“" + text + "”"; panel.invalidate(); } });
    }

    /** Shows the answer, then hides after a while. */
    public static void answer(String text, long hideAfterMs) {
        App.MAIN.post(() -> {
            if (panel == null) return;
            panel.listening = false;
            panel.text = text;
            panel.invalidate();
            App.MAIN.removeCallbacks(HIDE);
            App.MAIN.postDelayed(HIDE, hideAfterMs);
        });
    }

    public static void hide() { App.MAIN.post(Overlay::hideNow); }

    private static void hideNow() {
        App.MAIN.removeCallbacks(HIDE);
        if (panel == null) return;
        panel.stop();
        try { App.I.getSystemService(WindowManager.class).removeView(panel); } catch (Exception ignored) {}
        panel = null;
    }

    static class Panel extends View {
        final float d = getResources().getDisplayMetrics().density;
        final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG), tx = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int[] colors = {Color.parseColor("#4285F4"), Color.parseColor("#EA4335"), Color.parseColor("#FBBC05"), Color.parseColor("#34A853")};
        final ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        volatile boolean listening = true;
        String text = "";
        float phase;

        Panel(Context c) {
            super(c);
            bg.setColor(Color.parseColor("#F01F1F1F"));
            tx.setColor(Color.WHITE);
            tx.setTextSize(16 * d);
            tx.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));
            anim.setDuration(1200); anim.setRepeatCount(ValueAnimator.INFINITE); anim.setInterpolator(new LinearInterpolator());
            anim.addUpdateListener(a -> { phase = (float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }

        void stop() { anim.cancel(); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), m = 10 * d;
            c.drawRoundRect(new RectF(m, m, w - m, h - m), 24 * d, 24 * d, bg);
            // dancing dots (bigger and bouncing while listening, calm while answering)
            float cx = w / 2 - 36 * d, cy = m + 42 * d;
            for (int i = 0; i < 4; i++) {
                double p = (phase + i * 0.22) * Math.PI * 2;
                float amp = listening ? 13 * d : 3 * d;
                float r = (listening ? 9 : 7) * d + (listening ? (float) (Math.abs(Math.sin(p)) * 3 * d) : 0);
                dot.setColor(colors[i]);
                c.drawCircle(cx + i * 24 * d, cy - (float) Math.abs(Math.sin(p)) * amp, r, dot);
            }
            String t = text == null ? "" : text;
            float maxW = w - 2 * m - 32 * d;
            if (tx.measureText(t) > maxW) {
                int n = tx.breakText(t, true, maxW - tx.measureText("…"), null);
                t = t.substring(0, Math.max(0, n)) + "…";
            }
            c.drawText(t, (w - tx.measureText(t)) / 2, h - m - 26 * d, tx);
        }
    }
}
