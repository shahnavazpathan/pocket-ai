package com.k2fsa.sherpa.onnx;

/** Mirrors sherpa-onnx v2.0.3 JNI field names. */
public class OfflineTtsConfig {
    public OfflineTtsModelConfig model = new OfflineTtsModelConfig();
    public String ruleFsts = "";
    public String ruleFars = "";
    public int maxNumSentences = 1;
    public float silenceScale = 1.0f;
}
