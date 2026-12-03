package com.k2fsa.sherpa.onnx;

/** Mirrors sherpa-onnx v2.0.3 JNI field names. */
public class OfflineTtsZipVoiceModelConfig {
    public String tokens = "";
    public String encoder = "";
    public String decoder = "";
    public String vocoder = "";
    public String dataDir = "";
    public String lexicon = "";
    public float featScale = 1.0f;
    public float tShift = 1.0f;
    public float targetRms = 1.0f;
    public float guidanceScale = 1.0f;
}
