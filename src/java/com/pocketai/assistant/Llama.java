package com.pocketai.assistant;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * On-device language models (llama.cpp). Two slots:
 *  FAST – small model that stays loaded while the assistant is On (voice, actions, quick answers).
 *  BIG  – smart or uncensored model, loaded only when a question needs it and freed after a few idle minutes.
 */
public class Llama {
    static { System.loadLibrary("pocketai"); }

    public interface TokenCb { boolean onToken(byte[] piece); }
    public interface Stream { void onText(String delta); void onDone(String full, boolean ok); }

    static native long nativeLoad(String path, int nCtx, int nThreads);
    static native void nativeUnload(long h);
    static native void nativeStop(long h);
    static native byte[] nativeFormat(long h, String[] roles, String[] contents);
    static native int nativeGenerate(long h, String prompt, int maxTokens, float temp, float topP, TokenCb cb);
    static native boolean nativeLoadVision(long h, String mmprojPath, int threads);
    static native int nativeGenerateImage(long h, String prompt, byte[] image, int maxTokens, float temp, float topP, TokenCb cb);
    public static final String IMAGE_MARKER = "<__media__>";

    public static class Slot {
        final String name;
        final ExecutorService exec = Executors.newSingleThreadExecutor();
        volatile String id = "";
        volatile long h;
        volatile boolean loading, busy;
        volatile long lastUse;
        volatile String loadingId = "";
        Slot(String n) { name = n; }
        public boolean ready() { return h != 0 && !id.isEmpty(); }
    }

    public static final Slot FAST = new Slot("fast"), BIG = new Slot("big");
    private static final long BIG_IDLE_MS = 3 * 60 * 1000;

    // ---- compatibility helpers used by the screen ----
    public static String loadedId() { return FAST.id; }
    public static boolean isLoaded() { return FAST.ready() || BIG.ready(); }

    /** The slot that is in memory right now (null if none). */
    public static Slot active() { return FAST.ready() ? FAST : BIG.ready() ? BIG : null; }
    public static boolean loading() { return FAST.loading || BIG.loading; }
    public static boolean busy() { return FAST.busy || BIG.busy; }

    /** Model chosen for each role (falls back to sensible downloaded ones). */
    public static String roleModel(String role) {
        String id = App.str(role + "Model", "");
        if (!role.equals("fast") && !id.isEmpty() && Models.file(id).exists()) return id;
        if (role.equals("fast")) {
            if (!id.isEmpty() && !Models.file(id).exists()) id = "";
            if (id.isEmpty()) {
                String legacy = App.str("model", "");
                id = !legacy.isEmpty() && Models.file(legacy).exists() ? legacy : Models.smallestDownloaded();
            }
            // the fast model stays in memory all the time: a big one gets the whole app closed by Android
            if (!id.isEmpty() && Models.file(id).length() > 1_600_000_000L && !id.equals(FAST.id) && !fits(id)) {
                String small = Models.smallestDownloaded();
                android.util.Log.i("PocketAI", "fast model " + id + " too big for free memory, using " + small);
                return small;
            }
            return id;
        }
        return "";
    }

    public static void load(Slot s, String id, Runnable after) {
        File f = Models.file(id);
        if (!f.exists()) { if (after != null) App.MAIN.post(after); return; }
        if (s.ready() && s.id.equals(id)) { s.lastUse = System.currentTimeMillis(); if (after != null) App.MAIN.post(after); return; }
        if (s.loading && id.equals(s.loadingId)) { // already being loaded: just wait for it (the slot runs jobs in order)
            s.exec.execute(() -> { if (after != null) App.MAIN.post(after); });
            return;
        }
        s.loading = true;
        s.loadingId = id;
        StackTraceElement[] st = new Throwable().getStackTrace();
        StringBuilder who = new StringBuilder();
        for (int k = 1; k < Math.min(5, st.length); k++) who.append(st[k].getClassName().replace("com.pocketai.assistant.", "")).append('.').append(st[k].getMethodName()).append(" < ");
        android.util.Log.i("PocketAI", "load " + id + " requested by " + who);
        App.emit("model", App.obj("state", "loading", "id", id, "slot", s.name));
        s.exec.execute(() -> {
            if (s.h != 0) { nativeUnload(s.h); s.h = 0; s.id = ""; }
            boolean big = s == BIG;
            Kokoro.release(); // free the voice engine before a model loads
            // Only one model in memory at a time: phones kill apps that hold two (8 GB RAM is shared with other apps).
            Slot other = big ? FAST : BIG;
            if (other.h != 0) {
                try { other.exec.submit(() -> { if (other.h != 0) { nativeUnload(other.h); other.h = 0; other.id = ""; } }).get(20, java.util.concurrent.TimeUnit.SECONDS); } catch (Exception ignored) {}
                App.emit("model", App.obj("state", "off", "slot", other.name));
            }
            int ctx = big ? App.num("ctx", 2048) : Math.min(App.num("ctx", 2048), 2048);
            int th = App.num("threads", 4);
            if (th > 6) { th = 4; App.prefs().edit().putInt("threads", 4).apply(); } // small cores slow everything down
            long h = nativeLoad(f.getAbsolutePath(), ctx, th);
            s.h = h; s.id = h != 0 ? id : ""; s.loading = false; s.loadingId = ""; s.lastUse = System.currentTimeMillis();
            if (h != 0) { // warm up: read the instructions now so the first question starts faster
                try {
                    String sys = Assistant.systemPrompt(false, true, Models.find(id) == null ? id : Models.find(id).optString("name"));
                    String prompt = new String(nativeFormat(h, new String[]{"system", "user"}, new String[]{sys, "hi"}), StandardCharsets.UTF_8);
                    int cut = prompt.lastIndexOf("hi");
                    if (cut > 0) prompt = prompt.substring(0, cut);
                    long w0 = System.currentTimeMillis();
                    nativeGenerate(h, prompt, 0, 0f, 0.9f, piece -> true);
                    android.util.Log.i("PocketAI", "warm-up " + (System.currentTimeMillis() - w0) + " ms");
                } catch (Throwable ignored) {}
            }
            App.emit("model", App.obj("state", h != 0 ? "ready" : "error", "id", id, "slot", s.name));
            if (after != null) App.MAIN.post(after);
            if (big) scheduleIdleUnload();
            scheduleSleep();
        });
    }

    /** Free memory in bytes that Android says is available now. */
    public static long availMem() {
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        App.I.getSystemService(android.app.ActivityManager.class).getMemoryInfo(mi);
        return mi.availMem;
    }

    /** True if this model can be swapped in without Android killing the app. */
    public static boolean fits(String id) {
        File f = Models.file(id);
        long have = availMem() + (FAST.ready() ? Models.file(FAST.id).length() : 0) + (BIG.ready() ? Models.file(BIG.id).length() : 0);
        return f.length() + 900_000_000L < have;
    }

    /** Old single-model API: "Use" button = fast model. */
    public static void load(String id, Runnable after) {
        App.prefs().edit().putString("fastModel", id).apply();
        load(FAST, id, after);
    }

    public static void ensureLoaded(Runnable after) {
        if (BIG.ready()) { if (after != null) App.MAIN.post(after); return; }
        ensure(FAST, roleModel("fast"), after);
    }

    public static void ensure(Slot s, String id, Runnable after) {
        if (id == null || id.isEmpty()) { if (after != null) App.MAIN.post(after); return; }
        if (s.ready() && s.id.equals(id)) { s.lastUse = System.currentTimeMillis(); if (after != null) App.MAIN.post(after); return; }
        load(s, id, after);
    }

    private static void scheduleIdleUnload() {
        App.MAIN.postDelayed(() -> {
            if (BIG.ready() && !BIG.busy && System.currentTimeMillis() - BIG.lastUse >= BIG_IDLE_MS) {
                unload(BIG);
                // back to the light model, unless light sleep will free it anyway
                if (Power.isOn() && (MainActivity.visible || !App.flag("lowRam", true))) App.MAIN.postDelayed(() -> ensureLoaded(null), 1500);
            }
            else if (BIG.ready()) scheduleIdleUnload();
        }, BIG_IDLE_MS + 1000);
    }

    // ---- light sleep: when nobody has used the AI for a while and the app isn't open, free its memory.
    //      Only the small "Hey Nova" listener keeps running; the AI reloads as soon as the wake word is heard.
    static final long SLEEP_MS = 5 * 60 * 1000; // 5 min: fewer slow reloads, still frees memory when unused
    private static final Runnable SLEEP = Llama::sleepNow;

    static void scheduleSleep() {
        App.MAIN.removeCallbacks(SLEEP);
        App.MAIN.postDelayed(SLEEP, SLEEP_MS + 1000);
    }

    private static void sleepNow() {
        if (!App.flag("lowRam", true) || MainActivity.visible) return;
        long idle = System.currentTimeMillis() - Math.max(FAST.lastUse, BIG.lastUse);
        if (FAST.busy || BIG.busy || FAST.loading || BIG.loading || Agent.isRunning() || Speaker.isSpeaking() || idle < SLEEP_MS) {
            if (FAST.ready() || BIG.ready()) scheduleSleep();
            return;
        }
        if (!FAST.ready() && !BIG.ready()) return;
        android.util.Log.i("PocketAI", "light sleep: AI unloaded, only the wake word listener is running");
        unload();
        new Thread(Kokoro::release).start();
    }

    public static void unload(Slot s) {
        long h = s.h;
        if (h != 0) nativeStop(h);
        s.exec.execute(() -> {
            if (s.h != 0) { nativeUnload(s.h); s.h = 0; }
            s.id = "";
            App.emit("model", App.obj("state", "off", "slot", s.name));
        });
    }

    public static void unload() { unload(FAST); unload(BIG); }

    public static void stop() { if (FAST.h != 0) nativeStop(FAST.h); if (BIG.h != 0) nativeStop(BIG.h); }

    /** Frees whichever slot holds this model (used when deleting it). */
    public static void release(String id) {
        if (id.equals(FAST.id)) unload(FAST);
        if (id.equals(BIG.id)) unload(BIG);
    }

    /** msgs: list of {role, content}. Streams text on the main thread. */
    public static void chat(Slot s, List<String[]> msgs, int maxTokens, float temp, Stream out) {
        s.exec.execute(() -> {
            if (s.h == 0) { App.MAIN.post(() -> out.onDone("", false)); return; }
            s.busy = true; s.lastUse = System.currentTimeMillis();
            // keep the processor running at full speed while writing, even with the screen off
            android.os.PowerManager.WakeLock wl = App.I.getSystemService(android.os.PowerManager.class)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "pocketai:gen");
            wl.acquire(5 * 60 * 1000L);
            String[] roles = new String[msgs.size()], contents = new String[msgs.size()];
            for (int i = 0; i < msgs.size(); i++) { roles[i] = msgs.get(i)[0]; contents[i] = msgs.get(i)[1]; }
            String prompt = new String(nativeFormat(s.h, roles, contents), StandardCharsets.UTF_8);
            StringBuilder full = new StringBuilder();
            final long t0 = System.currentTimeMillis();
            final long[] first = {0}, count = {0};
            int rc = nativeGenerate(s.h, prompt, maxTokens, temp, 0.9f, piece -> {
                String t = new String(piece, StandardCharsets.UTF_8);
                if (first[0] == 0) first[0] = System.currentTimeMillis();
                count[0]++;
                full.append(t);
                if (out != null) App.MAIN.post(() -> out.onText(t));
                return true;
            });
            s.busy = false; s.lastUse = System.currentTimeMillis(); scheduleSleep();
            if (wl.isHeld()) wl.release();
            long end = System.currentTimeMillis();
            android.util.Log.i("PocketAI", "speed " + s.id + ": prompt " + prompt.length() + " chars, first word after " + (first[0] - t0)
                    + " ms, " + count[0] + " pieces in " + (end - first[0]) + " ms = " + (count[0] * 1000 / Math.max(1, end - first[0])) + "/s");
            String res = full.toString();
            App.MAIN.post(() -> out.onDone(res, rc == 0));
        });
    }

    /** Answers about an image. The last user message must contain IMAGE_MARKER. Runs on the BIG slot's model. */
    public static void chatImage(Slot s, List<String[]> msgs, byte[] image, int maxTokens, float temp, Stream out) {
        s.exec.execute(() -> {
            if (s.h == 0) { App.MAIN.post(() -> out.onDone("", false)); return; }
            if (!nativeLoadVision(s.h, Models.mmproj(s.id).getAbsolutePath(), Math.min(4, App.num("threads", 4)))) {
                App.MAIN.post(() -> out.onDone("This model can't open its image file. Try downloading it again.", false)); return;
            }
            s.busy = true; s.lastUse = System.currentTimeMillis();
            android.os.PowerManager.WakeLock wl = App.I.getSystemService(android.os.PowerManager.class)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "pocketai:img");
            wl.acquire(5 * 60 * 1000L);
            String[] roles = new String[msgs.size()], contents = new String[msgs.size()];
            for (int i = 0; i < msgs.size(); i++) { roles[i] = msgs.get(i)[0]; contents[i] = msgs.get(i)[1]; }
            String prompt = new String(nativeFormat(s.h, roles, contents), StandardCharsets.UTF_8);
            StringBuilder full = new StringBuilder();
            long t0 = System.currentTimeMillis();
            int rc = nativeGenerateImage(s.h, prompt, image, maxTokens, temp, 0.9f, piece -> {
                String t = new String(piece, StandardCharsets.UTF_8);
                full.append(t);
                App.MAIN.post(() -> out.onText(t));
                return true;
            });
            android.util.Log.i("PocketAI", "image answer in " + (System.currentTimeMillis() - t0) + " ms, rc=" + rc);
            if (wl.isHeld()) wl.release();
            s.busy = false; s.lastUse = System.currentTimeMillis(); scheduleSleep();
            String res = full.toString();
            App.MAIN.post(() -> out.onDone(res, rc == 0));
        });
    }

    public static JSONObject status() {
        return App.obj("fast", FAST.id, "big", BIG.id, "loading", loading(), "busy", busy());
    }
}
