package com.pocketai.assistant;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.provider.AlarmClock;
import android.provider.ContactsContract;
import android.provider.MediaStore;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Phone actions: rule-based command parser + the code that carries them out. */
public class Actions {

    public static class Action {
        public String type, query = "", app = "", text = "";
        public int hour = -1, minute = 0, seconds = 0;
        public long at = 0;
        // filled when confirming a call/message
        public String number = "", contact = "";
        Action(String t) { type = t; }
        public boolean needsConfirm() { return type.equals("call") || type.equals("message") || type.equals("whatsapp"); }
        public JSONObject json() { return App.obj("type", type, "query", query, "app", app, "text", text, "contact", contact, "number", number); }
    }

    static String TEST_NAME = null; // used by desktop tests only

    // ---------------- parsing ----------------

    /** Rule-based parser. Returns null when the text is not a clear phone command. */
    public static Action parse(String raw) {
        if (raw == null) return null;
        String t = raw.toLowerCase(Locale.ROOT).trim();
        String name = TEST_NAME != null ? TEST_NAME : Voice.wakeWord();
        t = t.replaceAll("^(hey|ok|okay)\\s+" + Pattern.quote(name) + "[,.!\\s]*", "")
             .replaceAll("^" + Pattern.quote(name) + "[,!\\s]+", "")
             .replaceAll("^(please|can you|could you|will you)\\s+", "")
             .replaceAll("[?.!]+$", "").trim();
        // speech recognisers add commas ("play, kesariya") and mishear the music app's name
        t = t.replaceAll("^(play|bajao|chalao|put on)\\s*[,.:;!-]+\\s*", "$1 ")
             .replaceAll("\\s+(and|on|in|at|with|from)\\s+(the\\s+)?(metrolist|metro\\s?lists?|metrologist|metrologists|metro\\s?logist|matrolist|metrolis|metro-list|metro list app)$", " on metrolist");
        if (t.isEmpty()) return null;
        final String n = Num.normalize(t);
        Matcher m;

        // stop / media keys / sleep
        if (t.matches("(stop|shut up|be quiet|cancel|chup|bas)")) return new Action("hush");
        if (t.matches("(go to sleep|turn (yourself )?off|switch off|sleep|so jao)")) return new Action("off");
        if (t.matches("(pause|stop)( the)? (music|song|video)|pause")) return new Action("pause");
        if (t.matches("(resume|continue)( the)? (music|song)?|resume")) return new Action("resume");
        if (t.matches("(next|skip)( song| track)?")) return new Action("next");
        if (t.matches("(previous|last)( song| track)")) return new Action("prev");
        if (t.matches("(volume up|louder|increase( the)? volume|turn (it|the volume) up)")) return new Action("volup");
        if (t.matches("(volume down|quieter|decrease( the)? volume|turn (it|the volume) down)")) return new Action("voldown");
        if ((m = Pattern.compile("^(turn|switch) (on|off) (the )?(torch|flashlight|flash ?light|light)$").matcher(t)).find()) {
            Action a = new Action("torch"); a.text = m.group(2); return a;
        }
        if (t.matches("(torch|flashlight) (on|off)")) { Action a = new Action("torch"); a.text = t.endsWith("on") ? "on" : "off"; return a; }

        // time / date / battery
        if (t.matches(".*\\b(what('s| is) the time|what time is it|time kya hai|current time|time (is it |right now |now )?in)\\b.*")
                || t.matches("\\W*(what('s| is)? ?(the )?time( now| please)?|(tell me )?the time( please)?|time( please| now)?)\\W*")) {
            Action a = new Action("time"); a.text = String.join(",", places(t)); return a;
        }
        if (t.matches(".*\\b(what('s| is) (the )?(date|day)( today)?|today's date|aaj kya date)\\b.*")) return new Action("date");
        if (t.matches(".*\\bbattery( level| percentage)?\\b.*") && t.length() < 40) return new Action("battery");

        // play music
        if ((m = Pattern.compile("^(play|bajao|chalao|put on)\\s+(.+)$").matcher(t)).find() ||
            (m = Pattern.compile("^()(.+?)\\s+(gaana |song )?(bajao|chalao|play karo|laga do|lagao)$").matcher(t)).find()) {
            String q = m.group(2).trim();
            Action a = new Action("play");
            Matcher on = Pattern.compile("\\s+(on|in|from)\\s+(metrolist|metro list|youtube music|yt music|youtube|spotify|my phone|phone|local)$").matcher(q);
            if (on.find()) { a.app = on.group(2); q = q.substring(0, on.start()).trim(); }
            q = q.replaceAll("^(the )?(song|music|gaana)\\s+", "").replaceAll("\\s+((ke|ka|ki|wala|vala) )?(songs?|gaana|gaane|gana|gane)$", "");
            if (q.isEmpty() || q.equals("music") || q.equals("some music")) q = "";
            a.query = q; return a;
        }

        // alarm
        if (n.matches(".*\\b(alarm|wake me( up)?|uthana|utha dena)\\b.*")) {
            int[] hm = Num.time(n);
            if (hm != null) { Action a = new Action("alarm"); a.hour = hm[0]; a.minute = hm[1]; return a; }
            int sec = Num.duration(n);
            if (sec > 0) { Action a = new Action("alarm"); Calendar c = Calendar.getInstance(); c.add(Calendar.SECOND, sec); a.hour = c.get(Calendar.HOUR_OF_DAY); a.minute = c.get(Calendar.MINUTE); return a; }
            if (n.matches("(show|open)( my)? alarms?")) return new Action("alarms");
        }

        // timer
        if (n.matches(".*\\b(timer|countdown)\\b.*")) {
            int sec = Num.duration(n);
            if (sec > 0) { Action a = new Action("timer"); a.seconds = sec; return a; }
        }

        // reminders
        if ((m = Pattern.compile("^remind me (to |about |that )?(.+)$").matcher(n)).find()) {
            String rest = m.group(2);
            Action a = new Action("remind");
            int sec = Num.duration(rest);
            Matcher in = Pattern.compile("\\s*\\b(in|after) (\\d+.*?)(minutes?|mins?|hours?|hrs?|seconds?|secs?)\\b").matcher(rest);
            int[] hm = Num.time(rest);
            if (in.find() && sec > 0) {
                a.at = System.currentTimeMillis() + sec * 1000L;
                a.text = (rest.substring(0, in.start()) + " " + rest.substring(in.end())).trim();
            } else if (hm != null) {
                Calendar c = Calendar.getInstance();
                c.set(Calendar.HOUR_OF_DAY, hm[0]); c.set(Calendar.MINUTE, hm[1]); c.set(Calendar.SECOND, 0);
                if (rest.contains("tomorrow")) c.add(Calendar.DATE, 1);
                else if (c.getTimeInMillis() < System.currentTimeMillis()) c.add(Calendar.DATE, 1);
                a.at = c.getTimeInMillis();
                a.text = rest.replaceAll("\\b(at|by|tomorrow|today)\\b", " ").replaceAll("\\d{1,2}([: ]\\d{2})?\\s*(am|pm|a m|p m|o'clock|baje)?", " ").replaceAll("\\s+", " ").trim();
            } else return null;
            a.text = a.text.replaceAll("^(to|about|that)\\s+", "").trim();
            if (a.text.isEmpty()) a.text = "Reminder";
            return a;
        }

        // notes
        if ((m = Pattern.compile("^(take a note|make a note|note down|note that|write down|add (a )?note|save (a )?note|note)\\s*(that|:)?\\s*(.+)$").matcher(t)).find()) {
            Action a = new Action("note"); a.text = m.group(5).trim(); return a;
        }
        if (t.matches("(show|read|open)( me)?( my)? notes")) return new Action("notes");

        // calls and messages
        if ((m = Pattern.compile("^(call|phone|dial|ring)\\s+(.+?)(\\s+(on|using) (mobile|phone))?$").matcher(t)).find() ||
            (m = Pattern.compile("^()(.+?)\\s+ko (call|phone) (karo|lagao|kar do)$").matcher(t)).find()) {
            Action a = new Action("call"); a.contact = m.group(2).trim(); return a;
        }
        if ((m = Pattern.compile("^(send )?(a )?(whatsapp|whats app)( message)? (to )?(\\w+(?: \\w+)?)\\s+(saying|that|say)\\s+(.+)$").matcher(t)).find()) {
            Action a = new Action("whatsapp"); a.contact = m.group(6); a.text = m.group(8); return a;
        }
        if ((m = Pattern.compile("^(send )?(a )?(message|text|sms|msg)( to)?\\s+(\\w+(?: \\w+)?)\\s+(saying|that|say)\\s+(.+)$").matcher(t)).find() ||
            (m = Pattern.compile("^(text|message)()()()\\s*(\\w+)\\s+()(.+)$").matcher(t)).find()) {
            Action a = new Action("message"); a.contact = m.group(5); a.text = m.group(7); return a;
        }

        // web search
        if ((m = Pattern.compile("^(search( the web| google| online)?( for)?|google|look up|search karo)\\s+(.+)$").matcher(t)).find()) {
            Action a = new Action("search"); a.query = m.group(4); return a;
        }

        // open apps (last, it is the most general)
        if ((m = Pattern.compile("^(open|launch|start|kholo)\\s+(the )?(.+?)( app)?$").matcher(t)).find() ||
            (m = Pattern.compile("^()()(.+?)( app)? (kholo|open karo|chalu karo)$").matcher(t)).find()) {
            Action a = new Action("open"); a.app = m.group(3).trim(); return a;
        }
        return null;
    }

    /** Reads the LLM's JSON tool call, e.g. {"tool":"play","query":"..."}. */
    public static Action fromJson(String reply) {
        if (reply == null) return null;
        String s = reply.replaceAll("(?s)<think>.*?</think>", "").trim();
        s = s.replaceAll("^```(json)?", "").replaceAll("```$", "").trim();
        int a = s.indexOf('{'), b = s.lastIndexOf('}');
        if (a < 0 || b <= a || a > 3) return null;
        try {
            JSONObject j = new JSONObject(s.substring(a, b + 1));
            String tool = j.optString("tool", j.optString("action", "")).toLowerCase(Locale.ROOT);
            Action x;
            switch (tool) {
                case "play": x = new Action("play"); x.query = j.optString("query"); x.app = j.optString("app"); return x;
                case "open": x = new Action("open"); x.app = j.optString("app", j.optString("name")); return x.app.isEmpty() ? null : x;
                case "alarm": {
                    int[] hm = Num.time(Num.normalize(j.optString("time").toLowerCase(Locale.ROOT)));
                    if (hm == null) return null;
                    x = new Action("alarm"); x.hour = hm[0]; x.minute = hm[1]; return x;
                }
                case "timer": x = new Action("timer"); x.seconds = (int) Math.round(j.optDouble("minutes", 0) * 60 + j.optDouble("seconds", 0)); return x.seconds > 0 ? x : null;
                case "call": x = new Action("call"); x.contact = j.optString("name"); return x.contact.isEmpty() ? null : x;
                case "message": x = new Action("message"); x.contact = j.optString("name"); x.text = j.optString("text"); return x.contact.isEmpty() ? null : x;
                case "search": x = new Action("search"); x.query = j.optString("query"); return x;
                case "note": x = new Action("note"); x.text = j.optString("text"); return x.text.isEmpty() ? null : x;
                case "remind": {
                    x = new Action("remind"); x.text = j.optString("text", "Reminder");
                    double min = j.optDouble("minutes", 0);
                    if (min > 0) x.at = System.currentTimeMillis() + (long) (min * 60000);
                    else {
                        int[] hm = Num.time(Num.normalize(j.optString("time").toLowerCase(Locale.ROOT)));
                        if (hm == null) return null;
                        Calendar c = Calendar.getInstance();
                        c.set(Calendar.HOUR_OF_DAY, hm[0]); c.set(Calendar.MINUTE, hm[1]); c.set(Calendar.SECOND, 0);
                        if (c.getTimeInMillis() < System.currentTimeMillis()) c.add(Calendar.DATE, 1);
                        x.at = c.getTimeInMillis();
                    }
                    return x;
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    // ---------------- world time ----------------
    static final String[][] ZONES = {
            {"usa|us|u s|america|united states|new york|washington|east coast", "America/New_York", "New York"},
            {"california|los angeles|san francisco|seattle|west coast|pacific", "America/Los_Angeles", "Los Angeles"},
            {"chicago|texas|dallas|houston", "America/Chicago", "Chicago"},
            {"india|indian|delhi|mumbai|rajkot|gujarat|bangalore|kolkata|chennai", "Asia/Kolkata", "India"},
            {"uk|u k|england|london|britain", "Europe/London", "London"},
            {"dubai|uae|abu dhabi", "Asia/Dubai", "Dubai"},
            {"pakistan|karachi|lahore|islamabad", "Asia/Karachi", "Pakistan"},
            {"canada|toronto", "America/Toronto", "Toronto"},
            {"australia|sydney|melbourne", "Australia/Sydney", "Sydney"},
            {"japan|tokyo", "Asia/Tokyo", "Tokyo"},
            {"china|beijing|shanghai", "Asia/Shanghai", "China"},
            {"germany|berlin|france|paris|europe", "Europe/Berlin", "Central Europe"},
            {"saudi|riyadh|mecca|makkah", "Asia/Riyadh", "Saudi Arabia"},
            {"singapore", "Asia/Singapore", "Singapore"},
            {"nepal|kathmandu", "Asia/Kathmandu", "Nepal"},
            {"bangladesh|dhaka", "Asia/Dhaka", "Bangladesh"},
            {"russia|moscow", "Europe/Moscow", "Moscow"}};

    /** Place names mentioned in the text (as indexes into ZONES). */
    public static List<String> places(String t) {
        List<String> out = new java.util.ArrayList<>();
        for (int i = 0; i < ZONES.length; i++)
            if (Pattern.compile("\\b(" + ZONES[i][0] + ")\\b").matcher(t.toLowerCase(Locale.ROOT)).find()) out.add(String.valueOf(i));
        return out;
    }

    static String timeIn(String places) {
        SimpleDateFormat f = new SimpleDateFormat("h:mm a", Locale.ENGLISH);
        if (places == null || places.isEmpty()) return "It's " + f.format(new java.util.Date()) + ".";
        StringBuilder b = new StringBuilder();
        for (String p : places.split(",")) {
            int i = Integer.parseInt(p);
            f.setTimeZone(java.util.TimeZone.getTimeZone(ZONES[i][1]));
            if (b.length() > 0) b.append(", ");
            b.append(ZONES[i][2]).append(": ").append(f.format(new java.util.Date()));
            if (i == 0) { // the USA has several time zones
                f.setTimeZone(java.util.TimeZone.getTimeZone("America/Los_Angeles"));
                b.append(" (Los Angeles: ").append(f.format(new java.util.Date())).append(")");
            }
        }
        return b.append(".").toString();
    }

    /** Only let the AI do an action the user actually asked for (stops surprise alarms or calls). */
    public static boolean allowed(Action a, String userText) {
        String t = userText.toLowerCase(Locale.ROOT);
        switch (a.type) {
            case "alarm": case "alarms": return t.matches("(?s).*\\b(alarm|wake|uthana|utha)\\w*.*");
            case "timer": return t.matches("(?s).*\\b(timer|countdown|minutes? from now)\\b.*");
            case "call": return t.matches("(?s).*\\b(call|phone|dial|ring)\\b.*");
            case "message": case "whatsapp": return t.matches("(?s).*\\b(message|text|sms|whatsapp|msg|send|tell)\\b.*");
            case "remind": return t.matches("(?s).*\\b(remind|reminder|don'?t let me forget|yaad)\\w*.*");
            case "note": return t.matches("(?s).*\\b(note|write|save|remember|jot)\\w*.*");
            case "open": return t.matches("(?s).*\\b(open|launch|start|kholo|go to)\\b.*");
            case "play": return t.matches("(?s).*\\b(play|song|songs|music|listen|hear|gaana|gaane|bajao|chalao|put on|track|album)\\w*.*");
            case "search": return t.matches("(?s).*\\b(search|google|look up|find|browse)\\b.*");
            case "off": return t.matches("(?s).*\\b(sleep|turn off|switch off)\\b.*");
            default: return true;
        }
    }

    // ---------------- doing ----------------

    /** Looks up the contact for call/message. Returns an error message or null. */
    public static String prepare(Action a) {
        if (!a.needsConfirm()) return null;
        String[] c = findContact(a.contact);
        if (c == null) return "I couldn't find " + a.contact + " in your contacts.";
        a.contact = c[0]; a.number = c[1];
        return null;
    }

    public static String confirmText(Action a) {
        if (a.type.equals("call")) return "Call " + a.contact + "?";
        return "Send to " + a.contact + ": \"" + a.text + "\"?";
    }

    /** Runs the action. Returns a short sentence to show and say. */
    public static String run(Action a) {
        String r = run0(a);
        android.util.Log.i("PocketAI", "action " + a.type + " -> " + r);
        return r;
    }

    private static String run0(Action a) {
        Context c = App.I;
        try {
            switch (a.type) {
                case "hush": Speaker.stop(); return "";
                case "off": App.MAIN.postDelayed(() -> Power.set(c, false), 1500); return "Going to sleep. Bye!";
                case "pause": media(KeyEvent.KEYCODE_MEDIA_PAUSE); return "Paused.";
                case "resume": media(KeyEvent.KEYCODE_MEDIA_PLAY); return "Playing.";
                case "next": media(KeyEvent.KEYCODE_MEDIA_NEXT); return "Next song.";
                case "prev": media(KeyEvent.KEYCODE_MEDIA_PREVIOUS); return "Previous song.";
                case "volup": c.getSystemService(AudioManager.class).adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI); return "Louder.";
                case "voldown": c.getSystemService(AudioManager.class).adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); return "Quieter.";
                case "torch": {
                    CameraManager cm = c.getSystemService(CameraManager.class);
                    for (String id : cm.getCameraIdList()) {
                        Boolean f = cm.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE);
                        if (Boolean.TRUE.equals(f)) { cm.setTorchMode(id, a.text.equals("on")); break; }
                    }
                    return a.text.equals("on") ? "Torch on." : "Torch off.";
                }
                case "time": return timeIn(a.text);
                case "date": return "Today is " + new SimpleDateFormat("EEEE, d MMMM", Locale.ENGLISH).format(new java.util.Date()) + ".";
                case "battery": {
                    BatteryManager bm = c.getSystemService(BatteryManager.class);
                    return "Battery is at " + bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + " percent.";
                }
                case "play": return play(a);
                case "open": return openApp(a.app);
                case "alarm": {
                    Intent i = new Intent(AlarmClock.ACTION_SET_ALARM)
                            .putExtra(AlarmClock.EXTRA_HOUR, a.hour).putExtra(AlarmClock.EXTRA_MINUTES, a.minute)
                            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, App.name());
                    start(i);
                    return "Alarm set for " + fmt(a.hour, a.minute) + ".";
                }
                case "alarms": start(new Intent(AlarmClock.ACTION_SHOW_ALARMS)); return "Here are your alarms.";
                case "timer": {
                    Intent i = new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, a.seconds)
                            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, App.name());
                    start(i);
                    return "Timer set for " + Num.say(a.seconds) + ".";
                }
                case "remind": {
                    Notes.addReminder(a.text, a.at);
                    return "OK, I'll remind you " + whenText(a.at) + ": " + a.text + ".";
                }
                case "note": Notes.add(a.text); return "Saved a note: " + a.text;
                case "notes": {
                    JSONArray n = Notes.list();
                    if (n.length() == 0) return "You have no notes yet.";
                    StringBuilder sb = new StringBuilder("Your notes: ");
                    for (int i = 0; i < Math.min(5, n.length()); i++) sb.append(i + 1).append(". ").append(n.optJSONObject(i).optString("text")).append(" ");
                    return sb.toString().trim();
                }
                case "call": {
                    Intent i = new Intent(has("android.permission.CALL_PHONE") ? Intent.ACTION_CALL : Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(a.number)));
                    start(i);
                    return "Calling " + a.contact + ".";
                }
                case "message": {
                    Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(a.number))).putExtra("sms_body", a.text);
                    start(i);
                    return "Message ready for " + a.contact + ". Tap send.";
                }
                case "whatsapp": {
                    String num = a.number.replaceAll("[^0-9+]", "");
                    if (!num.startsWith("+")) num = num.length() == 10 ? "91" + num : num.replaceFirst("^0", "91");
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + num.replace("+", "") + "?text=" + Uri.encode(a.text)));
                    if (installed("com.whatsapp")) i.setPackage("com.whatsapp");
                    start(i);
                    return "WhatsApp ready for " + a.contact + ". Tap send.";
                }
                case "search": {
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(a.query)));
                    start(i);
                    return "Searching for " + a.query + ".";
                }
            }
        } catch (SecurityException e) {
            android.util.Log.w("PocketAI", "action failed", e);
            return "I need a permission for that. Open Pocket AI and allow it.";
        } catch (Exception e) {
            android.util.Log.w("PocketAI", "action failed", e);
            return "Sorry, that didn't work on this phone.";
        }
        return "Sorry, I can't do that yet.";
    }

    private static String play(Action a) {
        String q = a.query;
        String pref = a.app.isEmpty() ? App.str("music", "auto") : a.app;
        if (pref.contains("phone") || pref.equals("local")) {
            String r = playLocal(q);
            if (r != null) return r;
        }
        boolean ytm = installed("com.google.android.apps.youtube.music"), sp = installed("com.spotify.music"), yt = installed("com.google.android.youtube");
        boolean metro = installed(METROLIST);
        if (pref.startsWith("metro")) pref = "metrolist";
        if (pref.equals("auto")) pref = metro ? "metrolist" : ytm ? "ytmusic" : yt ? "youtube" : sp ? "spotify" : "local";
        if (pref.contains("music") && !pref.equals("youtube")) pref = "ytmusic";
        if (q.isEmpty()) { media(KeyEvent.KEYCODE_MEDIA_PLAY); return "Playing music."; }
        switch (pref) {
            case "metrolist":
                if (metro) {
                    // exact song via its YouTube Music link; if that fails, Metrolist's own search
                    MediaPlay.openYouTube(q + " song", true, METROLIST, () -> safeStart(playFromSearch(q).setPackage(METROLIST)));
                    return "Playing " + q + " on Metrolist.";
                }
                break;
            case "ytmusic": case "yt music": case "youtube music":
                if (ytm) { MediaPlay.openYouTube(q, true, () -> safeStart(playFromSearch(q).setPackage("com.google.android.apps.youtube.music"))); return "Playing " + q + " on YouTube Music."; }
                break;
            case "spotify":
                if (sp) { MediaPlay.playFromSearch("com.spotify.music", q, () -> safeStart(playFromSearch(q).setPackage("com.spotify.music"))); return "Playing " + q + " on Spotify."; }
                break;
            case "local": { String r = playLocal(q); if (r != null) return r; break; }
        }
        if (yt) {
            MediaPlay.openYouTube(q, false, () -> safeStart(new Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra("query", q)));
            return "Playing " + q + " on YouTube.";
        }
        String r = playLocal(q);
        if (r != null) return r;
        start(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))));
        return "Searching YouTube for " + q + ".";
    }

    static final String METROLIST = "com.metrolist.music";

    private static Intent playFromSearch(String q) {
        return new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .putExtra(android.app.SearchManager.QUERY, q)
                .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*");
    }

    private static String playLocal(String q) {
        if (!has("android.permission.READ_MEDIA_AUDIO") && !has("android.permission.READ_EXTERNAL_STORAGE")) return null;
        String sel = MediaStore.Audio.Media.IS_MUSIC + "!=0" + (q.isEmpty() ? "" : " AND (" + MediaStore.Audio.Media.TITLE + " LIKE ? OR " + MediaStore.Audio.Media.ARTIST + " LIKE ?)");
        String[] args = q.isEmpty() ? null : new String[]{"%" + q + "%", "%" + q + "%"};
        try (Cursor cur = App.I.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE}, sel, args, null)) {
            if (cur != null && cur.moveToFirst()) {
                Uri u = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cur.getLong(0));
                start(new Intent(Intent.ACTION_VIEW).setDataAndType(u, "audio/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                return "Playing " + cur.getString(1) + ".";
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String openApp(String name) {
        PackageManager pm = App.I.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
        String want = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        ResolveInfo best = null; int bestScore = 0;
        for (ResolveInfo ri : apps) {
            String label = ri.loadLabel(pm).toString().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
            int s = label.equals(want) ? 100 : label.startsWith(want) ? 80 : label.contains(want) ? 60 : want.contains(label) && label.length() > 3 ? 40 : 0;
            if (s > bestScore) { bestScore = s; best = ri; }
        }
        if (best == null) return "I couldn't find an app called " + name + ".";
        Intent i = pm.getLaunchIntentForPackage(best.activityInfo.packageName);
        if (i == null) return "I couldn't open " + name + ".";
        start(i);
        return "Opening " + best.loadLabel(pm) + ".";
    }

    /** Returns {name, number} for the best matching contact. */
    static String[] findContact(String name) {
        if (!has("android.permission.READ_CONTACTS") || name == null || name.isEmpty()) return null;
        String[] proj = {ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER};
        String[] best = null; int bestScore = 0;
        String want = name.toLowerCase(Locale.ROOT).trim();
        try (Cursor c = App.I.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?", new String[]{"%" + want.split(" ")[0] + "%"}, null)) {
            while (c != null && c.moveToNext()) {
                String n = c.getString(0), low = n.toLowerCase(Locale.ROOT);
                int s = low.equals(want) ? 100 : low.startsWith(want) ? 80 : low.contains(want) ? 60 : 30;
                if (s > bestScore) { bestScore = s; best = new String[]{n, c.getString(1)}; }
            }
        } catch (Exception ignored) {}
        return best;
    }

    static void media(int key) {
        AudioManager am = App.I.getSystemService(AudioManager.class);
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
    }

    static void safeStart(Intent i) {
        try { start(i); } catch (Exception e) { android.util.Log.w("PocketAI", "start failed", e); }
    }

    static void start(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        App.I.startActivity(i);
    }

    static boolean installed(String pkg) {
        try { App.I.getPackageManager().getPackageInfo(pkg, 0); return true; } catch (Exception e) { return false; }
    }

    static boolean has(String perm) { return App.I.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED; }

    static String fmt(int h, int m) {
        return (h % 12 == 0 ? 12 : h % 12) + ":" + (m < 10 ? "0" : "") + m + (h < 12 ? " AM" : " PM");
    }

    static String whenText(long at) {
        long d = at - System.currentTimeMillis();
        if (d < 3600_000L) return "in " + Math.max(1, Math.round(d / 60000.0)) + " minutes";
        Calendar c = Calendar.getInstance(); c.setTimeInMillis(at);
        Calendar now = Calendar.getInstance();
        boolean tomorrow = c.get(Calendar.DAY_OF_YEAR) != now.get(Calendar.DAY_OF_YEAR);
        return (tomorrow ? "tomorrow at " : "at ") + fmt(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }
}
