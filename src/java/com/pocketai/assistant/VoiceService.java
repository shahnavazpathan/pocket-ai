package com.pocketai.assistant;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.BatteryManager;
import android.os.IBinder;
import android.os.VibrationEffect;
import android.os.Vibrator;

import org.json.JSONObject;

/** Always-on wake word listener (foreground service with a notification). */
public class VoiceService extends Service {
    public static volatile boolean running;
    public static volatile VoiceService self;
    private ToneGenerator tone;
    private final BroadcastReceiver battery = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / Math.max(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
            int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
            boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
            int limit = App.num("battery", 20);
            if (!charging && limit > 0 && level <= limit) {
                Speaker.say("Battery low. Turning myself off.", null);
                App.MAIN.postDelayed(() -> Power.set(c, false), 2500);
            }
        }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        try { tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 60); } catch (Exception ignored) {}
        registerReceiver(battery, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        boolean restart = intent == null; // Android restarted us after the app was closed in the background
        if (restart && !Power.isOn()) { stopSelf(); return START_NOT_STICKY; }
        try {
            startForeground(1, note("Say \"Hey " + App.name() + "\""), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } catch (Exception e) { // not allowed to use the mic right now (Android blocks the mic for apps started in the background)
            android.util.Log.w("PocketAI", "voice service could not start", e);
            if (restart) askToReopen(); else {
                App.prefs().edit().putBoolean("on", false).apply();
                App.emit("power", App.obj("on", false, "error", "start-failed"));
            }
            stopSelf();
            return START_NOT_STICKY;
        }
        if (restart) android.util.Log.i("PocketAI", "voice service restarted after the app was closed");
        running = true;
        self = this;
        Speaker.init();
        App.MAIN.postDelayed(() -> { if (running && !Speaker.isSpeaking() && !Llama.loading()) Speaker.warm(); }, 12_000); // after the AI model has loaded
        String action = intent == null ? null : intent.getAction();
        if ("talk".equals(action)) { onWake(); return START_NOT_STICKY; }
        String err = Voice.startWake(new Voice.Listener() {
            @Override public void onWake() { VoiceService.this.onWake(); }
            @Override public void onPartial(String t) {}
            @Override public void onCommand(String t) {}
        });
        if (err != null) App.emit("voice", App.obj("state", "error", "error", err));
        else App.emit("voice", App.obj("state", "wake"));
        return START_STICKY;
    }

    /** The mic only gives silence (Android blocks the mic for services started in the background). */
    void micBlocked() {
        update("Mic blocked by Android — tap to fix");
        askToReopen();
    }

    /** Shown when Android closed the app and won't let the mic restart by itself. */
    private void askToReopen() {
        PendingIntent on = PendingIntent.getActivity(this, 9, new Intent(this, ToggleActivity.class).putExtra("on", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, App.CH_REMIND)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(App.name() + " was stopped by Android")
                .setContentText("Tap to turn \"Hey " + App.name() + "\" back on")
                .setAutoCancel(true).setContentIntent(on).build();
        getSystemService(NotificationManager.class).notify(7, n);
    }

    /** Wake word heard: beep, then listen to the command. */
    /** Each wake starts a new turn; replies from an older (interrupted) turn are ignored. */
    private volatile int turn;

    void onWake() {
        turn++;
        Speaker.stop();
        Assistant.cancel("voice");        // an older request still loading/working must not act later
        if (Llama.busy()) Llama.stop();   // interrupted while still writing: drop the old answer
        Agent.stop();
        Llama.ensureLoaded(null); // wake from light sleep: load the AI while the user is still talking
        Speaker.warm(); // get the natural voice ready while the user is still talking
        Duck.lower();   // turn the music down so the user can be heard
        Chime.start();
        Overlay.show(App.name() + " is listening…");
        update("Listening…");
        App.emit("voice", App.obj("state", "listening"));
        Voice.Listener l = new Voice.Listener() {
            @Override public void onWake() {}
            @Override public void onPartial(String t) { App.emit("voice", App.obj("state", "partial", "text", t)); }
            @Override public void onCommand(String t) { handle(t); }
        };
        if (Voice.isListening()) Voice.setCommandListener(l); else Voice.listenOnce(l);
    }

    void handle(String text) {
        android.util.Log.i("PocketAI", "handle: " + text);
        if (text == null || text.trim().isEmpty()) { Overlay.answer("Didn't catch that", 1500); idle(); return; }
        App.emit("voice", App.obj("state", "heard", "text", text));
        update("“" + text + "”");
        Chats.add("voice", "user", text, null);
        final boolean talk = App.flag("speak", true);
        final int myTurn = ++turn;
        Assistant.ask("voice", text, true, new Assistant.Reply() {
            final StringBuilder all = new StringBuilder();
            String fed = "";          // visible text already handed to the voice
            boolean started;
            @Override public void restart() { if (myTurn != turn) return; if (started) Speaker.stop(); all.setLength(0); fed = ""; started = false; }
            /** Speak each sentence as soon as it is written (not after the whole answer). */
            @Override public void text(String d) {
                if (!talk || myTurn != turn) return;
                all.append(d);
                String s = all.toString();
                String lead = s.trim();
                if (lead.startsWith("{") || lead.startsWith("[")) return;           // tool call, not speech
                if (s.contains("<think>") && !s.contains("</think>")) return;      // still thinking
                String vis = s.replaceAll("(?s)<think>.*?</think>", "").replaceFirst("^\\s+", "");
                if (!vis.startsWith(fed) || vis.length() == fed.length()) return;
                if (!started) { Speaker.begin(); started = true; }
                Speaker.add(vis.substring(fed.length()));
                fed = vis;
            }
            @Override public void done(String full, JSONObject action) {
                if (myTurn != turn) { // the user interrupted with a new "Hey Nova": keep the text, but don't speak it
                    if (!full.isEmpty()) Chats.add("voice", "assistant", full, action);
                    android.util.Log.i("PocketAI", "old reply dropped (interrupted)");
                    return;
                }
                if (!full.isEmpty()) Chats.add("voice", "assistant", full, action);
                App.emit("voice", App.obj("state", "reply", "text", full, "act", action == null ? JSONObject.NULL : action));
                update(full.isEmpty() ? "Say \"Hey " + App.name() + "\"" : full);
                Overlay.answer(full.isEmpty() ? "Done" : full, 30000);
                boolean ask = action != null && action.optBoolean("confirm");
                if (!talk && !ask) { if (started) Speaker.stop(); idle(); return; }
                Runnable after = () -> { if (ask) onWake(); else { Overlay.answer(full, 2500); idle(); } };
                String vis = full.replaceAll("(?s)<think>.*?</think>", "").trim();
                if (started && action == null && vis.startsWith(fed.trim())) {
                    Speaker.add(vis.substring(fed.trim().length())); // the rest that hasn't been spoken yet
                    Speaker.end(after);
                } else Speaker.say(full, after);
                android.util.Log.i("PocketAI", "reply done, streamed=" + started);
            }
        });
    }

    void idle() {
        Duck.release(); // music back to normal volume
        App.emit("voice", App.obj("state", "wake"));
        App.MAIN.postDelayed(() -> update("Say \"Hey " + App.name() + "\""), 4000);
    }

    void update(String text) {
        if (!running) return;
        getSystemService(NotificationManager.class).notify(1, note(text));
    }

    private Notification note(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent off = PendingIntent.getBroadcast(this, 0, new Intent(this, Receiver.class).setAction("com.pocketai.assistant.OFF"), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent talk = PendingIntent.getService(this, 1, new Intent(this, VoiceService.class).setAction("talk"), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, App.CH_VOICE)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(App.name() + " is on")
                .setContentText(text)
                .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "🎙 Talk", talk).build())
                .addAction(new Notification.Action.Builder(null, "⏻ Off", off).build())
                .build();
    }

    @Override public void onDestroy() {
        running = false;
        self = null;
        try { unregisterReceiver(battery); } catch (Exception ignored) {}
        Voice.stopWake();
        Voice.cancelCommand();
        if (tone != null) tone.release();
        if (App.flag("on", false)) { // stopped by the system, not by the user: stay On and come back
            android.util.Log.w("PocketAI", "voice service stopped by the system, restarting");
            App.MAIN.postDelayed(() -> Watchdog.restart(App.I, "service stopped"), 3000);
        }
        super.onDestroy();
    }
}
