package com.k2fsa.sherpa.onnx;
public class KeywordSpotterResult {
    public final String keyword; public final String[] tokens; public final float[] timestamps;
    public KeywordSpotterResult(String keyword, String[] tokens, float[] timestamps) { this.keyword = keyword; this.tokens = tokens; this.timestamps = timestamps; }
}
