package com.k2fsa.sherpa.onnx;

/** Minimal Java wrapper for sherpa-onnx offline text-to-speech (Kokoro voices). */
public class OfflineTts {
    static { System.loadLibrary("sherpa-onnx-jni"); }
    private long ptr;

    public OfflineTts(OfflineTtsConfig config) {
        ptr = newFromFile(config);
        if (ptr == 0) throw new IllegalStateException("Could not load the voice model");
    }
    public int sampleRate() { return getSampleRate(ptr); }
    public int numSpeakers() { return getNumSpeakers(ptr); }
    public GeneratedAudio generate(String text, int sid, float speed) { return generateImpl(ptr, text, sid, speed); }
    /** Speak a list of sound tokens (one entry per symbol from tokens.txt, " " between words). */
    public GeneratedAudio generateTokens(String[] tokens, int sid, float speed) {
        GenerationConfig g = new GenerationConfig();
        g.sid = sid; g.speed = speed; g.tokens = new String[][]{tokens};
        return generateWithConfigImpl(ptr, null, g, null);
    }
    public void release() { if (ptr != 0) { delete(ptr); ptr = 0; } }

    private native long newFromFile(OfflineTtsConfig config);
    private native void delete(long ptr);
    private native int getSampleRate(long ptr);
    private native int getNumSpeakers(long ptr);
    private native GeneratedAudio generateImpl(long ptr, String text, int sid, float speed);
    private native GeneratedAudio generateWithConfigImpl(long ptr, String text, GenerationConfig config, Object callback);
}
