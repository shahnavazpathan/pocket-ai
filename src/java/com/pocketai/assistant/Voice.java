package com.pocketai.assistant;

import android.annotation.SuppressLint;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.SpeakerModel;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Offline microphone.
 *  - Wake word "hey <name>" with Vosk (grammar mode), accepted only with good confidence,
 *    and optionally only for the owner's voice (speaker check with Vosk's speaker model).
 *  - Commands: Vosk shows live words and finds the end of speech; the recorded audio is then
 *    transcribed by Whisper (English / Gujarati / Hindi) when that model is downloaded.
 */
public class Voice {
    public interface Listener {
        void onWake();
        void onPartial(String text);
        void onCommand(String text); // "" when nothing was heard
    }
    public interface EnrollListener { void onStep(int done, int total, String msg); }

    private static final String TAG = "PocketAI";
    private static final int RATE = 16000;
    private static Model model;
    private static SpeakerModel spkModel;
    private static String modelId = "";
    private static Thread thread;
    private static volatile boolean running;
    private static volatile boolean wakeEnabled;
    private static volatile boolean commandMode;
    private static volatile Listener wakeListener, cmdListener;
    private static volatile EnrollListener enrollListener;
    private static final List<float[]> enrollVecs = new ArrayList<>();
    public static volatile boolean muted; // true while we are speaking
    private static final short[] RING = new short[RATE * 30];
    private static int ringPos, loudFrames;

    // ---- microphone routing: a connected Bluetooth (TWS) headset mic, else the phone mic ----
    private static AudioDeviceCallback devCallback;
    private static volatile boolean reroute;   // a device was added/removed; pick the route again
    private static volatile int routeGen;      // bumped when the microphone actually changes
    private static int btMicId = -1;           // id of the input in use, -1 = phone mic
    private static boolean btRoute;            // the SCO/communication route is open
    private static boolean commMode;           // we put the audio manager in communication mode for SCO

    /** Saves the last 30 s the mic heard as a WAV file (for tuning the wake word to the owner's voice). */
    static void dumpMic(java.io.File out) {
        try {
            short[] s = new short[RING.length];
            int p = ringPos;
            for (int i = 0; i < s.length; i++) s[i] = RING[(p + i) % RING.length];
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            int dataLen = s.length * 2;
            b.write("RIFF".getBytes()); le(b, 36 + dataLen, 4); b.write("WAVEfmt ".getBytes()); le(b, 16, 4); le(b, 1, 2); le(b, 1, 2);
            le(b, RATE, 4); le(b, RATE * 2, 4); le(b, 2, 2); le(b, 16, 2); b.write("data".getBytes()); le(b, dataLen, 4);
            for (short v : s) le(b, v, 2);
            java.nio.file.Files.write(out.toPath(), b.toByteArray());
            Log.i(TAG, "saved last 30 s of mic audio to " + out.getName());
        } catch (Exception e) { Log.w(TAG, "dumpMic", e); }
    }
    private static void le(java.io.ByteArrayOutputStream b, int v, int n) { for (int i = 0; i < n; i++) b.write((v >> (8 * i)) & 255); }

    /** True when sound goes to earbuds/headphones (so Nova's own voice can't be heard by the mic). */
    static boolean headsetOut() {
        try {
            android.media.AudioManager am = App.I.getSystemService(android.media.AudioManager.class);
            for (android.media.AudioDeviceInfo d : am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)) {
                int t = d.getType();
                if (t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
                        || t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES || t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
                        || t == android.media.AudioDeviceInfo.TYPE_USB_HEADSET) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    // ---- Bluetooth microphone ----

    private static AudioManager am() { return App.I.getSystemService(AudioManager.class); }

    /** The connected Bluetooth headset's microphone, or null when there is none. */
    static AudioDeviceInfo btInput() {
        try {
            for (AudioDeviceInfo d : am().getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                int t = d.getType();
                if (t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || t == AudioDeviceInfo.TYPE_BLE_HEADSET) return d;
            }
        } catch (Throwable t) { Log.w(TAG, "mic devices", t); }
        return null;
    }

    /** The Bluetooth device to use as the communication route (SCO/BLE), or null. */
    private static AudioDeviceInfo btComm() {
        try {
            for (AudioDeviceInfo d : am().getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                int t = d.getType();
                if (t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || t == AudioDeviceInfo.TYPE_BLE_HEADSET) return d;
            }
        } catch (Throwable t) { Log.w(TAG, "mic route devices", t); }
        return null;
    }

    private static String rates(AudioDeviceInfo d) {
        StringBuilder b = new StringBuilder();
        for (int r : d.getSampleRates()) { if (b.length() > 0) b.append('/'); b.append(r); }
        return b.length() == 0 ? "unknown" : b.toString();
    }

    /**
     * Listens on the Bluetooth headset when one is connected, and on the phone mic when it is not.
     * Opening the communication route (SCO on older Android, setCommunicationDevice on 12+) is what
     * actually switches a TWS earbud microphone on; setPreferredDevice then binds the AudioRecord to it.
     */
    @SuppressLint("MissingPermission")
    private static void routeMic(AudioRecord rec) {
        // A headset mic is convenient, but Bluetooth call audio is often narrowband (8 kHz)
        // and heavily processed, which can make recognition worse than the phone mic.
        boolean allowBt = App.flag("useHeadsetMic", true);
        AudioDeviceInfo in = allowBt ? btInput() : null;
        AudioDeviceInfo out = allowBt ? btComm() : null;
        boolean want = in != null || out != null;
        int id = in != null ? in.getId() : -1;
        if (want != btRoute || id != btMicId) {
            btRoute = want; btMicId = id;
            try {
                AudioManager a = am();
                if (want) {
                    // open the route first: on many phones the headset mic is not listed until it is up
                    if (Build.VERSION.SDK_INT >= 31) a.setCommunicationDevice(out != null ? out : in);
                    else {
                        a.setMode(AudioManager.MODE_IN_COMMUNICATION);
                        a.startBluetoothSco();
                        a.setBluetoothScoOn(true);
                        commMode = true;
                    }
                    Log.i(TAG, "mic: Bluetooth headset connected, listening on its microphone");
                    if (in != null) {
                        Log.i(TAG, "mic: headset input " + in.getProductName() + ", sample rates " + rates(in));
                        boolean wide = false;
                        for (int r : in.getSampleRates()) if (r >= 16000) wide = true;
                        if (!wide) Log.w(TAG, "mic: headset mic is narrowband (8 kHz); turn off 'Use headset microphone' if words are wrong");
                    }
                } else {
                    if (Build.VERSION.SDK_INT >= 31) a.clearCommunicationDevice();
                    else if (commMode) {
                        a.stopBluetoothSco();
                        a.setBluetoothScoOn(false);
                        a.setMode(AudioManager.MODE_NORMAL);
                        commMode = false;
                    }
                    Log.i(TAG, "mic: no headset, using the phone microphone");
                }
            } catch (Throwable t) { Log.w(TAG, "mic route", t); }
            routeGen++;
        }
        if (rec != null) {
            try { rec.setPreferredDevice(in); } catch (Throwable t) { Log.w(TAG, "mic preferred device", t); }
        }
    }

    /** Give the SCO/communication route back when the microphone loop stops. */
    @SuppressLint("MissingPermission")
    private static void releaseRoute() {
        try {
            AudioManager a = am();
            if (Build.VERSION.SDK_INT >= 31) a.clearCommunicationDevice();
            else if (commMode) {
                a.stopBluetoothSco();
                a.setBluetoothScoOn(false);
                a.setMode(AudioManager.MODE_NORMAL);
            }
        } catch (Throwable ignored) {}
        commMode = false;
        btMicId = -1;
        btRoute = false;
    }

    // ---- wake word tuning: for a few minutes, save each short phrase heard (and whether it woke Nova) ----
    static volatile long collectUntil;
    private static final ShortBuffer clip = new ShortBuffer(RATE * 5);
    private static final ShortBuffer pre = new ShortBuffer(RATE / 2);
    private static int quietFrames, clipNo;
    private static boolean inClip, clipWoke;

    private static void collect(short[] b, int n, double lvl, boolean woke) {
        if (System.currentTimeMillis() > collectUntil) { inClip = false; return; }
        if (!inClip) {
            if (lvl > 700 || woke) { inClip = true; clipWoke = false; quietFrames = 0; clip.clear(); short[] p = pre.toArray(); clip.add(p, p.length); }
            else { pre.add(b, n); return; } // keeps only the last 0.5 s
        }
        clip.add(b, n);
        if (woke) clipWoke = true;
        quietFrames = lvl < 400 ? quietFrames + 1 : 0;
        if (woke || quietFrames >= 6 || clip.size() >= RATE * 5 - n) {
            inClip = false; pre.clear();
            short[] s = clip.toArray();
            if (s.length < RATE * 4 / 10) return;
            java.io.File dir = new java.io.File(App.I.getExternalFilesDir(null), "clips"); dir.mkdirs();
            java.io.File f = new java.io.File(dir, String.format("clip%02d_%s.wav", ++clipNo, clipWoke ? "woke" : "missed"));
            writeWav(s, f);
            Log.i(TAG, "tuning clip saved: " + f.getName() + " (" + s.length * 10 / RATE / 10.0 + " s)");
        }
    }

    static void writeWav(short[] s, java.io.File out) {
        try {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            int dataLen = s.length * 2;
            b.write("RIFF".getBytes()); le(b, 36 + dataLen, 4); b.write("WAVEfmt ".getBytes()); le(b, 16, 4); le(b, 1, 2); le(b, 1, 2);
            le(b, RATE, 4); le(b, RATE * 2, 4); le(b, 2, 2); le(b, 16, 2); b.write("data".getBytes()); le(b, dataLen, 4);
            for (short v : s) le(b, v, 2);
            java.nio.file.Files.write(out.toPath(), b.toByteArray());
        } catch (Exception e) { Log.w(TAG, "writeWav", e); }
    }

    // ---- training "Hey Nova" on the owner's voice: 3 recordings, cut out by loudness ----
    private static int enrollTaken, segLen, quietN;
    private static boolean inSeg;
    private static double noiseLvl = 300;
    private static final ShortBuffer seg = new ShortBuffer(RATE * 3);
    private static final ShortBuffer segPre = new ShortBuffer(RATE / 4);
    private static final List<short[]> takes = new ArrayList<>();

    private static void enrollCapture(short[] b, int n, double lvl) {
        EnrollListener l = enrollListener;
        if (l == null) return;
        if (!inSeg) {
            noiseLvl = noiseLvl * 0.95 + Math.min(lvl, 3000) * 0.05;
            if (lvl > Math.max(450, noiseLvl * 3)) {
                inSeg = true; quietN = 0; seg.clear();
                short[] p = segPre.toArray(); seg.add(p, p.length);
            } else { segPre.add(b, n); return; }
        }
        seg.add(b, n);
        quietN = lvl < Math.max(300, noiseLvl * 2) ? quietN + 1 : 0;
        if (quietN < 4 && seg.size() < RATE * 3 - n) return;
        inSeg = false; segPre.clear();
        short[] s = seg.toArray();
        double secs = s.length / (double) RATE;
        if (secs < 0.55) return; // a click or a cough
        if (secs > 2.8) { App.MAIN.post(() -> l.onStep(enrollTaken, 3, "Too long. Just say \"Hey " + App.name() + "\" (" + (enrollTaken + 1) + " of 3).")); return; }
        if (enrollTaken == 0) takes.clear();
        takes.add(s);
        enrollTaken++;
        Log.i(TAG, "training recording " + enrollTaken + ": " + String.format("%.2f", secs) + " s");
        // keep a copy for tuning (app's own folder)
        writeWav(s, new java.io.File(App.I.getExternalFilesDir(null), "train" + enrollTaken + ".wav"));
        if (enrollTaken < 3) { int d = enrollTaken; App.MAIN.post(() -> l.onStep(d, 3, "Good. Say it again (" + (d + 1) + " of 3).")); return; }
        for (int i = 0; i < 3; i++) PersonalWake.saveTemplate(i + 1, takes.get(i));
        enrollListener = null;
        if (!wakeEnabled && !commandMode) running = false;
        PersonalWake.reset();
        App.MAIN.post(() -> l.onStep(3, 3, "Done. " + App.name() + " now knows how you say \"Hey " + App.name() + "\"."));
    }

    private static volatile short[] injected;
    private static volatile int injectPos;

    /** Test: hear a 16 kHz mono WAV file as if it came from the mic (followed by 2 s of silence). */
    static void inject(java.io.File wav) {
        try {
            byte[] all = java.nio.file.Files.readAllBytes(wav.toPath());
            int pos = 12, start = 44, len = all.length - 44;
            while (pos + 8 <= all.length) {
                String id = new String(all, pos, 4, "US-ASCII");
                int l = (all[pos + 4] & 255) | (all[pos + 5] & 255) << 8 | (all[pos + 6] & 255) << 16 | (all[pos + 7] & 255) << 24;
                if (id.equals("data")) { start = pos + 8; len = Math.min(l, all.length - start); break; }
                pos += 8 + l;
            }
            short[] s = new short[len / 2 + RATE * 2];
            for (int i = 0; i < len / 2; i++) s[i] = (short) ((all[start + 2 * i] & 255) | (all[start + 2 * i + 1] << 8));
            injectPos = 0; injected = s;
            Log.i(TAG, "test: feeding " + wav.getName() + " into the listener");
        } catch (Exception e) { Log.w(TAG, "inject failed", e); }
    }
    private static long mutedSince, lvlAt, lastSound;
    private static double lvlMax;
    private static boolean micWarned;
    /** Audio of the command said in the same breath as the wake word (fed to the command recogniser first). */
    private static volatile short[] carryOver;
    private static volatile boolean carryForVosk; // true when carryOver starts after the wake word, not before it

    public static synchronized String ensureModel() {
        String id = App.str("voiceModel", "en-in");
        if (!Models.voiceReady(id)) {
            id = Models.voiceReady("en-in") ? "en-in" : Models.voiceReady("en-us") ? "en-us" : null;
            if (id == null) return "no-voice-model";
        }
        if (model != null && id.equals(modelId)) return null;
        try {
            if (model != null) model.close();
            org.vosk.LibVosk.setLogLevel(org.vosk.LogLevel.WARNINGS);
            model = new Model(Models.voiceModel(id).getAbsolutePath());
            modelId = id;
            return null;
        } catch (Throwable t) { model = null; return "voice-model-error"; }
    }

    static synchronized SpeakerModel speakerModel() {
        if (spkModel != null) return spkModel;
        File d = Models.voiceModel("spk");
        if (!new File(d, "mfcc.conf").exists() && !new File(d, "final.ext.raw").exists()) return null;
        try { spkModel = new SpeakerModel(d.getAbsolutePath()); } catch (Throwable t) { Log.w(TAG, "speaker model", t); }
        return spkModel;
    }

    /** Direct call into Vosk to check its vocabulary (not exposed by the Java wrapper). */
    static class VW {
        static { com.sun.jna.Native.register(VW.class, "vosk"); }
        static native int vosk_model_find_word(com.sun.jna.Pointer model, String word);
    }

    public static boolean knowsWord(String w) {
        w = w.toLowerCase().trim();
        String key = "known_" + App.str("voiceModel", "en-in") + "_" + w;
        if (model == null) return App.flag(key, true);
        try {
            boolean ok = VW.vosk_model_find_word(model.getPointer(), w) >= 0;
            App.prefs().edit().putBoolean(key, ok).apply();
            return ok;
        } catch (Throwable t) { return true; }
    }

    public static String wakeWord() {
        String n = App.name().toLowerCase().replaceAll("[^a-z ]", " ").trim();
        return n.isEmpty() ? "nova" : n.split("\\s+")[0];
    }

    public static synchronized String startWake(Listener l) {
        String err = ensureModel();
        if (err != null) return err;
        wakeListener = l; wakeEnabled = true;
        startThread();
        return null;
    }

    public static synchronized String listenOnce(Listener l) {
        String err = ensureModel();
        if (err != null) return err;
        cmdListener = l; commandMode = true;
        startThread();
        return null;
    }

    /** Records the owner saying the wake word 3 times so only their voice wakes the assistant. */
    public static synchronized String enroll(EnrollListener l) {
        String err = ensureModel();
        if (err != null) return err;
        synchronized (enrollVecs) { enrollVecs.clear(); }
        enrollTaken = 0; segLen = 0; inSeg = false; noiseLvl = 300;
        enrollListener = l;
        startThread();
        return null;
    }

    public static boolean enrolled() { return !App.str("ownerVoice", "").isEmpty(); }
    public static void forgetVoice() { App.prefs().edit().remove("ownerVoice").apply(); PersonalWake.forget(); }
    public static boolean wakeTrained() { return PersonalWake.trained(); }

    public static synchronized void stopWake() { wakeEnabled = false; wakeListener = null; if (!commandMode && enrollListener == null) running = false; }
    public static synchronized void cancelCommand() { commandMode = false; cmdListener = null; if (!wakeEnabled && enrollListener == null) running = false; }
    public static synchronized void stopAll() {
        wakeEnabled = false; commandMode = false; running = false; wakeListener = null; cmdListener = null; enrollListener = null;
    }
    public static boolean isListening() { return running && (thread != null && thread.isAlive()); }

    public static synchronized void release() {
        stopAll();
        Thread t = thread;
        if (t != null) try { t.join(1500); } catch (InterruptedException ignored) {}
        if (model != null) { model.close(); model = null; modelId = ""; }
        if (spkModel != null) { spkModel.close(); spkModel = null; }
        WakeWord.release();
        Whisper.release();
    }

    private static void startThread() {
        if (running && thread != null && thread.isAlive()) return;
        running = true;
        thread = new Thread(Voice::loop, "voice");
        thread.start();
    }

    /** Recognizer for the wake word: limited vocabulary, word confidences, speaker vector. */
    private static Recognizer newWakeRecognizer(String w) throws Exception {
        String grammar = "[\"hey " + w + "\", \"hi " + w + "\", \"ok " + w + "\", \"a " + w + "\", \"" + w + "\", \"[unk]\"]";
        Recognizer r = new Recognizer(model, RATE, grammar);
        r.setWords(true);
        SpeakerModel sm = (enrolled() || enrollListener != null) ? speakerModel() : null;
        if (sm != null) r.setSpeakerModel(sm);
        return r;
    }

    @SuppressLint("MissingPermission")
    private static void loop() {
        // Keep the audio thread ahead of model/TTS loading; a starved reader drops speech.
        try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO); }
        catch (Throwable t) { try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO); } catch (Throwable ignored) {} }
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufferBytes = Math.max(min, RATE * 2); // 1 s of headroom for CPU spikes
        AudioRecord rec = null;
        Recognizer wake = null, cmd = null;
        NoiseSuppressor ns = null; AutomaticGainControl agc = null; AcousticEchoCanceler aec = null;
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufferBytes);
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("mic");
            Log.i(TAG, "mic: 16 kHz mono, buffer " + bufferBytes + " bytes");
            int sid = rec.getAudioSessionId();
            // the phone's own clean-up of background noise and echo (works on most phones)
            if (NoiseSuppressor.isAvailable()) { ns = NoiseSuppressor.create(sid); if (ns != null) ns.setEnabled(true); }
            if (AcousticEchoCanceler.isAvailable()) { aec = AcousticEchoCanceler.create(sid); if (aec != null) aec.setEnabled(true); }
            if (AutomaticGainControl.isAvailable()) { agc = AutomaticGainControl.create(sid); if (agc != null) agc.setEnabled(true); }
            rec.startRecording();
            // follow the headset: its mic while it is connected, the phone mic otherwise
            routeMic(rec);
            devCallback = new AudioDeviceCallback() {
                @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) { reroute = true; }
                @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { reroute = true; }
            };
            try { am().registerAudioDeviceCallback(devCallback, new Handler(Looper.getMainLooper())); }
            catch (Throwable t) { Log.w(TAG, "mic callback", t); devCallback = null; }
            short[] buf = new short[RATE / 10]; // 100 ms
            String w = wakeWord();
            ShortBuffer utt = new ShortBuffer(RATE * 12);   // audio of the current wake-recogniser utterance
            ShortBuffer said = new ShortBuffer(RATE * 20);  // audio of the command (for Whisper)
            ShortBuffer recent = new ShortBuffer(RATE * 2);  // last 2 s, to check whose voice said the wake word
            ShortBuffer preRoll = new ShortBuffer(RATE * 3 / 2); // 1.5 s before the wake word: keeps the first command word
            boolean kwsOk = WakeWord.ensure();
            Log.i(TAG, "wake word detector: " + (kwsOk ? "keyword spotter" : "speech model (fallback)"));
            long cmdStart = 0, lastVoice = 0;
            String lastPartial = "";
            boolean cmdHeard = false;
            double noiseFloor = 300;
            boolean enrollMode = false;
            lastSound = System.currentTimeMillis(); micWarned = false; lvlAt = lastSound; lvlMax = 0;
            long wakeFed = 0; // samples given to the wake recogniser since it was created/reset (its word times count from there)
            long lastRoute = 0;
            while (running) {
                long nowMs = System.currentTimeMillis();
                if (reroute || nowMs - lastRoute > 5000) {
                    reroute = false; lastRoute = nowMs;
                    int gen = routeGen;
                    routeMic(rec);
                    if (gen != routeGen) {
                        // the microphone changed: throw away audio half-heard from the old device
                        if (wake != null) { wake.reset(); utt.clear(); wakeFed = 0; }
                        if (cmd != null) { cmd.reset(); said.clear(); cmdStart = nowMs; lastVoice = nowMs; lastPartial = ""; cmdHeard = false; }
                        recent.clear(); preRoll.clear(); noiseFloor = 300;
                    }
                }
                int n = rec.read(buf, 0, buf.length);
                if (n <= 0) continue;
                short[] inj = injected; // test recording fed in place of the mic (silent, works with earbuds)
                if (inj != null) {
                    int k = Math.min(n, inj.length - injectPos);
                    System.arraycopy(inj, injectPos, buf, 0, k);
                    for (int z = k; z < n; z++) buf[z] = 0;
                    injectPos += k;
                    if (injectPos >= inj.length) injected = null;
                }
                // keep the last 30 s of mic audio (only in memory; saved only when the test hook asks, to tune "Hey Nova")
                for (int z = 0; z < n; z++) { RING[ringPos] = buf[z]; ringPos = (ringPos + 1) % RING.length; }
                // diagnostics: how loud the mic is (all zeros = Android is blocking the mic for us)
                double lvl = rms(buf, n);
                if (lvl > lvlMax) lvlMax = lvl;
                if (lvl > 0) lastSound = System.currentTimeMillis();
                if (System.currentTimeMillis() - lvlAt > 30_000) {
                    Log.i(TAG, "mic level: max " + (int) lvlMax + (muted ? " (muted)" : "") + (commandMode ? " (command)" : ""));
                    lvlMax = 0; lvlAt = System.currentTimeMillis();
                }
                if (System.currentTimeMillis() - lastSound > 15_000 && !micWarned) {
                    micWarned = true;
                    Log.w(TAG, "mic gives only silence: Android is blocking it");
                    App.emit("voice", App.obj("state", "error", "error", "mic-blocked"));
                    VoiceService s = VoiceService.self; if (s != null) App.MAIN.post(s::micBlocked);
                }
                if (muted) {
                    if (mutedSince == 0) mutedSince = System.currentTimeMillis();
                    // safety: if speech got stuck (or never cleared the flag), listen again
                    long m = System.currentTimeMillis() - mutedSince;
                    if ((m > 25_000 && !Speaker.isSpeaking()) || m > 120_000) {
                        android.util.Log.w("PocketAI", "mic was muted too long, un-muting");
                        muted = false;
                    } else {
                        if (wake != null) { wake.reset(); utt.clear(); wakeFed = 0; }
                        preRoll.clear(); // never feed Nova's own voice into the next command
                        // barge-in: "Hey Nova" while Nova is talking stops it and listens again
                        if (kwsOk && wakeEnabled && enrollListener == null && !commandMode) {
                            String kw = WakeWord.feed(buf, n);
                            if (PersonalWake.feed(buf, n) && kw == null) kw = "HEY_NOVA (your voice)";
                            boolean earbuds = headsetOut();
                            // with earbuds Nova's own voice can't reach the mic, so any clear speech interrupts it
                            if (earbuds && lvl > 1800) loudFrames++; else loudFrames = Math.max(0, loudFrames - 1);
                            if (kw != null || (earbuds && loudFrames >= 6)) {
                                Log.i(TAG, "barge-in: " + (kw != null ? kw : "user started talking"));
                                loudFrames = 0;
                                muted = false; mutedSince = 0;
                                recent.clear();
                                App.MAIN.post(Speaker::stop);
                                fireWake();
                            }
                        }
                        continue;
                    }
                }
                mutedSince = 0; loudFrames = 0;

                // ---- command ----
                if (commandMode) {
                    if (cmd == null) {
                        cmd = new Recognizer(model, RATE);
                        // Vosk's default endpointer cuts at short pauses. LONG waits for a real sentence end.
                        try { Recognizer.class.getMethod("setEndpointerMode", int.class).invoke(cmd, 2); } catch (Throwable ignored) {}
                        cmdStart = System.currentTimeMillis(); lastVoice = cmdStart; lastPartial = "";
                        cmdHeard = false;
                        said.clear();
                        short[] carry = carryOver; carryOver = null;
                        boolean carryForCmd = carryForVosk; carryForVosk = false;
                        if (carry != null && carry.length > 0) {
                            // Whisper always gets the pre-roll (it can hear the first word said with the wake word).
                            said.add(carry, carry.length);
                            // Vosk only gets carry-over that starts after the wake word, not the wake word itself.
                            if (carryForCmd) cmd.acceptWaveForm(carry, carry.length);
                        }
                    }
                    said.add(buf, n);
                    boolean end = cmd.acceptWaveForm(buf, n);
                    long now = System.currentTimeMillis();
                    String text;
                    boolean changed = false;
                    if (end) text = field(cmd.getResult(), "text");
                    else {
                        String p = field(cmd.getPartialResult(), "partial");
                        if (!p.equals(lastPartial)) { lastPartial = p; changed = true; Listener cl = cmdListener; if (cl != null) cl.onPartial(p); Overlay.partial(p); }
                        text = null;
                    }
                    // Adaptive level: Bluetooth headsets are often much quieter than the phone mic.
                    double level = rms(buf, n);
                    boolean loud = level > Math.max(300, noiseFloor * 2.4);
                    if (!loud && !changed) noiseFloor = Math.min(1200, noiseFloor * 0.995 + Math.min(level, 1200) * 0.005);
                    if (changed || loud) { lastVoice = now; cmdHeard = true; }
                    // Wait 6 s for the first word, then 2.6 s of silence. The old 1.8 s rule
                    // cut people off before they started, or in the middle of a sentence.
                    boolean timeout = (now - cmdStart > 20000)
                            || (!cmdHeard && now - cmdStart > 6000)
                            || (cmdHeard && now - lastVoice > 2600);
                    // Vosk's end-of-utterance is reliable once it has text; finalize it even
                    // when the same chunk was loud (the old code silently dropped those results).
                    if ((end && text != null && !text.isEmpty()) || timeout) {
                        if (text == null || text.isEmpty()) text = field(cmd.getFinalResult(), "text");
                        Listener cl = cmdListener;
                        commandMode = false; cmdListener = null;
                        cmd.close(); cmd = null;
                        if (wake != null) { wake.reset(); utt.clear(); wakeFed = 0; }
                        WakeWord.reset(); recent.clear(); preRoll.clear();
                        short[] audio = said.toArray();
                        String vosk = stripWake(text);
                        Log.i(TAG, "command (vosk): '" + vosk + "', " + audio.length / RATE + " s of audio");
                        Chime.end();
                        // better transcription (and Gujarati/Hindi) with Whisper, off this audio thread
                        new Thread(() -> {
                            String best = vosk;
                            if (Whisper.ready() && audio.length > RATE / 2) {
                                String wt = Whisper.transcribe(audio);
                                if (wt != null && !wt.trim().isEmpty()) best = stripWake(wt.trim());
                            }
                            String fin = best;
                            Log.i(TAG, "command: '" + fin + "'");
                            Overlay.partial(fin);
                            if (cl != null) App.MAIN.post(() -> cl.onCommand(fin));
                            else App.MAIN.post(Overlay::hide);
                        }, "stt").start();
                        if (!wakeEnabled && enrollListener == null) break;
                    }
                    continue;
                }

                // ---- voice training / wake word ----
                boolean enrolling = enrollListener != null;
                if (!wakeEnabled && !enrolling) break;
                recent.add(buf, n);
                preRoll.add(buf, n);
                if (enrolling) { enrollCapture(buf, n, lvl); continue; }
                if (kwsOk && !enrolling) {
                    String kw = WakeWord.feed(buf, n);
                    // the owner's own trained "Hey Nova" (learned from their recordings) also wakes
                    if (PersonalWake.feed(buf, n) && kw == null) kw = "HEY_NOVA (your voice)";
                    collect(buf, n, lvl, kw != null);
                    if (kw == null) continue;
                    Log.i(TAG, "WAKE (keyword spotter): " + kw);
                    if (enrolled() && App.flag("onlyMe", true) && speakerModel() != null) {
                        double sim = voiceCheck(recent.toArray());
                        Log.i(TAG, "voice match " + String.format("%.2f", sim));
                        if (sim < App.num("voiceMatch", 45) / 100.0) { Log.i(TAG, "wake ignored: not the owner's voice"); App.emit("voice", App.obj("state", "notyou")); continue; }
                    }
                    recent.clear();
                    carryPreRoll(preRoll);
                    fireWake();
                    continue;
                }
                if (wake == null || enrolling != enrollMode) { if (wake != null) wake.close(); wake = newWakeRecognizer(w); enrollMode = enrolling; utt.clear(); wakeFed = 0; }
                utt.add(buf, n);
                wakeFed += n;
                boolean fin = wake.acceptWaveForm(buf, n);
                if (!fin) {
                    // fast path: clear "hey nova" in the live result, when no voice check is needed
                    String p = field(wake.getPartialResult(), "partial");
                    if (!enrolling && !enrolled() && (p.contains("hey " + w) || p.contains("ok " + w) || p.contains("hi " + w))) {
                        Log.i(TAG, "WAKE (partial): " + p);
                        wake.reset(); utt.clear(); wakeFed = 0;
                        carryPreRoll(preRoll);
                        fireWake();
                    }
                    if (utt.size() > RATE * 10) { wake.reset(); utt.clear(); wakeFed = 0; }
                    continue;
                }
                JSONObject r = json(wake.getResult());
                short[] uttAudio = utt.toArray();
                long uttStart = wakeFed - uttAudio.length; // where this utterance starts on the recogniser's clock
                utt.clear();
                String heard = r.optString("text", "");
                if (heard.isEmpty() || heard.equals("[unk]")) continue;
                Log.i(TAG, "wake heard: " + r.optString("text") + " " + confs(r));
                if (enrolling) { enrollStep(r, w); continue; }
                double[] score = wakeScore(r, w);
                if (score[0] < 0) continue;
                if (enrolled() && App.flag("onlyMe", true)) {
                    double sim = similarity(r.optJSONArray("spk"));
                    Log.i(TAG, "voice match " + String.format("%.2f", sim));
                    if (sim < App.num("voiceMatch", 45) / 100.0) { App.emit("voice", App.obj("state", "notyou")); continue; }
                }
                Log.i(TAG, "WAKE: " + heard);
                // keep whatever was said after the wake word ("hey nova what time is it" in one breath)
                carryOver = null; carryForVosk = false;
                if (score[1] > 0) {
                    int from = (int) Math.max(0, Math.min(uttAudio.length, score[1] * RATE - uttStart));
                    if (uttAudio.length - from > RATE / 5) {
                        short[] c = new short[uttAudio.length - from];
                        System.arraycopy(uttAudio, from, c, 0, c.length);
                        carryOver = c; carryForVosk = true;
                    }
                }
                preRoll.clear();
                fireWake();
            }
        } catch (Throwable t) {
            Log.e(TAG, "voice loop error", t);
            App.emit("voice", App.obj("state", "error", "error", String.valueOf(t.getMessage())));
        } finally {
            if (devCallback != null) {
                try { am().unregisterAudioDeviceCallback(devCallback); } catch (Throwable ignored) {}
                devCallback = null;
            }
            reroute = false;
            releaseRoute();
            if (rec != null) { try { rec.stop(); } catch (Exception ignored) {} rec.release(); }
            if (ns != null) ns.release();
            if (aec != null) aec.release();
            if (agc != null) agc.release();
            if (wake != null) wake.close();
            if (cmd != null) cmd.close();
            running = false;
        }
    }

    /** Similarity (0..1) between the owner's trained voice and this audio. */
    private static double voiceCheck(short[] audio) {
        Recognizer r = null;
        try {
            r = new Recognizer(model, RATE);
            r.setSpeakerModel(speakerModel());
            r.acceptWaveForm(audio, audio.length);
            return similarity(json(r.getFinalResult()).optJSONArray("spk"));
        } catch (Throwable t) { return 1; }
        finally { if (r != null) r.close(); }
    }

    private static void fireWake() {
        Listener wl = wakeListener;
        if (wl != null) { commandMode = true; cmdListener = null; App.MAIN.post(wl::onWake); }
    }

    /** Keeps the audio just before the wake word, so "Hey Nova, play ..." does not lose "play". */
    private static void carryPreRoll(ShortBuffer preRoll) {
        short[] p = preRoll.toArray();
        preRoll.clear();
        if (p.length == 0) return;
        int keep = Math.min(p.length, RATE * 3 / 2); // 1.5 s is enough for the wake word + first word
        short[] c = new short[keep];
        System.arraycopy(p, p.length - keep, c, 0, keep);
        carryOver = c;
        carryForVosk = false; // this includes the wake word; Vosk must start after it
    }

    /** Removes a leading "Hey <name>" from a command (Whisper hears it in the pre-roll). */
    static String stripWake(String t) {
        if (t == null) return "";
        String s = t.trim();
        if (s.isEmpty()) return s;
        String name = App.name();
        String re = "(?i)^\\s*(?:(?:hey|hi|ok|a)\\s+)?(?:"
                + java.util.regex.Pattern.quote(name) + "|" + java.util.regex.Pattern.quote(wakeWord())
                + ")\\b[\\s,.:;!?\\-]*";
        String out = s.replaceFirst(re, "").trim();
        return out.isEmpty() ? s : out;
    }

    /**
     * Decides if a final wake result is really the wake word.
     * Returns {-1} for no, or {confidence, endTimeOfWakeWordSeconds}.
     */
    static double[] wakeScore(JSONObject r, String w) {
        JSONArray words = r.optJSONArray("result");
        if (words == null) return new double[]{-1};
        boolean strict = App.flag("strictWake", true);
        for (int i = 0; i < words.length(); i++) {
            JSONObject o = words.optJSONObject(i);
            if (!w.equals(o.optString("word"))) continue;
            double c = o.optDouble("conf", 0);
            String prev = i > 0 ? words.optJSONObject(i - 1).optString("word") : "";
            double pc = i > 0 ? words.optJSONObject(i - 1).optDouble("conf", 0) : 0;
            boolean greeting = prev.matches("hey|hi|ok|a") && pc >= 0.35 && words.optJSONObject(i - 1).optDouble("end", 0) > o.optDouble("start", 0) - 0.6;
            // "hey nova", or a very clear "nova" said on its own (the small model often misses "hey" in an Indian accent)
            boolean ok = (greeting && c >= 0.55) || (c >= (strict ? 0.92 : 0.75) && words.length() <= 2);
            if (ok) return new double[]{c, o.optDouble("end", 0) - 0.05};
        }
        return new double[]{-1};
    }

    private static void enrollStep(JSONObject r, String w) {
        EnrollListener l = enrollListener;
        JSONArray spk = r.optJSONArray("spk");
        if (l == null) return;
        if (spk == null || r.optString("text").replace("[unk]", "").trim().isEmpty()) { App.MAIN.post(() -> l.onStep(enrollVecs.size(), 3, "Didn't catch it. Say \"Hey " + App.name() + "\" again.")); return; }
        float[] v = new float[spk.length()];
        for (int i = 0; i < v.length; i++) v[i] = (float) spk.optDouble(i);
        int done;
        synchronized (enrollVecs) { enrollVecs.add(v); done = enrollVecs.size(); }
        if (done >= 3) {
            float[] avg = new float[v.length];
            synchronized (enrollVecs) { for (float[] e : enrollVecs) for (int i = 0; i < avg.length; i++) avg[i] += e[i] / enrollVecs.size(); }
            StringBuilder sb = new StringBuilder();
            for (float f : avg) sb.append(f).append(',');
            App.prefs().edit().putString("ownerVoice", sb.toString()).apply();
            enrollListener = null;
            if (!wakeEnabled && !commandMode) running = false;
            App.MAIN.post(() -> l.onStep(3, 3, "Done. Now only your voice wakes " + App.name() + "."));
        } else App.MAIN.post(() -> l.onStep(done, 3, "Good. Say it again (" + done + " of 3)."));
    }

    static double similarity(JSONArray spk) {
        String s = App.str("ownerVoice", "");
        if (spk == null || s.isEmpty()) return 1;
        String[] parts = s.split(",");
        double dot = 0, a = 0, b = 0;
        for (int i = 0; i < Math.min(parts.length, spk.length()); i++) {
            double x = Double.parseDouble(parts[i]), y = spk.optDouble(i);
            dot += x * y; a += x * x; b += y * y;
        }
        return a == 0 || b == 0 ? 0 : dot / Math.sqrt(a * b);
    }

    static double rms(short[] b, int n) {
        double s = 0;
        for (int i = 0; i < n; i++) s += (double) b[i] * b[i];
        return Math.sqrt(s / Math.max(1, n));
    }

    private static String confs(JSONObject r) {
        JSONArray a = r.optJSONArray("result");
        if (a == null) return "";
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); b.append(o.optString("word")).append(':').append(String.format("%.2f", o.optDouble("conf"))).append(' '); }
        return b.append(']').toString();
    }

    public static void setCommandListener(Listener l) { cmdListener = l; commandMode = true; }

    private static JSONObject json(String s) { try { return new JSONObject(s); } catch (Exception e) { return new JSONObject(); } }
    private static String field(String json, String key) { return json(json).optString(key, "").trim(); }

    /** Growable buffer of 16-bit samples with a maximum length (keeps the newest audio). */
    static class ShortBuffer {
        private short[] a; private int n; private final int max;
        ShortBuffer(int max) { this.max = max; a = new short[RATE]; }
        void add(short[] b, int len) {
            if (n + len > max) { int drop = n + len - max; System.arraycopy(a, drop, a, 0, n - drop); n -= drop; }
            if (n + len > a.length) { short[] na = new short[Math.min(max, Math.max(a.length * 2, n + len))]; System.arraycopy(a, 0, na, 0, n); a = na; }
            System.arraycopy(b, 0, a, n, len); n += len;
        }
        int size() { return n; }
        void clear() { n = 0; }
        short[] toArray() { short[] r = new short[n]; System.arraycopy(a, 0, r, 0, n); return r; }
    }
}
