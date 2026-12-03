package com.pocketai.assistant;

import android.content.Intent;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;

/** Required by Android for a digital assistant; real listening happens in Voice. */
public class StubRecognitionService extends RecognitionService {
    @Override protected void onStartListening(Intent i, Callback cb) {
        try { cb.error(SpeechRecognizer.ERROR_CLIENT); } catch (Exception ignored) {}
    }
    @Override protected void onCancel(Callback cb) {}
    @Override protected void onStopListening(Callback cb) {}
}
