package com.pocketai.assistant;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.os.PowerManager;

import java.util.concurrent.LinkedBlockingQueue;

/** Keeps model downloads going while the screen is off. */
public class DownloadService extends Service {
    private static final LinkedBlockingQueue<String> QUEUE = new LinkedBlockingQueue<>();
    private static DownloadService self;
    private Thread worker;

    public static void start(Context c, String id) {
        if (!QUEUE.contains(id) && !Models.PROGRESS.containsKey(id)) QUEUE.add(id);
        c.startForegroundService(new Intent(c, DownloadService.class));
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        self = this;
        startForeground(2, note("Starting download", 0, 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if (worker == null || !worker.isAlive()) {
            worker = new Thread(this::loop, "download");
            worker.start();
        }
        return START_NOT_STICKY;
    }

    private void loop() {
        PowerManager.WakeLock wl = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pocketai:dl");
        wl.acquire(6 * 60 * 60 * 1000L);
        try {
            String id;
            while ((id = QUEUE.poll()) != null) {
                String err = Models.download(id);
                App.emit("dlDone", App.obj("id", id, "ok", err == null, "error", err == null ? "" : err));
                if (err == null && !Models.isVoice(id) && !Llama.isLoaded()) {
                    String mid = id;
                    App.MAIN.post(() -> Llama.load(mid, null));
                }
            }
        } finally {
            wl.release();
            self = null;
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    static void progress(String id, long done, long total) {
        DownloadService s = self;
        if (s == null) return;
        org.json.JSONObject m = Models.find(id);
        String name = m == null ? id : m.optString("name");
        s.getSystemService(NotificationManager.class).notify(2, s.note(name, done, total));
    }

    private Notification note(String title, long done, long total) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        int pct = total > 0 ? (int) (done * 100 / total) : 0;
        return new Notification.Builder(this, App.CH_DL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(total > 0 ? pct + "%  ·  " + (done >> 20) + " / " + (total >> 20) + " MB" : "")
                .setProgress(100, pct, total <= 0)
                .setOngoing(true).setOnlyAlertOnce(true)
                .setContentIntent(open).build();
    }
}
