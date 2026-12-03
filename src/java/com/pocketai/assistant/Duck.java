package com.pocketai.assistant;

import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.util.Log;

/**
 * Turns other audio (music, videos) down while Nova listens and answers, then back up — like Google Assistant.
 * Uses Android's audio focus "duck", so the music app lowers itself and restores the volume automatically.
 */
public class Duck {
    private static AudioFocusRequest req;
    private static final Runnable SAFETY = Duck::release;

    /** Lower other audio now (safe to call again; it just extends the time). */
    public static void lower() {
        App.MAIN.post(() -> {
            App.MAIN.removeCallbacks(SAFETY);
            App.MAIN.postDelayed(SAFETY, 45_000); // never leave music quiet if something goes wrong
            if (req != null) return;
            try {
                AudioManager am = App.I.getSystemService(AudioManager.class);
                req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setWillPauseWhenDucked(false)
                        .setOnAudioFocusChangeListener(f -> {})
                        .build();
                int r = am.requestAudioFocus(req);
                Log.i("PocketAI", "music lowered (" + (r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ? "ok" : "refused") + ")");
            } catch (Exception e) { req = null; Log.w("PocketAI", "duck failed", e); }
        });
    }

    /** Back to normal volume. */
    public static void release() {
        App.MAIN.post(() -> {
            App.MAIN.removeCallbacks(SAFETY);
            if (req == null) return;
            try { App.I.getSystemService(AudioManager.class).abandonAudioFocusRequest(req); } catch (Exception ignored) {}
            req = null;
            Log.i("PocketAI", "music volume restored");
        });
    }
}
