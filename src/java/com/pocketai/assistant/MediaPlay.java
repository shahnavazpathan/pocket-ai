package com.pocketai.assistant;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.os.Bundle;
import android.util.Log;

import java.util.List;

/** Asks a music app to play a search directly (like a car stereo does). Falls back to opening its search screen. */
public class MediaPlay {
    private static MediaBrowser browser;

    public static void playFromSearch(String pkg, String query, Runnable fallback) {
        ComponentName svc = findService(pkg);
        if (svc == null) { fallback.run(); return; }
        if (browser != null) try { browser.disconnect(); } catch (Exception ignored) {}
        final boolean[] done = {false};
        Runnable fail = () -> { if (!done[0]) { done[0] = true; Log.i("PocketAI", "media browser failed for " + pkg + ", opening search"); fallback.run(); } };
        try {
            browser = new MediaBrowser(App.I, svc, new MediaBrowser.ConnectionCallback() {
                @Override public void onConnected() {
                    if (done[0]) return;
                    try {
                        MediaController mc = new MediaController(App.I, browser.getSessionToken());
                        mc.getTransportControls().playFromSearch(query, new Bundle());
                        done[0] = true;
                        Log.i("PocketAI", "playFromSearch sent to " + pkg);
                        // check it really started; otherwise open the search screen
                        App.MAIN.postDelayed(() -> {
                            android.media.session.PlaybackState st = mc.getPlaybackState();
                            int s = st == null ? 0 : st.getState();
                            Log.i("PocketAI", "playback state after search: " + s);
                            if (s != android.media.session.PlaybackState.STATE_PLAYING && s != android.media.session.PlaybackState.STATE_BUFFERING
                                    && s != android.media.session.PlaybackState.STATE_CONNECTING) fallback.run();
                        }, 5000);
                    } catch (Exception e) { fail.run(); }
                }
                @Override public void onConnectionFailed() { fail.run(); }
                @Override public void onConnectionSuspended() {}
            }, null);
            browser.connect();
            App.MAIN.postDelayed(fail, 4000);
        } catch (Exception e) { fail.run(); }
    }

    /** Finds the first YouTube video for a search (no API key needed). Runs off the main thread. */
    public static void openYouTube(String query, boolean music, Runnable fallback) {
        openYouTube(query, music, music ? "com.google.android.apps.youtube.music" : "com.google.android.youtube", fallback);
    }

    /** Same, but opens the song in a chosen app that understands YouTube Music links (e.g. Metrolist). */
    public static void openYouTube(String query, boolean music, String pkg, Runnable fallback) {
        new Thread(() -> {
            String id = music ? ytMusicSong(query) : null; // YouTube Music's own song search: the right (and newest) song
            if (id == null) try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(
                        "https://www.youtube.com/results?search_query=" + java.net.URLEncoder.encode(query, "UTF-8")).openConnection();
                c.setConnectTimeout(6000); c.setReadTimeout(8000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36");
                c.setRequestProperty("Accept-Language", "en-IN,en;q=0.9");
                String html = App.readAll(c.getInputStream());
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"videoId\":\"([\\w-]{11})\"").matcher(html);
                if (m.find()) id = m.group(1);
            } catch (Exception e) { Log.w("PocketAI", "youtube lookup failed", e); }
            String vid = id;
            Log.i("PocketAI", "youtube video for '" + query + "': " + vid);
            App.MAIN.post(() -> {
                if (vid == null) { fallback.run(); return; }
                String url = (music ? "https://music.youtube.com/watch?v=" : "https://www.youtube.com/watch?v=") + vid;
                Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
                i.setPackage(pkg);
                Actions.safeStart(i);
            });
        }, "yt-lookup").start();
    }

    /** First song (not video) for a search, from YouTube Music's song search. Null if it fails. */
    static String ytMusicSong(String query) {
        query = query.replaceAll("(?i)\\s+(song|songs|gaana)$", "");
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(
                    "https://music.youtube.com/youtubei/v1/search?prettyPrint=false").openConnection();
            c.setConnectTimeout(6000); c.setReadTimeout(8000);
            c.setRequestMethod("POST"); c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Origin", "https://music.youtube.com");
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36");
            org.json.JSONObject body = new org.json.JSONObject()
                    .put("context", new org.json.JSONObject().put("client", new org.json.JSONObject()
                            .put("clientName", "WEB_REMIX").put("clientVersion", "1.20241127.01.00").put("hl", "en").put("gl", "IN")))
                    .put("query", query)
                    .put("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA=="); // "Songs" filter
            c.getOutputStream().write(body.toString().getBytes("UTF-8"));
            String json = App.readAll(c.getInputStream());
            int at = json.indexOf("musicResponsiveListItemRenderer");
            if (at < 0) return null;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"videoId\":\"([\\w-]{11})\"").matcher(json);
            if (m.find(at)) { Log.i("PocketAI", "youtube music song for '" + query + "': " + m.group(1)); return m.group(1); }
        } catch (Exception e) { Log.w("PocketAI", "youtube music search failed: " + e); }
        return null;
    }

    private static ComponentName findService(String pkg) {
        Intent i = new Intent("android.media.browse.MediaBrowserService").setPackage(pkg);
        List<ResolveInfo> l = App.I.getPackageManager().queryIntentServices(i, 0);
        if (l == null || l.isEmpty()) return null;
        return new ComponentName(pkg, l.get(0).serviceInfo.name);
    }
}
