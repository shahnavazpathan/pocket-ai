package com.k2fsa.sherpa.onnx;
public class OnlineStream {
    static { System.loadLibrary("sherpa-onnx-jni"); }
    long ptr;
    OnlineStream(long p) { ptr = p; }
    public void acceptWaveform(float[] samples, int sampleRate) { acceptWaveform(ptr, samples, sampleRate); }
    public void release() { if (ptr != 0) { delete(ptr); ptr = 0; } }
    private native void acceptWaveform(long ptr, float[] samples, int sampleRate);
    private native void delete(long ptr);
}
