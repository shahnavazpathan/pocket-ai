package com.pocketai.assistant;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Shared app state: settings, small JSON files, notification channels, UI event bus. */
public class App extends Application {
    public static App I;
    public static final Handler MAIN = new Handler(Looper.getMainLooper());
    public static final String CH_VOICE = "voice", CH_REMIND = "remind", CH_DL = "download";

    /** The open screen (if any) receives events through this. */
    public interface UiSink { void emit(String event, JSONObject data); }
    public static volatile UiSink ui;

    @Override public void onCreate() {
        super.onCreate();
        I = this;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH_VOICE, "Listening", NotificationManager.IMPORTANCE_LOW));
        NotificationChannel r = new NotificationChannel(CH_REMIND, "Reminders", NotificationManager.IMPORTANCE_HIGH);
        r.enableVibration(true);
        nm.createNotificationChannel(r);
        nm.createNotificationChannel(new NotificationChannel(CH_DL, "Downloads", NotificationManager.IMPORTANCE_LOW));
    }

    public static void emit(String event, JSONObject data) {
        UiSink s = ui;
        if (s != null) s.emit(event, data == null ? new JSONObject() : data);
    }

    public static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        try { for (int i = 0; i + 1 < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]); } catch (Exception ignored) {}
        return o;
    }

    // ---------- settings ----------
    public static SharedPreferences prefs() { return I.getSharedPreferences("s", Context.MODE_PRIVATE); }
    public static String name() { return prefs().getString("name", "Nova"); }
    public static String str(String k, String d) { return prefs().getString(k, d); }
    public static int num(String k, int d) { return prefs().getInt(k, d); }
    public static boolean flag(String k, boolean d) { return prefs().getBoolean(k, d); }

    public static JSONObject settings() {
        SharedPreferences p = prefs();
        return obj("name", name(),
                "system", p.getString("system", ""),
                "music", p.getString("music", "auto"),
                "battery", p.getInt("battery", 20),
                "threads", p.getInt("threads", 4),
                "ctx", p.getInt("ctx", 2048),
                "temp", p.getInt("temp", 70),
                "speak", p.getBoolean("speak", true),
                "aiActions", p.getBoolean("aiActions", true),
                "strictWake", p.getBoolean("strictWake", true),
                "voiceModel", p.getString("voiceModel", "en-in"),
                "ttsLang", p.getString("ttsLang", "en-IN"),
                "model", p.getString("model", ""),
                "autoSwitch", p.getBoolean("autoSwitch", true),
                "learn", p.getBoolean("learn", true),
                "lowRam", p.getBoolean("lowRam", true),
                "expressive", p.getBoolean("expressive", true),
                "speechRate", p.getInt("speechRate", 100),
                "speechPitch", p.getInt("speechPitch", 100),
                "voice", p.getString("voice", ""),
                "theme", p.getString("theme", "system"),
                "chatModel", p.getString("chatModel", "auto"),
                "onlyMe", p.getBoolean("onlyMe", true),
                "useWhisper", p.getBoolean("useWhisper", true),
                "useHeadsetMic", p.getBoolean("useHeadsetMic", true),
                "voiceMatch", p.getInt("voiceMatch", 45));
    }

    public static void saveSettings(JSONObject j) {
        SharedPreferences.Editor e = prefs().edit();
        java.util.Iterator<String> it = j.keys();
        while (it.hasNext()) {
            String k = it.next();
            Object v = j.opt(k);
            if (v instanceof Boolean) e.putBoolean(k, (Boolean) v);
            else if (v instanceof Integer) e.putInt(k, (Integer) v);
            else if (v instanceof Number) e.putInt(k, ((Number) v).intValue());
            else if (v != null) e.putString(k, v.toString());
        }
        e.apply();
    }

    // ---------- small files ----------
    public static File file(String name) { return new File(I.getFilesDir(), name); }

    public static synchronized String readText(File f) {
        try (InputStream in = new FileInputStream(f)) { return readAll(in); } catch (Exception e) { return null; }
    }
    public static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }
    public static synchronized void writeText(File f, String s) {
        try {
            File tmp = new File(f.getPath() + ".tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(s.getBytes(StandardCharsets.UTF_8)); }
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
        } catch (Exception ignored) {}
    }
    public static JSONArray readArray(String name) {
        try { String s = readText(file(name)); return s == null ? new JSONArray() : new JSONArray(s); }
        catch (Exception e) { return new JSONArray(); }
    }
    public static void writeArray(String name, JSONArray a) { writeText(file(name), a.toString()); }

    public static String asset(String name) {
        try (InputStream in = I.getAssets().open(name)) { return readAll(in); } catch (Exception e) { return "[]"; }
    }
}
