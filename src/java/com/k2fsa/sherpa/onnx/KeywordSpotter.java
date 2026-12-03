package com.k2fsa.sherpa.onnx;
/** Always-on keyword spotting ("hey nova") with a tiny streaming model. */
public class KeywordSpotter {
    static { System.loadLibrary("sherpa-onnx-jni"); }
    private long ptr;
    public KeywordSpotter(KeywordSpotterConfig config) {
        ptr = newFromFile(config);
        if (ptr == 0) throw new IllegalStateException("Could not load the keyword spotter");
    }
    public OnlineStream createStream() { return new OnlineStream(createStream(ptr, "")); }
    public boolean isReady(OnlineStream s) { return isReady(ptr, s.ptr); }
    public void decode(OnlineStream s) { decode(ptr, s.ptr); }
    public KeywordSpotterResult getResult(OnlineStream s) { return getResult(ptr, s.ptr); }
    public void reset(OnlineStream s) { reset(ptr, s.ptr); }
    public void release() { if (ptr != 0) { delete(ptr); ptr = 0; } }
    private native long newFromFile(KeywordSpotterConfig config);
    private native void delete(long ptr);
    private native void decode(long ptr, long streamPtr);
    private native void reset(long ptr, long streamPtr);
    private native long createStream(long ptr, String keywords);
    private native boolean isReady(long ptr, long streamPtr);
    private native KeywordSpotterResult getResult(long ptr, long streamPtr);
}
