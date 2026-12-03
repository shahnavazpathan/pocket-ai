package com.pocketai.assistant;

import android.content.res.AssetManager;
import android.util.Log;

import com.k2fsa.sherpa.onnx.KeywordSpotter;
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig;
import com.k2fsa.sherpa.onnx.KeywordSpotterResult;
import com.k2fsa.sherpa.onnx.OnlineStream;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * "Hey Nova" detector: a small always-on keyword-spotting model (sherpa-onnx, bundled in the app).
 * Unlike a general speech recogniser it only fires for the actual phrase, so background talk doesn't wake it.
 */
public class WakeWord {
    private static KeywordSpotter kws;
    private static OnlineStream stream;
    private static String forName = "";

    static File dir() { File d = new File(App.I.getFilesDir(), "kws"); d.mkdirs(); return d; }

    private static void copyAssets() throws Exception {
        AssetManager am = App.I.getAssets();
        for (String n : new String[]{"encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt"}) {
            File out = new File(dir(), n);
            if (out.exists() && out.length() > 0 && App.num("kwsVersion", 0) == 2) continue;
            try (InputStream in = am.open("kws/" + n); FileOutputStream o = new FileOutputStream(out)) {
                byte[] b = new byte[1 << 15]; int k; while ((k = in.read(b)) > 0) o.write(b, 0, k);
            }
        }
    }

    /** Splits a word into the model's sound pieces (longest match first). */
    static String pieces(String word, Set<String> tokens) {
        String w = "▁" + word.toUpperCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < w.length()) {
            int j = w.length();
            while (j > i && !tokens.contains(w.substring(i, j))) j--;
            if (j == i) return null; // a letter the model doesn't know
            out.append(w, i, j).append(' ');
            i = j;
        }
        return out.toString().trim();
    }

    private static void markCopied() { App.prefs().edit().putInt("kwsVersion", 2).apply(); }

    private static void writeKeywords(String name) throws Exception {
        Set<String> tokens = new HashSet<>();
        try (BufferedReader r = new BufferedReader(new FileReader(new File(dir(), "tokens.txt")))) {
            String line; while ((line = r.readLine()) != null) { int sp = line.lastIndexOf(' '); if (sp > 0) tokens.add(line.substring(0, sp)); }
        }
        String n = pieces(name, tokens);
        if (n == null) n = pieces("nova", tokens);
        float th = App.num("wakeSensitivity", 18) / 100f; // lower = wakes more easily
        StringBuilder sb = new StringBuilder();
        String[][] greet = {{"HEY", "▁HE Y"}, {"OK", "▁O K"}, {"HI", "▁HI"}, {"A", "▁A"}};
        for (String[] g : greet) sb.append(g[1]).append(' ').append(n).append(" :1.5 #").append(th).append(" @").append(g[0]).append('_').append(name.toUpperCase(Locale.ROOT)).append('\n');
        if (!App.flag("strictWake", true)) sb.append(n).append(" :1.0 #").append(th + 0.1f).append(" @").append(name.toUpperCase(Locale.ROOT)).append('\n');
        try (FileOutputStream o = new FileOutputStream(new File(dir(), "keywords.txt"))) { o.write(sb.toString().getBytes("UTF-8")); }
        Log.i("PocketAI", "wake keywords:\n" + sb);
    }

    public static synchronized boolean ensure() {
        String name = Voice.wakeWord() + "|" + App.flag("strictWake", true) + "|" + App.num("wakeSensitivity", 18);
        if (kws != null && name.equals(forName)) return true;
        release();
        try {
            copyAssets();
            markCopied();
            writeKeywords(Voice.wakeWord());
            KeywordSpotterConfig c = new KeywordSpotterConfig();
            c.modelConfig.transducer.encoder = new File(dir(), "encoder.onnx").getAbsolutePath();
            c.modelConfig.transducer.decoder = new File(dir(), "decoder.onnx").getAbsolutePath();
            c.modelConfig.transducer.joiner = new File(dir(), "joiner.onnx").getAbsolutePath();
            c.modelConfig.tokens = new File(dir(), "tokens.txt").getAbsolutePath();
            c.modelConfig.numThreads = 1;
            c.keywordsFile = new File(dir(), "keywords.txt").getAbsolutePath();
            kws = new KeywordSpotter(c);
            stream = kws.createStream();
            forName = name;
            return true;
        } catch (Throwable t) {
            Log.w("PocketAI", "keyword spotter failed", t);
            release();
            return false;
        }
    }

    private static final float[] fbuf = new float[1600];

    /** Feeds audio; returns the keyword when it was just said, else null. */
    public static synchronized String feed(short[] b, int n) {
        if (kws == null) return null;
        float[] f = n == fbuf.length ? fbuf : new float[n];
        for (int i = 0; i < n; i++) f[i] = b[i] / 32768f;
        stream.acceptWaveform(f, 16000);
        String hit = null;
        while (kws.isReady(stream)) {
            kws.decode(stream);
            KeywordSpotterResult r = kws.getResult(stream);
            if (r != null && r.keyword != null && !r.keyword.isEmpty()) { hit = r.keyword; kws.reset(stream); break; }
        }
        return hit;
    }

    public static synchronized void reset() { if (kws != null && stream != null) kws.reset(stream); }

    // ---- relaxed second opinion: only used on snippets that already sound like the owner's trained "Hey Nova" ----
    private static KeywordSpotter relaxed;
    private static String relaxedFor = "";

    /** True if this short snippet sounds like "hey <name>" (accepts "hey no…", "he no…" as said quickly). */
    static boolean soundsLikeName(short[] audio) {
        synchronized (WakeWord.class) {
            try {
                String name = Voice.wakeWord();
                if (relaxed == null || !name.equals(relaxedFor)) {
                    if (relaxed != null) { relaxed.release(); relaxed = null; }
                    copyAssets(); markCopied();
                    Set<String> tokens = new HashSet<>();
                    try (BufferedReader r = new BufferedReader(new FileReader(new File(dir(), "tokens.txt")))) {
                        String line; while ((line = r.readLine()) != null) { int sp = line.lastIndexOf(' '); if (sp > 0) tokens.add(line.substring(0, sp)); }
                    }
                    String full = pieces(name, tokens);
                    if (full == null) full = pieces("nova", tokens);
                    String first = full.split(" ")[0]; // "▁NO" — the start of the name, said quickly
                    StringBuilder sb = new StringBuilder();
                    for (String g : new String[]{"▁HE Y", "▁HE", "▁A", "▁O K", "▁HI"}) {
                        sb.append(g).append(' ').append(full).append(" :2.5 #0.05 @F\n");
                        sb.append(g).append(' ').append(first).append(" :2.0 #0.05 @S\n");
                    }
                    File kf = new File(dir(), "keywords_relaxed.txt");
                    try (FileOutputStream o = new FileOutputStream(kf)) { o.write(sb.toString().getBytes("UTF-8")); }
                    KeywordSpotterConfig c = new KeywordSpotterConfig();
                    c.modelConfig.transducer.encoder = new File(dir(), "encoder.onnx").getAbsolutePath();
                    c.modelConfig.transducer.decoder = new File(dir(), "decoder.onnx").getAbsolutePath();
                    c.modelConfig.transducer.joiner = new File(dir(), "joiner.onnx").getAbsolutePath();
                    c.modelConfig.tokens = new File(dir(), "tokens.txt").getAbsolutePath();
                    c.modelConfig.numThreads = 1;
                    c.keywordsFile = kf.getAbsolutePath();
                    Log.i("PocketAI", "relaxed keywords: " + sb.toString().replace('\n', '|'));
                    relaxed = new KeywordSpotter(c);
                    relaxedFor = name;
                }
                // try with a little lead-in silence too (the streaming model is sensitive to where speech starts)
                for (int lead : new int[]{0, 4800, 9600}) {
                    OnlineStream st = relaxed.createStream();
                    float[] f = new float[lead + audio.length + 16000 * 8 / 10]; // trailing silence lets the decoder finish
                    for (int i = 0; i < audio.length; i++) f[lead + i] = audio[i] / 32768f;
                    st.acceptWaveform(f, 16000);
                    boolean hit = false;
                    while (relaxed.isReady(st)) {
                        relaxed.decode(st);
                        KeywordSpotterResult r = relaxed.getResult(st);
                        if (r != null && r.keyword != null && !r.keyword.isEmpty()) { hit = true; break; }
                    }
                    st.release();
                    if (hit) return true;
                }
                return false;
            } catch (Throwable t) {
                Log.w("PocketAI", "relaxed check failed", t);
                return false;
            }
        }
    }

    public static synchronized void release() {
        if (stream != null) { stream.release(); stream = null; }
        if (kws != null) { kws.release(); kws = null; }
        forName = "";
    }
}
