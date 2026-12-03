package com.pocketai.assistant;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Model catalog, files on disk, and resumable downloads. */
public class Models {
    /** id -> progress (bytes done). */
    public static final Map<String, long[]> PROGRESS = new ConcurrentHashMap<>();
    public static final Map<String, Boolean> CANCEL = new ConcurrentHashMap<>();

    public static File dir() {
        File d = App.I.getExternalFilesDir("models");
        if (d == null) d = new File(App.I.getFilesDir(), "models");
        d.mkdirs();
        return d;
    }
    public static File voiceDir() { File d = new File(App.I.getFilesDir(), "vosk"); d.mkdirs(); return d; }

    public static JSONArray catalog() {
        try {
            JSONArray a = new JSONArray(App.asset("models.json"));
            JSONArray c = App.readArray("custom_models.json");
            for (int i = 0; i < c.length(); i++) a.put(c.get(i));
            return a;
        } catch (Exception e) { return new JSONArray(); }
    }
    public static JSONArray voiceCatalog() {
        try { return new JSONArray(App.asset("voice_models.json")); } catch (Exception e) { return new JSONArray(); }
    }

    public static JSONObject find(String id) {
        JSONArray a = catalog();
        for (int i = 0; i < a.length(); i++) if (id.equals(a.optJSONObject(i).optString("id"))) return a.optJSONObject(i);
        a = voiceCatalog();
        for (int i = 0; i < a.length(); i++) if (id.equals(a.optJSONObject(i).optString("id"))) return a.optJSONObject(i);
        return null;
    }

    public static boolean isVoice(String id) {
        JSONArray a = voiceCatalog();
        for (int i = 0; i < a.length(); i++) if (id.equals(a.optJSONObject(i).optString("id"))) return true;
        return false;
    }

    public static File file(String id) { return new File(dir(), id + ".gguf"); }
    /** The "eyes" file of a vision model (projector). */
    public static File mmproj(String id) { return new File(dir(), id + ".mmproj"); }
    public static boolean isVision(String id) { JSONObject m = find(id); return m != null && !m.optString("mmproj").isEmpty(); }
    /** First downloaded model that can see images. */
    public static String visionModel() {
        String pick = App.str("visionModel", "");
        if (!pick.isEmpty() && file(pick).exists() && mmproj(pick).exists()) return pick;
        JSONArray a = catalog();
        for (int i = 0; i < a.length(); i++) { String id = a.optJSONObject(i).optString("id"); if (isVision(id) && file(id).exists() && mmproj(id).exists()) return id; }
        return "";
    }
    public static File part(String id) { return new File(isVoice(id) ? voiceDir() : dir(), id + ".part"); }
    public static File voiceModel(String id) { return new File(voiceDir(), id); }
    public static boolean voiceReady(String id) {
        if (id.startsWith("whisper")) return new File(voiceDir(), id + ".bin").exists();
        if (id.equals("spk")) return new File(voiceModel(id), "mfcc.conf").exists() || new File(voiceModel(id), "final.ext.raw").exists();
        return new File(voiceModel(id), "conf").exists() || new File(voiceModel(id), "am").exists();
    }

    /** Smallest downloaded model: the best choice for the always-on fast slot. */
    public static String smallestDownloaded() {
        JSONArray a = catalog(); String best = ""; long size = Long.MAX_VALUE;
        for (int i = 0; i < a.length(); i++) {
            String id = a.optJSONObject(i).optString("id"); File f = file(id);
            if (f.exists() && f.length() < size) { size = f.length(); best = id; }
        }
        return best;
    }

    public static String firstDownloaded() {
        JSONArray a = catalog();
        for (int i = 0; i < a.length(); i++) { String id = a.optJSONObject(i).optString("id"); if (file(id).exists()) return id; }
        return null;
    }

    /** Catalog with live status for the screen. */
    public static JSONObject status() {
        JSONObject out = new JSONObject();
        try {
            JSONArray a = catalog();
            for (int i = 0; i < a.length(); i++) decorate(a.optJSONObject(i), false);
            JSONArray v = voiceCatalog();
            for (int i = 0; i < v.length(); i++) decorate(v.optJSONObject(i), true);
            out.put("models", a); out.put("voice", v);
            out.put("loaded", Llama.FAST.id); out.put("big", Llama.BIG.id); out.put("loading", Llama.loading());
            out.put("roles", App.obj("fast", Llama.roleModel("fast"), "smart", Llama.roleModel("smart"), "uncensored", Llama.roleModel("uncensored")));
            out.put("kokoro", Kokoro.status());
            out.put("freeGb", dir().getUsableSpace() / 1e9);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            App.I.getSystemService(android.app.ActivityManager.class).getMemoryInfo(mi);
            out.put("ramGb", mi.totalMem / 1e9); out.put("ramFreeGb", mi.availMem / 1e9);
        } catch (Exception ignored) {}
        return out;
    }

    private static void decorate(JSONObject m, boolean voice) throws Exception {
        String id = m.optString("id");
        boolean have = voice ? voiceReady(id) : file(id).exists() && (m.optString("mmproj").isEmpty() || mmproj(id).exists());
        if (!m.optString("mmproj").isEmpty()) m.put("size", m.optLong("size") + m.optLong("mmprojSize"));
        m.put("have", have);
        long[] p = PROGRESS.get(id);
        if (p != null) { m.put("done", p[0]); m.put("downloading", true); }
        else if (part(id).exists()) m.put("done", part(id).length());
    }

    public static void addCustom(String url, String name) {
        JSONArray c = App.readArray("custom_models.json");
        String file = url.substring(url.lastIndexOf('/') + 1).replaceAll("\\?.*", "");
        String id = "custom-" + Math.abs(url.hashCode());
        c.put(App.obj("id", id, "name", name.isEmpty() ? file : name, "url", url, "file", file, "size", 0,
                "ram", 0, "speed", "?", "tag", "custom", "note", "Your model", "tps", "?"));
        App.writeArray("custom_models.json", c);
    }

    public static void delete(String id) {
        CANCEL.put(id, true);
        Llama.release(id);
        if (Kokoro.ID.equals(id)) { Kokoro.delete(); return; }
        for (String r : new String[]{"fast", "smart", "uncensored"}) if (id.equals(App.str(r + "Model", ""))) App.prefs().edit().remove(r + "Model").apply();
        mmproj(id).delete(); new File(dir(), id + ".mmproj.part").delete();
        if (id.startsWith("whisper")) { Whisper.release(); new File(voiceDir(), id + ".bin").delete(); }
        else if (isVoice(id)) deleteTree(voiceModel(id)); else file(id).delete();
        part(id).delete();
        if (id.startsWith("custom-")) {
            JSONArray c = App.readArray("custom_models.json"), n = new JSONArray();
            for (int i = 0; i < c.length(); i++) if (!id.equals(c.optJSONObject(i).optString("id"))) n.put(c.opt(i));
            App.writeArray("custom_models.json", n);
        }
    }

    static void deleteTree(File f) {
        File[] k = f.listFiles();
        if (k != null) for (File x : k) deleteTree(x);
        f.delete();
    }

    /** Blocking download with resume. Returns null on success, else an error message. */
    public static String download(String id) {
        if (Kokoro.ID.equals(id)) return Kokoro.download();
        JSONObject m = find(id);
        if (m == null) return "Unknown model";
        boolean voice = isVoice(id);
        File part = part(id);
        CANCEL.remove(id);
        try {
            PROGRESS.put(id, new long[]{part.exists() ? part.length() : 0});
            long total = m.optLong("size", 0) + m.optLong("mmprojSize", 0);
            if (!m.optString("mmproj").isEmpty() && !mmproj(id).exists()) { // the "eyes" file first
                File mp = new File(dir(), id + ".mmproj.part");
                String e2 = fetch(m.optString("mmproj"), mp, id, 0, total);
                if (e2 != null) return e2;
                if (!mp.renameTo(mmproj(id))) return "Could not save";
            }
            long base = m.optString("mmproj").isEmpty() ? 0 : m.optLong("mmprojSize", 0);
            String err = file(id).exists() ? null : fetch(m.optString("url"), part, id, base, total > 0 ? total : m.optLong("size", 0));
            if (err != null) return err;
            if (file(id).exists()) return null;
            if (voice && id.startsWith("whisper")) {
                if (!part.renameTo(new File(voiceDir(), id + ".bin"))) return "Could not save";
            } else if (voice) {
                unzip(part, voiceModel(id));
                part.delete();
                if (!voiceReady(id)) return "Voice model broken";
            } else {
                if (!isGguf(part)) { part.delete(); return "Not a GGUF model file"; }
                if (!part.renameTo(file(id))) return "Could not save";
            }
            return null;
        } catch (Exception e) {
            return "Network problem, tap to resume";
        } finally {
            PROGRESS.remove(id);
        }
    }

    /**
     * Downloads url into file (resuming a partial file). Progress is reported for id as base + bytes of this file,
     * out of grand (0 = this file's size). Returns null when complete, else a short error.
     */
    public static String fetch(String url, File part, String id, long base, long grand) {
        try {
            long have = part.exists() ? part.length() : 0;
            HttpURLConnection c = null;
            for (int hop = 0; hop < 8; hop++) {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(20000); c.setReadTimeout(60000);
                c.setRequestProperty("User-Agent", "PocketAI-Android");
                if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    url = new URL(new URL(url), loc).toString();
                    continue;
                }
                break;
            }
            int code = c.getResponseCode();
            if (code == 416) { have = part.length(); }
            else if (code == 200) { have = 0; }
            else if (code != 206) return "Server error " + code;
            long total = code == 206 ? have + c.getContentLengthLong() : code == 200 ? c.getContentLengthLong() : have;
            if (total > 0 && dir().getUsableSpace() < (total - have) + 200_000_000L) { c.disconnect(); return "Not enough storage"; }
            long g = grand > 0 ? grand : total;
            if (code != 416) {
                try (InputStream in = c.getInputStream(); RandomAccessFile out = new RandomAccessFile(part, "rw")) {
                    out.setLength(have); out.seek(have);
                    byte[] buf = new byte[1 << 16]; int n; long last = 0;
                    while ((n = in.read(buf)) > 0) {
                        if (Boolean.TRUE.equals(CANCEL.get(id))) return "Paused";
                        out.write(buf, 0, n); have += n;
                        long[] p = PROGRESS.get(id);
                        if (p != null) p[0] = base + have;
                        long now = System.currentTimeMillis();
                        if (now - last > 700) { last = now; App.emit("dl", App.obj("id", id, "done", base + have, "total", g)); DownloadService.progress(id, base + have, g); }
                    }
                }
            }
            c.disconnect();
            if (total > 0 && part.length() < total) return "Download stopped, tap to resume";
            return null;
        } catch (Exception e) {
            return "Network problem, tap to resume";
        }
    }

    static boolean isGguf(File f) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            byte[] b = new byte[4]; r.readFully(b);
            return b[0] == 'G' && b[1] == 'G' && b[2] == 'U' && b[3] == 'F';
        } catch (Exception e) { return false; }
    }

    /** Unzips a Vosk model; strips the single top folder inside the zip. */
    static void unzip(File zip, File dest) throws Exception {
        deleteTree(dest); dest.mkdirs();
        String destPath = dest.getCanonicalPath() + File.separator;
        try (ZipInputStream z = new ZipInputStream(new java.io.FileInputStream(zip))) {
            ZipEntry e; byte[] buf = new byte[1 << 16];
            while ((e = z.getNextEntry()) != null) {
                String name = e.getName();
                int slash = name.indexOf('/');
                if (slash < 0) continue;
                name = name.substring(slash + 1);
                if (name.isEmpty()) continue;
                File out = new File(dest, name);
                if (!out.getCanonicalPath().startsWith(destPath)) continue;
                if (e.isDirectory()) { out.mkdirs(); continue; }
                out.getParentFile().mkdirs();
                try (FileOutputStream o = new FileOutputStream(out)) { int n; while ((n = z.read(buf)) > 0) o.write(buf, 0, n); }
            }
        }
    }
}
