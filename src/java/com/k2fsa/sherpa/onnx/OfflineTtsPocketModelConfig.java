package com.k2fsa.sherpa.onnx;

/** Mirrors sherpa-onnx v2.0.3 JNI field names. */
public class OfflineTtsPocketModelConfig {
    public String lmFlow = "";
    public String lmMain = "";
    public String encoder = "";
    public String decoder = "";
    public String textConditioner = "";
    public String vocabJson = "";
    public String tokenScoresJson = "";
    public int voiceEmbeddingCacheCapacity = 1;
}
