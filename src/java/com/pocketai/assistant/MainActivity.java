package com.pocketai.assistant;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Hosts the app screen (HTML in assets/www) and connects it to the phone features. */
public class MainActivity extends Activity implements App.UiSink {
    private WebView web;
    private boolean pageReady;
    private final List<String> queued = new ArrayList<>();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | (isDark() ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR));
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor(isDark() ? "#171717" : "#ffffff"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new Bridge(), "PA");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
                if (url.startsWith("file:")) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {}
                return true;
            }
            @Override public void onPageFinished(WebView v, String url) {
                pageReady = true;
                for (String js : queued) web.evaluateJavascript(js, null);
                queued.clear();
                handleIntent(getIntent());
            }
        });
        setContentView(web);
        App.ui = this;
        Speaker.init();
        web.loadUrl("file:///android_asset/www/index.html");
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); handleIntent(i); }

    private void handleIntent(Intent i) {
        if (i == null || !pageReady) return;
        String act = i.getAction();
        if (i.getBooleanExtra("listen", false) || Intent.ACTION_ASSIST.equals(act) || Intent.ACTION_VOICE_COMMAND.equals(act)) {
            emit("assist", null);
            i.removeExtra("listen"); i.setAction(Intent.ACTION_MAIN);
        }
        String tab = i.getStringExtra("tab");
        if (tab != null) { emit("tab", App.obj("tab", tab)); i.removeExtra("tab"); }
    }

    @Override protected void onResume() {
        super.onResume();
        App.ui = this;
        // The switch says On but the listener died (app updated or killed by the system): start it again.
        if (Power.isOn() && !VoiceService.running) Power.set(this, true);
        visible = true;
        if (Power.isOn()) Llama.ensureLoaded(null); // woke from light sleep: get the AI ready while you type
        emit("resume", null);
    }

    /** True while the Pocket AI screen is on top (the AI stays loaded then). */
    static volatile boolean visible;
    @Override protected void onPause() { visible = false; Llama.scheduleSleep(); super.onPause(); }
    @Override protected void onDestroy() { if (App.ui == this) App.ui = null; web.destroy(); super.onDestroy(); }

    @Override public void onBackPressed() { emitBack(); }
    private void emitBack() { web.evaluateJavascript("window.goBack&&goBack()", v -> { if (!"true".equals(v)) moveTaskToBack(true); }); }

    /** Sends an event to the page: window.onNative(event, data). */
    @Override public void emit(String event, JSONObject data) {
        String js = "window.onNative&&onNative(" + JSONObject.quote(event) + "," + (data == null ? "{}" : data.toString()) + ")";
        runOnUiThread(() -> { if (pageReady) web.evaluateJavascript(js, null); else queued.add(js); });
    }

    private byte[] pendingImage;
    private String pendingThumb;

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != 42 || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        new Thread(() -> {
            try {
                // shrink to 1024 px: faster for the vision model, and enough detail to read text
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { android.graphics.BitmapFactory.decodeStream(in, null, o); }
                int sample = 1; while (Math.max(o.outWidth, o.outHeight) / sample > 2048) sample *= 2;
                android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options(); o2.inSampleSize = sample;
                android.graphics.Bitmap bm;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { bm = android.graphics.BitmapFactory.decodeStream(in, null, o2); }
                float sc = Math.min(1f, 1024f / Math.max(bm.getWidth(), bm.getHeight()));
                android.graphics.Bitmap s1 = android.graphics.Bitmap.createScaledBitmap(bm, Math.max(1, (int) (bm.getWidth() * sc)), Math.max(1, (int) (bm.getHeight() * sc)), true);
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                s1.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, bo);
                pendingImage = bo.toByteArray();
                java.io.File dir = new java.io.File(getFilesDir(), "img"); dir.mkdirs();
                java.io.File thumb = new java.io.File(dir, System.currentTimeMillis() + ".jpg");
                float st = Math.min(1f, 480f / Math.max(s1.getWidth(), s1.getHeight()));
                android.graphics.Bitmap s2 = android.graphics.Bitmap.createScaledBitmap(s1, Math.max(1, (int) (s1.getWidth() * st)), Math.max(1, (int) (s1.getHeight() * st)), true);
                try (java.io.FileOutputStream fo = new java.io.FileOutputStream(thumb)) { s2.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, fo); }
                pendingThumb = "file://" + thumb.getAbsolutePath();
                emit("attached", App.obj("thumb", pendingThumb));
            } catch (Exception e) { emit("toastMsg", App.obj("text", "Couldn't open that picture")); }
        }).start();
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        emit("perms", permState());
        if (code == 7 && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) Power.set(this, true);
    }

    private JSONObject permState() {
        return App.obj("mic", has(android.Manifest.permission.RECORD_AUDIO),
                "notify", has("android.permission.POST_NOTIFICATIONS"),
                "contacts", has(android.Manifest.permission.READ_CONTACTS),
                "phone", has(android.Manifest.permission.CALL_PHONE),
                "music", has("android.permission.READ_MEDIA_AUDIO"),
                "bt", android.os.Build.VERSION.SDK_INT < 31 || has("android.permission.BLUETOOTH_CONNECT"),
                "overlay", Settings.canDrawOverlays(this),
                "battery", getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()));
    }
    boolean isDark() {
        String t = App.str("theme", "system");
        if (t.equals("dark")) return true;
        if (t.equals("light")) return false;
        return (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    /** RECORD_AUDIO, plus BLUETOOTH_CONNECT on Android 12+ so a paired headset's mic can be used. */
    private String[] micPerms(boolean notify) {
        boolean bt = android.os.Build.VERSION.SDK_INT >= 31;
        String[] p = new String[1 + (bt ? 1 : 0) + (notify ? 1 : 0)];
        int i = 0;
        p[i++] = android.Manifest.permission.RECORD_AUDIO;
        if (bt) p[i++] = "android.permission.BLUETOOTH_CONNECT";
        if (notify) p[i] = "android.permission.POST_NOTIFICATIONS";
        return p;
    }

    /** Methods the page can call as PA.xxx(). */
    class Bridge {
        @JavascriptInterface public String state() {
            JSONObject o = App.obj("on", Power.isOn(), "model", Llama.FAST.id, "big", Llama.BIG.id, "loading", Llama.loading(), "busy", Llama.busy(),
                    "profile", Profile.status(), "dark", isDark(),
                    "listening", Voice.isListening(), "voiceReady", Models.voiceReady(App.str("voiceModel", "en-in")),
                    "wakeOk", Voice.knowsWord(Voice.wakeWord()), "wake", Voice.wakeWord(), "pending", Assistant.hasPending(),
                    "whisper", Models.voiceReady("whisper-base") || Models.voiceReady("whisper-small"), "spk", Models.voiceReady("spk"), "enrolled", Voice.enrolled() || Voice.wakeTrained(), "wakeTrained", Voice.wakeTrained());
            try { o.put("settings", App.settings()); o.put("perms", permState()); } catch (Exception ignored) {}
            return o.toString();
        }
        @JavascriptInterface public void saveSettings(String json) {
            try {
                JSONObject j = new JSONObject(json);
                boolean reload = (j.has("ctx") && j.optInt("ctx") != App.num("ctx", 2048)) || (j.has("threads") && j.optInt("threads") != App.num("threads", 4));
                boolean rewake = j.has("name") && !j.optString("name").equals(App.name()) || j.has("voiceModel") || j.has("strictWake");
                App.saveSettings(j);
                if (reload && Llama.isLoaded()) { Llama.unload(); Llama.ensureLoaded(null); }
                if (rewake && Power.isOn()) runOnUiThread(() -> { Power.set(MainActivity.this, false); Power.set(MainActivity.this, true); });
                Power.refreshTile(MainActivity.this);
            } catch (Exception ignored) {}
        }
        @JavascriptInterface public String power(boolean on) {
            if (on && !has(android.Manifest.permission.RECORD_AUDIO)) {
                runOnUiThread(() -> requestPermissions(micPerms(true), 7));
                return "asking";
            }
            // ask once for the headset permission (Android 12+); the phone mic keeps working without it
            if (on && android.os.Build.VERSION.SDK_INT >= 31 && !has("android.permission.BLUETOOTH_CONNECT")) {
                runOnUiThread(() -> requestPermissions(micPerms(false), 9));
            }
            final String[] err = {null};
            runOnUiThread(() -> err[0] = Power.set(MainActivity.this, on));
            return "ok";
        }

        // ----- models -----
        @JavascriptInterface public String models() { return Models.status().toString(); }
        @JavascriptInterface public void download(String id) { DownloadService.start(MainActivity.this, id); }
        @JavascriptInterface public void pause(String id) { Models.CANCEL.put(id, true); }
        @JavascriptInterface public void deleteModel(String id) { Models.delete(id); emit("dlDone", App.obj("id", id, "ok", false, "error", "")); }
        @JavascriptInterface public void useModel(String id) { Llama.load(id, null); }
        @JavascriptInterface public void unloadModel() { Llama.unload(); }
        @JavascriptInterface public void addModel(String url, String name) { Models.addCustom(url, name); }
        /** role: fast | smart | uncensored; id "" clears it. */
        @JavascriptInterface public void setRole(String role, String id) {
            App.prefs().edit().putString(role + "Model", id).apply();
            if (role.equals("fast") && Power.isOn() && !id.isEmpty()) Llama.load(Llama.FAST, id, null);
            if (!role.equals("fast") && id.equals(Llama.BIG.id) == false && !Llama.BIG.id.isEmpty()) Llama.unload(Llama.BIG);
        }

        // ----- about me -----
        @JavascriptInterface public String profile() {
            JSONObject o = Profile.status();
            try { o.put("data", Profile.get()); } catch (Exception ignored) {}
            return o.toString();
        }
        @JavascriptInterface public void saveProfile(String json) {
            try { Profile.save(new JSONObject(json)); } catch (Exception ignored) {}
        }

        // ----- voices -----
        @JavascriptInterface public String voices() {
            JSONObject o = new JSONObject();
            try { o.put("list", Speaker.voices()); o.put("current", App.str("voice", "")); o.put("kokoro", Kokoro.status()); } catch (Exception ignored) {}
            return o.toString();
        }
        /** Voice training: say the wake word 3 times. */
        @JavascriptInterface public String enroll() {
            if (!has(android.Manifest.permission.RECORD_AUDIO)) return "need-mic";
            String err = Voice.enroll((done, total, msg) -> emit("enroll", App.obj("done", done, "total", total, "msg", msg)));
            return err == null ? "ok" : err;
        }
        @JavascriptInterface public void forgetVoice() { Voice.forgetVoice(); }
        @JavascriptInterface public void setVoice(String id) { App.prefs().edit().putString("voice", id).apply(); }
        @JavascriptInterface public void previewVoice(String id, String text) { runOnUiThread(() -> Speaker.say(text, id, () -> emit("spoke", null))); }

        // ----- chat -----
        @JavascriptInterface public String chats() { return Chats.summaries().toString(); }
        @JavascriptInterface public String chat(String id) { JSONObject c = Chats.get(id, false); return c == null ? "{}" : c.toString(); }
        @JavascriptInterface public void deleteChat(String id) { Chats.delete(id); }
        @JavascriptInterface public void send(String chatId, String text) {
            runOnUiThread(() -> {
                Chats.add(chatId, "user", text, null);
                ReplyService.begin(MainActivity.this);
                Assistant.ask(chatId, text, false, reply(chatId, false, true));
            });
        }
        @JavascriptInterface public void confirm(String chatId, boolean yes) {
            runOnUiThread(() -> Assistant.confirm(yes, reply(chatId, false)));
        }
        @JavascriptInterface public void stop() { Llama.stop(); Speaker.stop(); Agent.stop(); }
        @JavascriptInterface public void pickImage() {
            runOnUiThread(() -> {
                Intent i = android.os.Build.VERSION.SDK_INT >= 33 ? new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
                        : new Intent(Intent.ACTION_GET_CONTENT).setType("image/*");
                try { startActivityForResult(i, 42); } catch (Exception e) { startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 42); }
            });
        }
        @JavascriptInterface public void clearImage() { pendingImage = null; pendingThumb = null; }
        @JavascriptInterface public void sendImage(String chatId, String text) {
            byte[] img = pendingImage; String th = pendingThumb;
            pendingImage = null; pendingThumb = null;
            runOnUiThread(() -> {
                JSONObject extra = App.obj("img", th);
                Chats.add(chatId, "user", text == null || text.isEmpty() ? "(photo)" : text, null, extra);
                ReplyService.begin(MainActivity.this);
                if (img == null) Assistant.ask(chatId, text, false, reply(chatId, false, true));
                else Assistant.askImage(chatId, text, img, reply(chatId, false, true));
            });
        }
        @JavascriptInterface public void agent(String chatId, String task) {
            runOnUiThread(() -> {
                Chats.add(chatId, "user", "🌐 " + task, null);
                ReplyService.begin(MainActivity.this);
                Agent.run(chatId, task, false, reply(chatId, false, true));
            });
        }
        @JavascriptInterface public void openBrowser() { runOnUiThread(() -> BrowserActivity.open(null)); }
        /** Half-screen view of the web agent's background browser (toggle). */
        @JavascriptInterface public void watchAgent(boolean on) { if (on) Web.watch(); else Web.hideWatch(); }
        @JavascriptInterface public boolean watchingAgent() { return Web.watching(); }
        @JavascriptInterface public void speak(String text) { runOnUiThread(() -> Speaker.say(text, () -> emit("spoke", null))); }
        @JavascriptInterface public void hush() { Speaker.stop(); }

        /** Mic button / assistant gesture: listen once, then send what was heard. */
        @JavascriptInterface public String listen(String chatId, boolean speakReply) {
            if (!has(android.Manifest.permission.RECORD_AUDIO)) {
                runOnUiThread(() -> requestPermissions(micPerms(false), 8));
                return "need-mic";
            }
            Speaker.stop();
            if (Llama.busy()) Llama.stop(); // talking over Nova stops the answer it is writing
            String err = Voice.listenOnce(new Voice.Listener() {
                @Override public void onWake() {}
                @Override public void onPartial(String t) { emit("heard", App.obj("text", t, "final", false)); }
                @Override public void onCommand(String t) {
                    emit("heard", App.obj("text", t, "final", true));
                    if (t.isEmpty()) return;
                    Chats.add(chatId, "user", t, null);
                    Assistant.ask(chatId, t, speakReply, reply(chatId, speakReply));
                }
            });
            return err == null ? "ok" : err;
        }
        @JavascriptInterface public void stopListening() { Voice.cancelCommand(); }

        // ----- notes -----
        @JavascriptInterface public String notes() {
            JSONObject o = new JSONObject();
            try { o.put("notes", Notes.list()); o.put("reminders", Notes.reminders()); } catch (Exception ignored) {}
            return o.toString();
        }
        @JavascriptInterface public void addNote(String t) { Notes.add(t); }
        @JavascriptInterface public void deleteNote(String id) { Notes.delete(Long.parseLong(id)); }
        @JavascriptInterface public void deleteReminder(String id) { Notes.deleteReminder(Long.parseLong(id)); }
        @JavascriptInterface public void addReminder(String text, String atMs) { Notes.addReminder(text, Long.parseLong(atMs)); }

        // ----- permissions and system screens -----
        @JavascriptInterface public void ask(String what) {
            runOnUiThread(() -> {
                try {
                    switch (what) {
                        case "mic": requestPermissions(micPerms(false), 1); break;
                        case "notify": requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2); break;
                        case "contacts": requestPermissions(new String[]{android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.CALL_PHONE}, 3); break;
                        case "music": requestPermissions(new String[]{"android.permission.READ_MEDIA_AUDIO"}, 4); break;
                        case "overlay": startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))); break;
                        case "battery": startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); break;
                        case "assistant":
                            try { startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)); }
                            catch (Exception e) { startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)); }
                            break;
                        case "appinfo": startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); break;
                        case "tts": startActivity(new Intent("com.android.settings.TTS_SETTINGS")); break;
                    }
                } catch (Exception e) {
                    try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) {}
                }
            });
        }
        @JavascriptInterface public String perms() { return permState().toString(); }
        @JavascriptInterface public void openUrl(String url) { runOnUiThread(() -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {} }); }
        @JavascriptInterface public void keepScreen(boolean on) {
            runOnUiThread(() -> { if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); });
        }
    }

    private Assistant.Reply reply(String chatId, boolean speakIt) { return reply(chatId, speakIt, false); }

    private Assistant.Reply reply(String chatId, boolean speakIt, boolean held) {
        return new Assistant.Reply() {
            boolean released;
            @Override public void model(String name, String role, boolean loading) { emit("who", App.obj("chat", chatId, "name", name, "role", role, "loading", loading)); }
            @Override public void restart() { emit("restart", App.obj("chat", chatId)); }
            @Override public void text(String d) { emit("tok", App.obj("chat", chatId, "t", d)); }
            @Override public void done(String full, JSONObject action) {
                if (!full.isEmpty()) Chats.add(chatId, "assistant", full, action);
                emit("done", App.obj("chat", chatId, "text", full, "act", action == null ? JSONObject.NULL : action));
                if (held && !released) { released = true; ReplyService.end(MainActivity.this); }
                if (speakIt && !full.isEmpty()) Speaker.say(full, null);
            }
        };
    }
}
