package com.pocketai.assistant;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Log;

import org.json.JSONArray;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Spoken replies, streamed: sentences can be added while the AI is still writing, and they play
 * back-to-back through one audio stream (no gaps). Two engines:
 *  - natural voices (Kokoro, offline), kept ready while the assistant is On;
 *  - the phone's own voices (Google text-to-speech), rendered to audio and played by this app
 *    (Android mutes other apps' speech in the background).
 * "Expressive" mode changes speed and pitch to match the mood of each sentence.
 */
public class Speaker {
    private static final String TAG = "PocketAI";
    private static TextToSpeech tts;
    private static volatile boolean ready;
    private static final Map<String, CountDownLatch> SYNTH = new ConcurrentHashMap<>();

    /** One piece of work for the speech thread. text == null means "end of reply: call done". */
    private static class Item { final int gen; final String text, voice; final Runnable done; Item(int g, String t, String v, Runnable d) { gen = g; text = t; voice = v; done = d; } }
    private static final LinkedBlockingQueue<Item> QUEUE = new LinkedBlockingQueue<>();
    private static volatile int gen;
    private static Thread worker;
    private static AudioTrack track;
    private static int trackRate;
    private static long written;
    private static volatile boolean speaking;
    private static int seq;
    private static final StringBuilder pendingText = new StringBuilder(); // streamed text not yet a full sentence
    private static String streamVoice = "";

    // Gender of Google's offline voices (their names don't say it).
    private static final Map<String, String> GENDER = new HashMap<>();
    static {
        String[] f = {"en-in-x-ahp", "en-in-x-cxx", "en-in-x-ena", "en-us-x-iob", "en-us-x-iog", "en-us-x-sfg", "en-us-x-tpc", "en-us-x-tpf",
                "en-gb-x-gba", "en-gb-x-gbc", "en-gb-x-gbg", "hi-in-x-hia", "hi-in-x-hic", "ur-pk-x-cfn", "en-au-x-afa", "en-au-x-afc"};
        String[] m = {"en-in-x-end", "en-us-x-iol", "en-us-x-iom", "en-us-x-tpd", "en-gb-x-gbb", "en-gb-x-gbd", "en-gb-x-rjs",
                "hi-in-x-hid", "hi-in-x-hie", "ur-pk-x-urm", "en-au-x-aub", "en-au-x-aud"};
        for (String s : f) GENDER.put(s, "f");
        for (String s : m) GENDER.put(s, "m");
    }

    public static synchronized void init() {
        if (tts == null) {
            tts = new TextToSpeech(App.I, status -> {
                ready = status == TextToSpeech.SUCCESS;
                Log.i(TAG, "tts ready=" + ready);
                if (ready) tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) {}
                    @Override public void onDone(String id) { CountDownLatch l = SYNTH.remove(id); if (l != null) l.countDown(); }
                    @Override public void onError(String id) { CountDownLatch l = SYNTH.remove(id); if (l != null) l.countDown(); }
                });
            });
        }
        if (worker == null || !worker.isAlive()) {
            worker = new Thread(Speaker::loop, "speech");
            worker.setPriority(Thread.MAX_PRIORITY - 1);
            worker.start();
        }
        if (player == null || !player.isAlive()) {
            player = new Thread(Speaker::playLoop, "speech-out");
            player.setPriority(Thread.MAX_PRIORITY);
            player.start();
        }
    }

    private static void muted(boolean m) { com.pocketai.assistant.Voice.muted = m; }

    // ---------------- mood ----------------
    /** {rate, pitch, label} for the feeling of a sentence. */
    static Object[] mood(String t) {
        if (!App.flag("expressive", true)) return new Object[]{1f, 1f, "neutral"};
        String l = t.toLowerCase();
        int bangs = t.length() - t.replace("!", "").length();
        if (l.matches("(?s).*\\b(sorry|unfortunately|sad|loss|passed away|condolence|hurt|sick|ill|tough|difficult time)\\b.*"))
            return new Object[]{0.9f, 0.93f, "gentle"};
        if (l.matches("(?s).*\\b(warning|careful|danger|important|urgent|don'?t|never|emergency)\\b.*"))
            return new Object[]{0.95f, 0.97f, "serious"};
        if (bangs >= 2 || l.matches("(?s).*\\b(wow|amazing|awesome|congrat\\w*|yay|fantastic|incredible|hooray)\\b.*"))
            return new Object[]{1.1f, 1.15f, "excited"};
        if (bangs == 1 || l.matches("(?s).*\\b(great|glad|happy|nice|haha|fun|love|wonderful|sure|of course)\\b.*"))
            return new Object[]{1.05f, 1.08f, "cheerful"};
        if (t.trim().endsWith("?")) return new Object[]{1f, 1.05f, "curious"};
        return new Object[]{1f, 1f, "calm"};
    }

    // ---------------- voices list ----------------
    public static JSONArray voices() {
        init();
        JSONArray out = new JSONArray();
        JSONArray k = Kokoro.voices();
        for (int i = 0; i < k.length(); i++) out.put(k.optJSONObject(i));
        if (!ready) return out;
        try {
            List<Voice> list = new ArrayList<>(tts.getVoices());
            list.sort((a, b) -> a.getName().compareTo(b.getName()));
            Map<String, Integer> count = new HashMap<>();
            for (Voice v : list) {
                String lang = v.getLocale().getLanguage();
                if (!(lang.equals("en") || lang.equals("hi"))) continue;
                if (v.isNetworkConnectionRequired() || v.getFeatures().contains("notInstalled")) continue;
                String key = v.getName().replace("-local", "");
                String g = GENDER.getOrDefault(key, "");
                String accent = accentName(v.getLocale());
                int n = count.merge(accent, 1, Integer::sum);
                out.put(App.obj("id", "sys:" + v.getName(), "name", accent + " " + n, "gender", g, "accent", accent, "engine", "phone"));
            }
        } catch (Exception e) { Log.w(TAG, "voices", e); }
        return out;
    }

    static String accentName(Locale l) {
        switch (l.getCountry().toUpperCase()) {
            case "IN": return l.getLanguage().equals("hi") ? "Hindi" : "Indian";
            case "US": return "American";
            case "GB": return "British";
            case "AU": return "Australian";
            default: return l.getDisplayName(Locale.ENGLISH);
        }
    }

    // ---------------- public speaking API ----------------
    public static void say(String text, Runnable after) { say(text, App.str("voice", ""), after); }

    /** Speak a whole text (stops anything being said). */
    public static void say(String text, String voice, Runnable after) {
        begin(voice);
        add(text);
        end(after);
    }

    /** Start a new spoken reply (stops the old one). Then add() sentences, then end(). */
    public static synchronized void begin(String voice) {
        init();
        stop();
        streamVoice = voice == null ? "" : voice;
        pendingText.setLength(0);
    }
    public static void begin() { begin(App.str("voice", "")); }

    /** Adds streamed text; complete sentences start playing immediately. */
    public static synchronized void add(String text) {
        if (text == null || text.isEmpty()) return;
        pendingText.append(text);
        String p = pendingText.toString();
        // speak up to the last sentence end; the first piece is cut early (at a comma) so speech starts sooner
        int cut = -1;
        for (int i = 0; i < p.length() - 1; i++) {
            char c = p.charAt(i);
            boolean end = (c == '.' || c == '!' || c == '?' || c == ';' || c == ':' || c == '\n' || c == '।') && Character.isWhitespace(p.charAt(i + 1));
            boolean comma = c == ',' && Character.isWhitespace(p.charAt(i + 1)) && i > 25 && !speaking && QUEUE.isEmpty();
            if (end || comma) cut = i + 1;
            if (comma && cut > 0) break;
        }
        if (cut > 0) {
            String sentence = p.substring(0, cut);
            pendingText.delete(0, cut);
            enqueue(sentence);
        }
    }

    /** No more text is coming: speak what's left, then call after. */
    public static synchronized void end(Runnable after) {
        String rest = pendingText.toString();
        pendingText.setLength(0);
        if (!clean(rest).isEmpty()) enqueue(rest);
        QUEUE.add(new Item(gen, null, streamVoice, after != null ? after : () -> {}));
    }

    private static void enqueue(String text) {
        String c = clean(text);
        if (c.isEmpty()) return;
        Log.i(TAG, "say: " + c);
        muted(true);
        QUEUE.add(new Item(gen, c, streamVoice, null));
    }

    /** Get the natural voice engine ready in the background (e.g. right after "Hey Nova"). */
    public static void warm() {
        init();
        String v = App.str("voice", "");
        new Thread(() -> {
            try {
                if (v.startsWith("kokoro:") && Kokoro.ready()) { if (!Llama.loading()) Kokoro.warm(Integer.parseInt(v.substring(7))); }
                else { // the phone voice is slow the first time: render a tiny word nobody hears
                    long t0 = System.currentTimeMillis();
                    render("Okay.", v, new int[1]);
                    Log.i(TAG, "phone voice warm in " + (System.currentTimeMillis() - t0) + " ms");
                }
            } catch (Throwable ignored) {}
        }, "voice-warm").start();
    }

    public static boolean isSpeaking() { return speaking || !QUEUE.isEmpty() || !PLAY.isEmpty(); }

    public static synchronized void stop() {
        gen++;
        QUEUE.clear();
        PLAY.clear();
        pendingText.setLength(0);
        if (tts != null) try { tts.stop(); } catch (Exception ignored) {}
        AudioTrack t = track;
        if (t != null) try { t.pause(); t.flush(); } catch (Exception ignored) {}
        speaking = false;
        muted(false);
    }

    public static void shutdown() {
        stop();
        Kokoro.release();
        if (tts != null) { tts.shutdown(); tts = null; ready = false; }
    }


    // ---------------- the speech thread ----------------
    /** Rendered audio waiting to be played. pcm == null means "end of reply". */
    private static class Clip { final int gen, rate; final short[] pcm; final Runnable done; Clip(int g, short[] p, int r, Runnable d) { gen = g; pcm = p; rate = r; done = d; } }
    private static final LinkedBlockingQueue<Clip> PLAY = new LinkedBlockingQueue<>();
    private static Thread player;

    /** Renders sentences to audio; runs ahead of the player, so the next sentence is ready when the current one ends. */
    private static void loop() {
        while (true) {
            Item it;
            try { it = QUEUE.take(); } catch (InterruptedException e) { return; }
            if (it.gen != gen) continue;
            try {
                if (it.text == null) { PLAY.add(new Clip(it.gen, null, 0, it.done)); continue; }
                speaking = true;
                muted(true);
                int[] rate = new int[1];
                short[] pcm = render(it.text, it.voice, rate);
                if (it.gen != gen || pcm == null || pcm.length == 0) continue;
                PLAY.add(new Clip(it.gen, pcm, rate[0], null));
            } catch (Throwable t) {
                Log.w(TAG, "speech failed", t);
            }
        }
    }

    private static void playLoop() {
        while (true) {
            Clip c;
            try { c = PLAY.take(); } catch (InterruptedException e) { return; }
            if (c.gen != gen) { if (c.pcm == null && c.done != null) App.MAIN.post(c.done); continue; }
            try {
                if (c.pcm == null) { // end of reply: wait for the audio to finish playing
                    waitPlayed(c.gen);
                    if (c.gen == gen && QUEUE.isEmpty() && PLAY.isEmpty()) { speaking = false; App.MAIN.postDelayed(() -> { if (!speaking && QUEUE.isEmpty()) muted(false); }, 250); }
                    App.MAIN.post(c.done);
                    continue;
                }
                play(c.pcm, c.rate, c.gen);
            } catch (Throwable t) {
                Log.w(TAG, "playback failed", t);
            }
        }
    }

    /** Text -> 16-bit PCM with the chosen engine. */
    private static short[] render(String text, String voice, int[] rateOut) throws Exception {
        Object[] md = mood(text);
        float userRate = App.num("speechRate", 100) / 100f, userPitch = App.num("speechPitch", 100) / 100f;
        float rate = (float) md[0] * userRate, pitch = (float) md[1] * userPitch;
        if (voice.startsWith("kokoro:") && Kokoro.ready()) {
            long t0 = System.currentTimeMillis();
            short[] pcm = Kokoro.speak(text, Integer.parseInt(voice.substring(7)), rate, rateOut);
            Log.i(TAG, "natural voice: " + text.length() + " chars in " + (System.currentTimeMillis() - t0) + " ms");
            return pcm;
        }
        // phone voice: render to a WAV file, then play it ourselves
        for (int i = 0; i < 30 && !ready; i++) Thread.sleep(100);
        if (!ready) return null;
        Voice chosen = null;
        if (voice.startsWith("sys:")) {
            try { for (Voice v : tts.getVoices()) if (v.getName().equals(voice.substring(4))) chosen = v; } catch (Exception ignored) {}
        }
        if (chosen != null) tts.setVoice(chosen);
        else {
            Locale loc = Locale.forLanguageTag(App.str("ttsLang", "en-IN"));
            if (tts.isLanguageAvailable(loc) >= TextToSpeech.LANG_AVAILABLE) tts.setLanguage(loc); else tts.setLanguage(Locale.ENGLISH);
        }
        tts.setSpeechRate(rate);
        tts.setPitch(pitch);
        String id = "s" + (++seq);
        File f = new File(App.I.getCacheDir(), id + ".wav");
        CountDownLatch l = new CountDownLatch(1);
        SYNTH.put(id, l);
        long t0 = System.currentTimeMillis();
        if (tts.synthesizeToFile(text, new Bundle(), f, id) != TextToSpeech.SUCCESS) { SYNTH.remove(id); return null; }
        l.await(15, TimeUnit.SECONDS);
        short[] pcm = readWav(f, rateOut);
        f.delete();
        Log.i(TAG, "phone voice: " + text.length() + " chars in " + (System.currentTimeMillis() - t0) + " ms");
        return pcm;
    }

    private static short[] readWav(File f, int[] rateOut) throws Exception {
        if (!f.exists() || f.length() < 44) return null;
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            byte[] all = new byte[(int) r.length()];
            r.readFully(all);
            int pos = 12, rate = 22050, dataStart = 44, dataLen = all.length - 44;
            while (pos + 8 <= all.length) {
                String id = new String(all, pos, 4, "US-ASCII");
                int len = (all[pos + 4] & 255) | (all[pos + 5] & 255) << 8 | (all[pos + 6] & 255) << 16 | (all[pos + 7] & 255) << 24;
                if (id.equals("fmt ")) rate = (all[pos + 12] & 255) | (all[pos + 13] & 255) << 8 | (all[pos + 14] & 255) << 16 | (all[pos + 15] & 255) << 24;
                if (id.equals("data")) { dataStart = pos + 8; dataLen = Math.min(len, all.length - dataStart); break; }
                pos += 8 + len;
            }
            rateOut[0] = rate;
            short[] pcm = new short[dataLen / 2];
            for (int i = 0; i < pcm.length; i++) pcm[i] = (short) ((all[dataStart + 2 * i] & 255) | (all[dataStart + 2 * i + 1] << 8));
            return pcm;
        }
    }

    /** Appends audio to the one output stream (re-created only when the sample rate changes). */
    private static void play(short[] pcm, int rate, int myGen) {
        if (track == null || trackRate != rate) {
            if (track != null) { waitPlayed(myGen); try { track.stop(); } catch (Exception ignored) {} track.release(); }
            int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(Math.max(min, rate)).setTransferMode(AudioTrack.MODE_STREAM).build();
            trackRate = rate;
            written = 0;
        }
        if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) { track.flush(); written = 0; track.play(); }
        int off = 0;
        while (off < pcm.length && myGen == gen) {
            int n = track.write(pcm, off, Math.min(4096, pcm.length - off));
            if (n <= 0) break;
            off += n;
            written += n;
        }
    }

    /** Waits until everything written so far has been heard. */
    private static void waitPlayed(int myGen) {
        AudioTrack t = track;
        if (t == null) return;
        try {
            long end = System.currentTimeMillis() + 60000;
            while (myGen == gen && t.getPlayState() == AudioTrack.PLAYSTATE_PLAYING
                    && (t.getPlaybackHeadPosition() & 0xffffffffL) < written && System.currentTimeMillis() < end) Thread.sleep(30);
            if (myGen == gen) { t.pause(); t.flush(); written = 0; }
        } catch (Exception ignored) {}
    }

    /** Removes thinking blocks, markdown and emoji so speech sounds natural. */
    static String clean(String s) {
        if (s == null) return "";
        s = s.replaceAll("(?s)<think>.*?(</think>|$)", "");
        s = s.replaceAll("```[\\s\\S]*?```", " ");
        s = s.replaceAll("[*_#`>|]", "");
        s = s.replaceAll("[\\x{1F000}-\\x{1FFFF}\\x{2600}-\\x{27BF}]", "");
        s = s.replaceAll("\\s+", " ").trim();
        if (s.length() > 600) s = s.substring(0, 600);
        return s;
    }
}
