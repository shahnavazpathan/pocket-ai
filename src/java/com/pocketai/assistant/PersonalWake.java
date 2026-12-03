package com.pocketai.assistant;

import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * "Hey Nova" learned from the owner's own voice: the user records the phrase 3 times; we compare the sound
 * pattern (MFCC features) of what the mic hears with those recordings using dynamic time warping (DTW),
 * so the user's accent and speed always match. Runs next to the general keyword spotter; either can wake.
 */
public class PersonalWake {
    static final int RATE = 16000, WIN = 400, HOP = 160, NFFT = 512, NMEL = 26, NCEP = 13;
    private static final String TAG = "PocketAI";

    private static List<float[][]> templates = new ArrayList<>();
    private static float threshold = 0;
    private static boolean loaded;

    private static long lastFire;
    static volatile float lastBest = 99;

    static File dir() { File d = new File(App.I.getFilesDir(), "wake"); d.mkdirs(); return d; }
    static boolean trained() { return new File(dir(), "t3.wav").exists(); }

    /** Loads the owner's recordings (call again after training). */
    static synchronized void load() {
        templates = new ArrayList<>();
        for (int i = 1; i <= 9; i++) {
            File f = new File(dir(), "t" + i + ".wav");
            if (!f.exists()) continue;
            short[] s = readWav(f);
            if (s == null) continue;
            float[][] m = trimToSpeech(mfcc(s));
            if (m.length >= 15) templates.add(cmn(m));
        }
        threshold = calibrate();
        loaded = true;
        Log.i(TAG, "personal wake: " + templates.size() + " recordings, threshold " + threshold);
        if (!templates.isEmpty()) new Thread(() -> WakeWord.soundsLikeName(new short[RATE / 2]), "wake-prep").start(); // load the check model now, not on the first "Hey Nova"
    }

    /** Threshold from how different the owner's own 3 recordings are from each other. */
    private static float calibrate() {
        if (templates.size() < 2) return 0;
        float worst = 0;
        int base = Math.min(3, templates.size()); // the 3 trained recordings set the limit
        for (int i = 0; i < base; i++)
            for (int j = 0; j < base; j++)
                if (i != j) worst = Math.max(worst, dtw(templates.get(i), templates.get(j), false));
        // real phone mic: the owner's own recordings differ by ~17, other people's speech scores 25+
        float t = Math.max(12f, Math.min(worst * 1.25f, 21.5f));
        float override = App.num("wakeDtw", 0) / 100f;
        return override > 0 ? override : t;
    }

    // live: cut each spoken phrase out by loudness (exactly like training), then compare it with the recordings
    private static final short[] segBuf = new short[RATE * 3];
    private static final short[] preBuf = new short[RATE / 4];
    private static int segN, preN, quiet;
    private static boolean inSeg;
    private static double noise = 200;

    static synchronized void reset() { segN = 0; preN = 0; inSeg = false; quiet = 0; lastBest = 99; }

    /** Feeds mic audio (100 ms chunks); true right after the owner said the wake phrase. */
    private static volatile boolean confirmedWake;
    private static volatile int pendingChecks;
    private static final java.util.concurrent.ExecutorService CHECK = java.util.concurrent.Executors.newSingleThreadExecutor();

    static synchronized boolean feed(short[] b, int n) {
        if (confirmedWake) { confirmedWake = false; Log.i(TAG, "WAKE (personal)"); return true; }
        if (!loaded) load();
        if (templates.isEmpty() || threshold <= 0) return false;
        double lvl = Voice.rms(b, n);
        if (!inSeg) {
            noise = noise * 0.97 + Math.min(lvl, 2500) * 0.03;
            if (lvl > Math.max(330, noise * 2.5)) {
                inSeg = true; quiet = 0; segN = 0;
                System.arraycopy(preBuf, 0, segBuf, 0, preN); segN = preN;
            } else { // keep the last 0.25 s so the start of the word isn't lost
                if (preN + n > preBuf.length) { int drop = preN + n - preBuf.length; System.arraycopy(preBuf, drop, preBuf, 0, preN - drop); preN -= drop; }
                System.arraycopy(b, 0, preBuf, preN, n); preN += n;
                return false;
            }
        }
        int k = Math.min(n, segBuf.length - segN);
        System.arraycopy(b, 0, segBuf, segN, k); segN += k;
        quiet = lvl < Math.max(260, noise * 2) ? quiet + 1 : 0;
        boolean full = segN >= segBuf.length;
        // check when the phrase has ended (0.3 s quiet), or early once 1.6 s were said ("Hey Nova what time is it")
        boolean check = quiet >= 3 || full || (segN >= RATE * 16 / 10 && segN < RATE * 16 / 10 + n);
        if (!check) return false;
        if (quiet >= 3 || full) { inSeg = false; preN = 0; }
        short[] s = new short[segN];
        System.arraycopy(segBuf, 0, s, 0, segN);
        if (segN < RATE * 4 / 10) return false;
        float[][] m = cmn(trimToSpeech(mfcc(s)));
        if (m.length < 12) return false;
        float best = 99;
        for (float[][] t : templates) best = Math.min(best, dtwPrefix(t, m));
        lastBest = best;
        long now = System.currentTimeMillis();
        Log.i(TAG, "personal wake check: " + String.format("%.2f", segN / (float) RATE) + " s, distance " + String.format("%.2f", best) + " (needs < " + String.format("%.2f", threshold) + ")");
        if (best < threshold && now - lastFire > 2000) {
            // sounds like the owner's "Hey Nova": confirm with the speech recogniser on just this snippet,
            // on its own normal-priority thread (the mic thread runs on slow restricted cores)
            if (best > threshold * 0.6f) {
                if (pendingChecks >= 3) return false; // very noisy room: don't pile up work
                pendingChecks++;
                inSeg = false; preN = 0; segN = 0;
                final short[] audio = s;
                CHECK.execute(() -> {
                    long asked = System.currentTimeMillis();
                    try { if (confirm(audio) && lastFire < asked) { lastFire = System.currentTimeMillis(); confirmedWake = true; learn(audio); } }
                    finally { pendingChecks--; }
                });
                return false;
            }
            lastFire = now;
            inSeg = false; preN = 0; segN = 0;
            Log.i(TAG, "WAKE (personal)");
            return true;
        }
        return false;
    }

    private static final java.util.regex.Pattern NAMEISH = java.util.regex.Pattern.compile(
            "(?i)\\b(nova|novah|noah|nowa|nava|nover|novo|no va|now a|know a|noa)\\b");

    /** Second opinion: does the recogniser hear the assistant's name in this short snippet? */
    private static boolean confirm(short[] audio) {
        long t0 = System.currentTimeMillis();
        // 1. the small wake-word model, relaxed (milliseconds): hears quick "hey no…" too
        boolean rel = WakeWord.soundsLikeName(audio);
        Log.i(TAG, "personal wake confirm: wake model -> " + (rel ? "yes" : "no") + " (" + (System.currentTimeMillis() - t0) + " ms, " + audio.length + " samples)");
        if (rel) return true;
        // 2. the full recogniser, only when the phone isn't busy (it is slow while the AI model works)
        if (!Whisper.ready() || Llama.loading() || Llama.busy()) { Log.i(TAG, "personal wake confirm: no"); return false; }
        String txt = Whisper.transcribe(audio);
        String name = App.name().toLowerCase();
        boolean ok = txt != null && (NAMEISH.matcher(txt).find() || txt.toLowerCase().contains(name));
        Log.i(TAG, "personal wake confirm: heard '" + txt + "' -> " + (ok ? "yes" : "no") + " (" + (System.currentTimeMillis() - t0) + " ms)");
        return ok;
    }

    /** Template vs the start of a phrase: begins together; the phrase may go on after the wake words. */
    static float dtwPrefix(float[][] t, float[][] w) {
        int T = t.length, W = w.length;
        float INF = 1e9f;
        float[] prev = new float[W + 1], cur = new float[W + 1];
        int[] plen = new int[W + 1], clen = new int[W + 1];
        for (int j = 0; j <= W; j++) { prev[j] = j == 0 ? 0 : INF; plen[j] = 0; }
        for (int i = 1; i <= T; i++) {
            cur[0] = INF; clen[0] = 0;
            for (int j = 1; j <= W; j++) {
                float d = dist(t[i - 1], w[j - 1]);
                float a = prev[j - 1], bb = prev[j], c = cur[j - 1];
                float mm; int l;
                if (a <= bb && a <= c) { mm = a; l = plen[j - 1]; }
                else if (bb <= c) { mm = bb + d * 0.5f; l = plen[j]; }
                else { mm = c + d * 0.5f; l = clen[j - 1]; }
                cur[j] = mm + d; clen[j] = l + 1;
            }
            float[] x = prev; prev = cur; cur = x;
            int[] y = plen; plen = clen; clen = y;
        }
        float best = INF;
        for (int j = Math.max(1, (int) (T * 0.6f)); j <= Math.min(W, (int) (T * 1.8f)); j++) best = Math.min(best, prev[j] / Math.max(1, plen[j]));
        return best;
    }

    /** Keeps a confirmed real-life "Hey Nova" as an extra example (t4..t9, oldest replaced). */
    private static void learn(short[] audio) {
        try {
            int slot = 4 + App.num("wakeLearned", 0) % 6;
            Voice.writeWav(audio, new File(dir(), "t" + slot + ".wav"));
            App.prefs().edit().putInt("wakeLearned", App.num("wakeLearned", 0) + 1).apply();
            Log.i(TAG, "personal wake: learned a new example (slot " + slot + ")");
            synchronized (PersonalWake.class) { load(); }
        } catch (Exception ignored) {}
    }

    /** Saves one training recording (1..3). */
    static void saveTemplate(int idx, short[] audio) {
        Voice.writeWav(audio, new File(dir(), "t" + idx + ".wav"));
        if (idx == 3) load();
    }

    static void forget() { for (int i = 1; i <= 9; i++) new File(dir(), "t" + i + ".wav").delete(); App.prefs().edit().remove("wakeLearned").apply(); load(); }

    // ---------------- DTW ----------------

    /** Average per-frame distance of the best alignment. open=true: the template may match any part of w ending near its end. */
    static float dtw(float[][] t, float[][] w, boolean open) {
        int T = t.length, W = w.length;
        float INF = 1e9f;
        float[] prev = new float[W + 1], cur = new float[W + 1];
        int[] plen = new int[W + 1], clen = new int[W + 1];
        for (int j = 0; j <= W; j++) { prev[j] = open ? 0 : (j == 0 ? 0 : INF); plen[j] = 0; }
        for (int i = 1; i <= T; i++) {
            cur[0] = INF; clen[0] = 0;
            for (int j = 1; j <= W; j++) {
                float d = dist(t[i - 1], w[j - 1]);
                float a = prev[j - 1], b = prev[j], c = cur[j - 1];
                float m; int l;
                if (a <= b && a <= c) { m = a; l = plen[j - 1]; }
                else if (b <= c) { m = b + d * 0.5f; l = plen[j]; }
                else { m = c + d * 0.5f; l = clen[j - 1]; }
                cur[j] = m + d; clen[j] = l + 1;
            }
            float[] x = prev; prev = cur; cur = x;
            int[] y = plen; plen = clen; clen = y;
        }
        if (!open) return prev[W] / Math.max(1, plen[W]);
        // the phrase must end within the last 0.4 s of the window (so it fires right after it is said)
        float best = INF;
        for (int j = Math.max(1, W - 40); j <= W; j++) best = Math.min(best, prev[j] / Math.max(1, plen[j]));
        return best;
    }

    private static float dist(float[] a, float[] b) {
        float s = 0;
        for (int k = 1; k < NCEP; k++) { float d = a[k] - b[k]; s += d * d; } // skip c0 (loudness)
        return (float) Math.sqrt(s);
    }

    // ---------------- features ----------------

    private static float[][] trimToSpeech(float[][] m) {
        // frames whose loudness (c0) is near the loudest part
        float mx = -Float.MAX_VALUE, mn = Float.MAX_VALUE;
        for (float[] f : m) { mx = Math.max(mx, f[0]); mn = Math.min(mn, f[0]); }
        float th = mn + (mx - mn) * 0.35f;
        int a = 0, b = m.length - 1;
        while (a < m.length && m[a][0] < th) a++;
        while (b > a && m[b][0] < th) b--;
        a = Math.max(0, a - 3); b = Math.min(m.length - 1, b + 3);
        float[][] r = new float[b - a + 1][];
        System.arraycopy(m, a, r, 0, r.length);
        return r;
    }

    /** Removes the average (microphone/room colour) so different mics and rooms still match. */
    private static float[][] cmn(float[][] m) {
        // average over the speech frames only (silence would shift it)
        float mx = -1e9f, mn = 1e9f;
        for (float[] f : m) { mx = Math.max(mx, f[0]); mn = Math.min(mn, f[0]); }
        float th = mn + (mx - mn) * 0.35f;
        float[] mean = new float[NCEP];
        int c = 0;
        for (float[] f : m) if (f[0] >= th) { c++; for (int k = 0; k < NCEP; k++) mean[k] += f[k]; }
        for (int k = 0; k < NCEP; k++) mean[k] /= Math.max(1, c);
        float[][] r = new float[m.length][NCEP];
        for (int i = 0; i < m.length; i++) for (int k = 0; k < NCEP; k++) r[i][k] = m[i][k] - mean[k];
        return r;
    }

    static float[][] mfcc(short[] s) {
        int n = s.length < WIN ? 0 : 1 + (s.length - WIN) / HOP;
        float[][] out = new float[n][];
        short[] f = new short[WIN];
        float[] e = new float[1];
        for (int i = 0; i < n; i++) { System.arraycopy(s, i * HOP, f, 0, WIN); out[i] = frame(f, e); }
        return out;
    }

    private static float[] hamming, melLo;
    private static float[][] melBank;
    private static float[][] dct;

    private static void init() {
        if (hamming != null) return;
        hamming = new float[WIN];
        for (int i = 0; i < WIN; i++) hamming[i] = (float) (0.54 - 0.46 * Math.cos(2 * Math.PI * i / (WIN - 1)));
        int bins = NFFT / 2 + 1;
        double mlo = mel(60), mhi = mel(7600);
        double[] pts = new double[NMEL + 2];
        for (int i = 0; i < pts.length; i++) pts[i] = imel(mlo + (mhi - mlo) * i / (NMEL + 1)) * NFFT / RATE;
        melBank = new float[NMEL][bins];
        for (int m = 0; m < NMEL; m++)
            for (int k = 0; k < bins; k++) {
                double l = pts[m], c = pts[m + 1], r = pts[m + 2];
                double v = k < l || k > r ? 0 : k <= c ? (k - l) / (c - l) : (r - k) / (r - c);
                melBank[m][k] = (float) Math.max(0, v);
            }
        dct = new float[NCEP][NMEL];
        for (int c = 0; c < NCEP; c++) for (int m = 0; m < NMEL; m++) dct[c][m] = (float) Math.cos(Math.PI * c * (m + 0.5) / NMEL);
    }
    private static double mel(double f) { return 2595 * Math.log10(1 + f / 700); }
    private static double imel(double m) { return 700 * (Math.pow(10, m / 2595) - 1); }

    /** One 25 ms frame -> 13 MFCCs (c0 = loudness). e[0] = log energy. */
    private static float[] frame(short[] s, float[] e) {
        init();
        double[] re = new double[NFFT], im = new double[NFFT];
        double prevS = 0, en = 0;
        for (int i = 0; i < WIN; i++) { double v = s[i] / 32768.0; double p = v - 0.97 * prevS; prevS = v; re[i] = p * hamming[i]; en += v * v; }
        fft(re, im);
        int bins = NFFT / 2 + 1;
        double[] pow = new double[bins];
        for (int k = 0; k < bins; k++) pow[k] = re[k] * re[k] + im[k] * im[k];
        float[] lm = new float[NMEL];
        for (int m = 0; m < NMEL; m++) { double a = 0; for (int k = 0; k < bins; k++) a += melBank[m][k] * pow[k]; lm[m] = (float) Math.log(a + 1e-10); }
        float[] c = new float[NCEP];
        for (int k = 0; k < NCEP; k++) { float a = 0; for (int m = 0; m < NMEL; m++) a += dct[k][m] * lm[m]; c[k] = a; }
        e[0] = (float) Math.log(en + 1e-10);
        return c;
    }

    private static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len, wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1, ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = i + k + len / 2;
                    double xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi;
                    double t = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = t;
                }
            }
        }
    }

    static short[] readWav(File f) {
        try {
            byte[] all = java.nio.file.Files.readAllBytes(f.toPath());
            int pos = 12, start = 44, len = all.length - 44;
            while (pos + 8 <= all.length) {
                String id = new String(all, pos, 4, "US-ASCII");
                int l = (all[pos + 4] & 255) | (all[pos + 5] & 255) << 8 | (all[pos + 6] & 255) << 16 | (all[pos + 7] & 255) << 24;
                if (id.equals("data")) { start = pos + 8; len = Math.min(l, all.length - start); break; }
                pos += 8 + l;
            }
            short[] s = new short[len / 2];
            for (int i = 0; i < s.length; i++) s[i] = (short) ((all[start + 2 * i] & 255) | (all[start + 2 * i + 1] << 8));
            return s;
        } catch (Exception e) { return null; }
    }
}
