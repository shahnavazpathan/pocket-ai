package com.pocketai.assistant;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

/**
 * Keeps "Hey Nova" alive: if Android stops the listener (memory, updates, reboots), bring it back.
 * Checks every 15 minutes, right after a reboot or an app update, and when the service is stopped.
 */
public class Watchdog extends BroadcastReceiver {
    static final String ACTION = "com.pocketai.assistant.WATCHDOG";

    @Override public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        Log.i("PocketAI", "watchdog: " + a + ", on=" + Power.isOn() + ", running=" + VoiceService.running);
        if (!Power.isOn()) return;
        schedule(c);
        if (!VoiceService.running) restart(c, a);
    }

    /** Starts the listener again. Opening the invisible switch screen lets Android allow the microphone. */
    static void restart(Context c, String why) {
        if (!Power.isOn() || VoiceService.running) return;
        Log.i("PocketAI", "watchdog: restarting Nova (" + why + ")");
        try {
            c.startActivity(new Intent(c, ToggleActivity.class).putExtra("on", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (Exception e) {
            Log.w("PocketAI", "watchdog: could not restart", e);
        }
    }

    static void schedule(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 15 * 60_000L, 15 * 60_000L, pi(c));
    }

    static void cancel(Context c) { c.getSystemService(AlarmManager.class).cancel(pi(c)); }

    private static PendingIntent pi(Context c) {
        return PendingIntent.getBroadcast(c, 77, new Intent(c, Watchdog.class).setAction(ACTION), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
