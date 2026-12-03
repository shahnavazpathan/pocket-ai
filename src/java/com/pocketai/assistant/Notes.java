package com.pocketai.assistant;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

/** Notes and reminders, saved privately on the phone. */
public class Notes {
    public static synchronized JSONArray list() { return App.readArray("notes.json"); }

    public static synchronized void add(String text) {
        JSONArray a = list(), n = new JSONArray();
        n.put(App.obj("id", System.currentTimeMillis(), "text", text, "time", System.currentTimeMillis()));
        for (int i = 0; i < a.length(); i++) n.put(a.opt(i));
        App.writeArray("notes.json", n);
        App.emit("notes", null);
    }

    public static synchronized void delete(long id) {
        App.writeArray("notes.json", without(list(), id));
        App.emit("notes", null);
    }

    public static synchronized JSONArray reminders() { return App.readArray("reminders.json"); }

    public static synchronized void addReminder(String text, long at) {
        long id = System.currentTimeMillis();
        JSONArray a = reminders();
        a.put(App.obj("id", id, "text", text, "at", at));
        App.writeArray("reminders.json", a);
        schedule(App.I, id, text, at);
        App.emit("notes", null);
    }

    public static synchronized void deleteReminder(long id) {
        AlarmManager am = App.I.getSystemService(AlarmManager.class);
        am.cancel(pi(App.I, id, ""));
        App.writeArray("reminders.json", without(reminders(), id));
        App.emit("notes", null);
    }

    static synchronized void deleteReminderSilently(long id) {
        App.writeArray("reminders.json", without(reminders(), id));
        App.emit("notes", null);
    }

    static void schedule(Context c, long id, String text, long at) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent p = pi(c, id, text);
        try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p); }
        catch (SecurityException e) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p); }
    }

    static PendingIntent pi(Context c, long id, String text) {
        Intent i = new Intent(c, Receiver.class).setAction("com.pocketai.assistant.REMIND")
                .putExtra("id", id).putExtra("text", text);
        return PendingIntent.getBroadcast(c, (int) (id % Integer.MAX_VALUE), i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static JSONArray without(JSONArray a, long id) {
        JSONArray n = new JSONArray();
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && o.optLong("id") != id) n.put(o); }
        return n;
    }
}
