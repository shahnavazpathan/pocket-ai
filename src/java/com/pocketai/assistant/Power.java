package com.pocketai.assistant;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.service.quicksettings.TileService;

/** The big On/Off switch. Off = no microphone, model removed from RAM. */
public class Power {
    public static boolean isOn() { return App.flag("on", false); }

    /** Must be called while the app (or its tile/notification) is in front, so the mic may start. */
    public static String set(Context c, boolean on) {
        App.prefs().edit().putBoolean("on", on).apply();
        String err = null;
        if (on) {
            if (c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) err = "need-mic";
            else if (Voice.ensureModel() != null) err = "no-voice-model";
            if (err == null) {
                try { c.startForegroundService(new Intent(c, VoiceService.class)); }
                catch (Exception e) { err = "start-failed"; }
            }
            Llama.ensureLoaded(null);
            Speaker.init();
            Watchdog.schedule(c);
        } else {
            c.stopService(new Intent(c, VoiceService.class));
            Speaker.stop();
            Watchdog.cancel(c);
            // freeing the engines can wait for a job in progress: never do that on the screen's thread (it froze the app)
            new Thread(() -> { Voice.release(); Llama.unload(); Kokoro.release(); }, "power-off").start();
        }
        App.emit("power", App.obj("on", on, "error", err == null ? "" : err));
        refreshTile(c);
        return err;
    }

    public static void refreshTile(Context c) {
        try { TileService.requestListeningState(c, new ComponentName(c, ToggleTile.class)); } catch (Exception ignored) {}
    }
}
