package com.pocketai.assistant;

import android.util.Log;

import java.io.File;
import java.nio.charset.StandardCharsets;

/** Whisper speech-to-text (offline): English first, then Gujarati, then Hindi. Gujarati/Hindi are translated to English. */
public class Whisper {
    static { System.loadLibrary("pocketwhisper"); }
    static native long nativeInit(String path);
    static native void nativeFree(long h);
    static native byte[] nativeTranscribe(long h, float[] pcm, int threads, String langs, float[] weights, boolean translate);

    private static long h;
    private static String loadedPath = "";
    public static volatile String lastLang = "en";

    static File modelFile() {
        File small = new File(Models.voiceDir(), "whisper-small.bin"), base = new File(Models.voiceDir(), "whisper-base.bin");
        String pick = App.str("whisperModel", "auto");
        if (pick.equals("whisper-base") && base.exists()) return base;
        if (pick.equals("whisper-small") && small.exists()) return small;
        return small.exists() ? small : base;
    }

    public static boolean ready() { return App.flag("useWhisper", true) && modelFile().exists(); }

    public static synchronized String transcribe(short[] audio) {
        File f = modelFile();
        if (!f.exists()) return null;
        try {
            if (h == 0 || !loadedPath.equals(f.getPath())) {
                if (h != 0) nativeFree(h);
                long t0 = System.currentTimeMillis();
                h = nativeInit(f.getAbsolutePath());
                loadedPath = f.getPath();
                Log.i("PocketAI", "whisper loaded " + f.getName() + " in " + (System.currentTimeMillis() - t0) + " ms");
                if (h == 0) return null;
            }
            float[] pcm = new float[audio.length];
            for (int i = 0; i < audio.length; i++) pcm[i] = audio[i] / 32768f;
            long t0 = System.currentTimeMillis();
            String r = new String(nativeTranscribe(h, pcm, Math.min(4, App.num("threads", 4)), "en,gu,hi", new float[]{1.6f, 1.0f, 0.8f}, true), StandardCharsets.UTF_8);
            int tab = r.indexOf('\t');
            lastLang = tab > 0 ? r.substring(0, tab) : "en";
            String text = tab >= 0 ? r.substring(tab + 1) : r;
            text = text.replaceAll("\\[[^\\]]*\\]|\\([^)]*\\)|\\*[^*]*\\*|♪", " ").replaceAll("\\s+", " ").trim();
            text = dedupe(text);
            Log.i("PocketAI", "whisper [" + lastLang + "] in " + (System.currentTimeMillis() - t0) + " ms: " + text);
            if (text.matches("(?i)(thank you\\.?|thanks for watching!?|you|bye\\.?|\\.)")) return null; // Whisper's usual guesses on noise
            return text;
        } catch (Throwable t) {
            Log.w("PocketAI", "whisper failed", t);
            return null;
        }
    }

    /** Whisper sometimes repeats the same sentence: keep it once. */
    static String dedupe(String t) {
        String[] parts = t.split("(?<=[.?!])\\s+");
        StringBuilder b = new StringBuilder();
        String last = "";
        for (String p : parts) { if (!p.trim().equalsIgnoreCase(last)) { b.append(p).append(' '); last = p.trim(); } }
        return b.toString().trim();
    }

    public static synchronized void release() {
        if (h != 0) { nativeFree(h); h = 0; loadedPath = ""; }
    }
}
