package com.k2fsa.sherpa.onnx;

/** Mirrors sherpa-onnx v2.0.3 JNI field names (GetGenerationConfig). */
public class GenerationConfig {
    public float silenceScale = 0.2f;
    public float speed = 1.0f;
    public int sid = 0;
    public float[] referenceAudio = null;
    public int referenceSampleRate = 0;
    public String referenceText = "";
    public int numSteps = 5;
    public java.util.Map<String, String> extra = null;
    public int[][] phonemeCodepoints = null;
    public String[][] tokens = null;
}
