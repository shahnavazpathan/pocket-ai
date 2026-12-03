package com.k2fsa.sherpa.onnx;

/** Mirrors sherpa-onnx v2.0.3 JNI field names. */
public class OfflineTtsMatchaModelConfig {
    public String acousticModel = "";
    public String vocoder = "";
    public String lexicon = "";
    public String tokens = "";
    public String dataDir = "";
    public float noiseScale = 1.0f;
    public float lengthScale = 1.0f;
}
