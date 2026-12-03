package com.pocketai.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Test hook: "adb shell am broadcast -a com.pocketai.assistant.TEST --es text 'play a song'" acts as if the text was spoken.
 *  Protected by the DUMP permission, which only the computer's adb shell has, not other apps. */
public class TestReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        String dl = i.getStringExtra("download");
        if (dl != null) { for (String id : dl.split(",")) DownloadService.start(c, id.trim()); return; }
        String role = i.getStringExtra("role");
        if (role != null) { String[] kv = role.split("="); App.prefs().edit().putString(kv[0] + "Model", kv[1]).apply(); return; }
        String voice = i.getStringExtra("voice");
        if (voice != null) { App.prefs().edit().putString("voice", voice).apply(); return; }
        String say = i.getStringExtra("say");
        if (say != null) { App.MAIN.post(() -> Speaker.say(say, null)); return; }
        if (i.hasExtra("threads")) { App.prefs().edit().putInt("threads", i.getIntExtra("threads", 4)).apply(); Llama.unload(); return; }
        if (i.hasExtra("play")) { // plays a test recording through the speaker (as if someone spoke)
            try {
                android.media.MediaPlayer mp = new android.media.MediaPlayer();
                mp.setAudioAttributes(new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).build());
                mp.setDataSource(new java.io.File(c.getExternalFilesDir(null), i.getStringExtra("play")).getAbsolutePath());
                mp.setOnCompletionListener(android.media.MediaPlayer::release);
                mp.prepare(); mp.start();
                android.util.Log.i("PocketAI", "test playing " + i.getStringExtra("play"));
            } catch (Exception e) { android.util.Log.w("PocketAI", "test play", e); }
            return;
        }
        if (i.hasExtra("power")) { boolean on = i.getBooleanExtra("power", false); App.MAIN.post(() -> android.util.Log.i("PocketAI", "test power " + on + " -> " + Power.set(c, on))); return; }
        if (i.hasExtra("setStr")) { String[] kv = i.getStringExtra("setStr").split("=", 2); App.prefs().edit().putString(kv[0], kv[1]).apply(); return; }
        if (i.hasExtra("setInt")) { String[] kv = i.getStringExtra("setInt").split("=", 2); App.prefs().edit().putInt(kv[0], Integer.parseInt(kv[1])).apply(); return; }
        if (i.hasExtra("purgeDanger")) { // delete chats that contain weapon instructions
            org.json.JSONArray all = Chats.summaries();
            for (int k = 0; k < all.length(); k++) {
                String id = all.optJSONObject(k).optString("id");
                org.json.JSONArray m = Chats.messages(id);
                for (int j = 0; j < m.length(); j++) if (Assistant.dangerous(m.optJSONObject(j).optString("content"))) { Chats.delete(id); android.util.Log.i("PocketAI", "deleted chat " + id); break; }
            }
            return;
        }
        if (i.hasExtra("setBool")) { String[] kv = i.getStringExtra("setBool").split("=", 2); App.prefs().edit().putBoolean(kv[0], Boolean.parseBoolean(kv[1])).apply(); return; }
        if (i.hasExtra("collect")) { Voice.collectUntil = System.currentTimeMillis() + i.getIntExtra("collect", 10) * 60_000L; android.util.Log.i("PocketAI", "collecting wake tuning clips"); return; }
        if (i.hasExtra("saveMic")) { Voice.dumpMic(new java.io.File(c.getExternalFilesDir(null), "mic.wav")); return; }
        if (i.hasExtra("enrollTest")) { App.MAIN.post(() -> android.util.Log.i("PocketAI", "enroll start: " + Voice.enroll((d, t, m) -> android.util.Log.i("PocketAI", "enroll " + d + "/" + t + ": " + m)))); return; }
        if (i.hasExtra("forgetWake")) { PersonalWake.forget(); android.util.Log.i("PocketAI", "wake training removed"); return; }
        if (i.hasExtra("relaxTest")) { String f = i.getStringExtra("relaxTest"); new Thread(() -> { short[] au = PersonalWake.readWav(new java.io.File(c.getExternalFilesDir(null), f)); long t0 = System.currentTimeMillis(); android.util.Log.i("PocketAI", "relaxTest " + f + ": " + WakeWord.soundsLikeName(au) + " in " + (System.currentTimeMillis() - t0) + " ms"); }).start(); return; }
        if (i.hasExtra("feed")) { Voice.inject(new java.io.File(c.getExternalFilesDir(null), i.getStringExtra("feed"))); return; }
        if (i.hasExtra("learn")) { String t = i.getStringExtra("learn"); App.MAIN.post(() -> Profile.learnLater(t)); return; }
        if (i.hasExtra("clearTest")) { Profile.save(new org.json.JSONObject()); Chats.delete("test"); android.util.Log.i("PocketAI", "test data cleared"); return; }
        if (i.hasExtra("watch")) { if (i.getBooleanExtra("watch", true)) Web.watch(); else Web.hideWatch(); return; }
        if (i.hasExtra("dump")) {
            android.util.Log.i("PocketAI", "dump settings=" + App.settings() + " roles fast=" + Llama.roleModel("fast") + " smart=" + Llama.roleModel("smart")
                    + " unc=" + Llama.roleModel("uncensored") + " power=" + Power.isOn() + " fastSlot=" + Llama.FAST.id + " bigSlot=" + Llama.BIG.id + " profile=" + Profile.promptText().replace('\n', '|'));
            return;
        }
        if (i.hasExtra("agent") || i.hasExtra("image")) {
            String task = i.getStringExtra("agent"), img = i.getStringExtra("image"), q = i.getStringExtra("q");
            App.MAIN.post(() -> {
                Assistant.Reply r = new Assistant.Reply() {
                    @Override public void text(String d) {}
                    @Override public void done(String full, org.json.JSONObject action) { android.util.Log.i("PocketAI", "test reply: " + full); ReplyService.end(c); }
                };
                ReplyService.begin(c);
                if (task != null) Agent.run("test", task, false, r);
                else try {
                    byte[] b = java.nio.file.Files.readAllBytes(new java.io.File(c.getExternalFilesDir(null), img).toPath());
                    Assistant.askImage("test", q == null ? "" : q, b, r);
                } catch (Exception e) { android.util.Log.w("PocketAI", "test image", e); }
            });
            return;
        }
        String chat = i.getStringExtra("chat");
        if (chat != null) { // behaves like typing in the Chat screen
            App.MAIN.post(() -> {
                Chats.add("test", "user", chat, null);
                ReplyService.begin(c);
                Assistant.ask("test", chat, false, new Assistant.Reply() {
                    @Override public void text(String d) {}
                    @Override public void done(String full, org.json.JSONObject action) {
                        Chats.add("test", "assistant", full, action);
                        android.util.Log.i("PocketAI", "chat reply: " + full);
                        ReplyService.end(c);
                    }
                });
            });
            return;
        }
        String t = i.getStringExtra("text");
        VoiceService s = VoiceService.self;
        if (t == null) return;
        if (s != null) App.MAIN.post(() -> s.handle(t));
        else android.util.Log.w("PocketAI", "test: voice service is off");
    }
}
