package com.pocketai.assistant;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;

/**
 * Keeps the app running while Nova writes a reply, so leaving the app doesn't freeze the answer
 * (HyperOS freezes background apps that have no foreground service).
 */
public class ReplyService extends Service {
    private static int active;
    private static boolean fg; // startForeground() has run; stopping earlier makes Android close the app

    public static synchronized void begin(Context c) {
        active++;
        if (active == 1) {
            try { c.startForegroundService(new Intent(c, ReplyService.class)); } catch (Exception ignored) {}
        }
    }

    public static synchronized void end(Context c) {
        if (active > 0) active--;
        if (active == 0 && fg) c.stopService(new Intent(c, ReplyService.class));
        // if not yet in the foreground, onStartCommand stops the service right after startForeground()
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        PendingIntent open = PendingIntent.getActivity(this, 3, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, App.CH_DL)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(App.name() + " is writing…")
                .setContentText("Tap to see the answer")
                .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open).build();
        try { startForeground(4, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC); } catch (Exception e) { android.util.Log.w("PocketAI", "reply service", e); }
        synchronized (ReplyService.class) { fg = true; if (active == 0) stopSelf(); }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        synchronized (ReplyService.class) { fg = false; }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
