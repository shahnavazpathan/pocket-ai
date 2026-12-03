package com.pocketai.assistant;

import android.content.res.AssetManager;
import android.util.Log;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Natural offline voices (Kokoro-82M via sherpa-onnx): male and female, American / British / Indian accents. */
public class Kokoro {
    public static final String ID = "kokoro";
    static final String BASE = "https://huggingface.co/csukuangfj/kokoro-int8-multi-lang-v1_0/resolve/main/";
    static final String[][] FILES = {
            {"model.int8.onnx", "114202993"}, {"voices.bin", "28200960"}, {"tokens.txt", "687"},
            {"lexicon-us-en.txt", "5956885"}, {"lexicon-gb-en.txt", "6366635"}};
    static final long TOTAL = 114202993L + 28200960L + 687L + 5956885L + 6366635L;

    /** sid, name, gender, accent. Speaker ids come from the model's own speaker table. */
    static final Object[][] VOICES = {
            {3, "Heart", "f", "American"}, {2, "Bella", "f", "American"}, {7, "Nova", "f", "American"}, {9, "Sarah", "f", "American"},
            {10, "Sky", "f", "American"}, {6, "Nicole", "f", "American (soft)"}, {4, "Jessica", "f", "American"},
            {16, "Michael", "m", "American"}, {11, "Adam", "m", "American"}, {12, "Echo", "m", "American"}, {13, "Eric", "m", "American"},
            {15, "Liam", "m", "American"}, {17, "Onyx", "m", "American (deep)"}, {18, "Puck", "m", "American (lively)"},
            {21, "Emma", "f", "British"}, {22, "Isabella", "f", "British"}, {20, "Alice", "f", "British"}, {23, "Lily", "f", "British"},
            {26, "George", "m", "British"}, {24, "Daniel", "m", "British"}, {25, "Fable", "m", "British"}, {27, "Lewis", "m", "British"},
            {31, "Alpha", "f", "Indian"}, {32, "Beta", "f", "Indian"}, {33, "Omega", "m", "Indian"}, {34, "Psi", "m", "Indian"}};

    private static OfflineTts tts;
    private static String lexicon = "";

    static File dir() { File d = new File(App.I.getFilesDir(), "kokoro"); d.mkdirs(); return d; }

    public static boolean ready() {
        for (String[] f : FILES) { File x = new File(dir(), f[0]); if (!x.exists() || x.length() != Long.parseLong(f[1])) return false; }
        return true;
    }

    public static JSONObject status() {
        long[] p = Models.PROGRESS.get(ID);
        long done = 0;
        if (p != null) done = p[0];
        else for (String[] f : FILES) { File x = new File(dir(), f[0]); File part = new File(dir(), f[0] + ".part"); done += x.exists() ? x.length() : part.exists() ? part.length() : 0; }
        return App.obj("have", ready(), "downloading", p != null, "done", done, "size", TOTAL);
    }

    public static JSONArray voices() {
        JSONArray a = new JSONArray();
        for (Object[] v : VOICES) a.put(App.obj("id", "kokoro:" + v[0], "name", v[1], "gender", v[2], "accent", v[3], "engine", "natural"));
        return a;
    }

    public static String download() {
        Models.CANCEL.remove(ID);
        long base = 0;
        Models.PROGRESS.put(ID, new long[]{0});
        try {
            for (String[] f : FILES) {
                File out = new File(dir(), f[0]);
                long size = Long.parseLong(f[1]);
                if (out.exists() && out.length() == size) { base += size; continue; }
                File part = new File(dir(), f[0] + ".part");
                String err = Models.fetch(BASE + f[0], part, ID, base, TOTAL);
                if (err != null) return err;
                if (part.length() != size || !part.renameTo(out)) return "Download broken, tap to retry";
                base += size;
            }
            if (!ready()) return "Voice files incomplete";
            return null;
        } catch (Exception e) {
            return "Network problem, tap to resume";
        } finally {
            Models.PROGRESS.remove(ID);
        }
    }

    public static synchronized void delete() {
        release();
        Models.deleteTree(dir());
        if (App.str("voice", "").startsWith("kokoro:")) App.prefs().edit().remove("voice").apply();
    }

    private static void copyAssets(String from, File to) throws Exception {
        AssetManager am = App.I.getAssets();
        String[] list = am.list(from);
        if (list == null || list.length == 0) { // a file
            to.getParentFile().mkdirs();
            try (InputStream in = am.open(from); FileOutputStream o = new FileOutputStream(to)) {
                byte[] b = new byte[1 << 15]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n);
            }
            return;
        }
        to.mkdirs();
        for (String n : list) copyAssets(from + "/" + n, new File(to, n));
    }

    /** Loads the engine (first time takes a second or two). */
    static synchronized OfflineTts engine(String accent) throws Exception {
        String lex = accent.startsWith("British") ? "lexicon-gb-en.txt" : "lexicon-us-en.txt";
        if (tts != null && lex.equals(lexicon)) return tts;
        release();
        File d = dir();
        File plus = Lexicon.aug(lex); if (plus.exists()) plus.delete(); // old big dictionary, no longer needed
        OfflineTtsConfig c = new OfflineTtsConfig();
        c.model.kokoro.model = new File(d, "model.int8.onnx").getAbsolutePath();
        c.model.kokoro.voices = new File(d, "voices.bin").getAbsolutePath();
        c.model.kokoro.tokens = new File(d, "tokens.txt").getAbsolutePath();
        c.model.kokoro.lexicon = ""; // words are turned into sounds by Lexicon.phonemize
        c.model.kokoro.lengthScale = 1.0f;
        c.model.numThreads = App.num("ttsThreads", 6);
        c.model.provider = "cpu";
        c.maxNumSentences = 1;
        c.silenceScale = 0.2f;
        long t0 = System.currentTimeMillis();
        tts = new OfflineTts(c);
        lexicon = lex;
        Log.i("PocketAI", "kokoro loaded in " + (System.currentTimeMillis() - t0) + " ms");
        return tts;
    }

    private static volatile long lastUse;
    /** The voice engine holds ~400 MB: free it when it hasn't spoken for a while. */
    static void scheduleRelease() {
        lastUse = System.currentTimeMillis();
        App.MAIN.postDelayed(Kokoro::maybeRelease, 46_000);
    }
    private static void maybeRelease() {
        if (System.currentTimeMillis() - lastUse < 45_000 || tts == null) return;
        // While the assistant is On and the phone has room, stay ready so replies start speaking at once.
        if (Power.isOn() && Llama.availMem() > 1500L * 1024 * 1024) { App.MAIN.postDelayed(Kokoro::maybeRelease, 60_000); return; }
        new Thread(Kokoro::release).start();
    }

    /** Loads the engine and dictionary ahead of time (e.g. right after "Hey Nova"). */
    public static void warm(int sid) throws Exception {
        String accent = accentOf(sid);
        String lex = accent.startsWith("British") ? "lexicon-gb-en.txt" : "lexicon-us-en.txt";
        long t0 = System.currentTimeMillis();
        Lexicon.phonemize("ok", lex);
        synchronized (Kokoro.class) { engine(accent); }
        lastUse = System.currentTimeMillis();
        scheduleRelease();
        Log.i("PocketAI", "voice warm in " + (System.currentTimeMillis() - t0) + " ms");
    }

    public static synchronized void release() {
        if (tts != null) { tts.release(); tts = null; lexicon = ""; }
        Lexicon.release();
    }

    static String accentOf(int sid) {
        for (Object[] v : VOICES) if ((int) v[0] == sid) return (String) v[3];
        return "American";
    }

    /** Renders one sentence to 16-bit PCM. */
    public static short[] speak(String text, int sid, float speed, int[] rateOut) throws Exception {
        String accent = accentOf(sid);
        String lex = accent.startsWith("British") ? "lexicon-gb-en.txt" : "lexicon-us-en.txt";
        String[] toks = Lexicon.phonemize(text, lex);
        long t0 = System.currentTimeMillis();
        GeneratedAudio a;
        synchronized (Kokoro.class) { // release() can't free the engine while it is speaking
            OfflineTts t = engine(accent);
            a = toks.length == 0 ? new GeneratedAudio(new float[0], t.sampleRate()) : t.generateTokens(toks, sid, speed);
        }
        Log.i("PocketAI", "kokoro " + text.length() + " chars in " + (System.currentTimeMillis() - t0) + " ms");
        scheduleRelease();
        rateOut[0] = a.sampleRate;
        short[] pcm = new short[a.samples.length];
        for (int i = 0; i < pcm.length; i++) { float f = Math.max(-1f, Math.min(1f, a.samples[i])); pcm[i] = (short) (f * 32767); }
        return pcm;
    }
}
