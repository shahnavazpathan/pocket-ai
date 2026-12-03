package com.pocketai.assistant;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Reminder alarms and the notification "Off" button. */
public class Receiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        String act = i.getAction();
        if ("com.pocketai.assistant.OFF".equals(act)) { Power.set(c, false); return; }
        if ("com.pocketai.assistant.REMIND".equals(act)) {
            long id = i.getLongExtra("id", 0);
            String text = i.getStringExtra("text");
            PendingIntent open = PendingIntent.getActivity(c, 1, new Intent(c, MainActivity.class).putExtra("tab", "notes"), PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(c, App.CH_REMIND)
                    .setSmallIcon(R.drawable.ic_mic)
                    .setContentTitle("⏰ " + App.name())
                    .setContentText(text)
                    .setCategory(Notification.CATEGORY_REMINDER)
                    .setAutoCancel(true).setContentIntent(open).build();
            c.getSystemService(NotificationManager.class).notify((int) (id % 100000) + 100, n);
            Notes.deleteReminderSilently(id);
            if (Power.isOn()) Speaker.say("Reminder: " + text, null);
        }
    }
}
