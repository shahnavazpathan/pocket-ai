package com.pocketai.assistant;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.VibrationEffect;
import android.os.Vibrator;

/** Soft, simple listening sounds (two gentle notes, like the big assistants) + a light buzz. */
public class Chime {
    private static final int SR = 44100;

    /** Two soft rising notes: "listening". */
    public static void start() {
        play(new double[]{523.25, 783.99}, 0.13, 0.30); // C5 -> G5
        try { App.I.getSystemService(Vibrator.class).vibrate(VibrationEffect.createOneShot(25, 80)); } catch (Exception ignored) {}
    }

    /** Two soft falling notes: "got it". */
    public static void end() { play(new double[]{698.46, 523.25}, 0.11, 0.22); } // F5 -> C5

    private static void play(double[] notes, double noteSec, double gain) {
        new Thread(() -> {
            int per = (int) (SR * noteSec);
            int ring = (int) (SR * 0.28);           // each note rings out softly
            short[] pcm = new short[per * (notes.length - 1) + ring + per];
            for (int k = 0; k < notes.length; k++) {
                int len = per + ring;
                for (int i = 0; i < len && k * per + i < pcm.length; i++) {
                    double t = (double) i / SR;
                    double attack = Math.min(1, t / 0.018);            // soft start, no click
                    double env = attack * Math.exp(-t * 7);            // smooth fade
                    double s = Math.sin(2 * Math.PI * notes[k] * t) + 0.08 * Math.sin(2 * Math.PI * notes[k] * 2 * t); // nearly pure tone
                    int idx = k * per + i;
                    int v = pcm[idx] + (int) (s * env * gain * 32767 / 1.1);
                    pcm[idx] = (short) Math.max(-32767, Math.min(32767, v));
                }
            }
            // fade the very end to silence
            int fade = Math.min(pcm.length, SR / 50);
            for (int i = 0; i < fade; i++) pcm[pcm.length - 1 - i] = (short) (pcm[pcm.length - 1 - i] * i / (double) fade);
            try {
                AudioTrack tr = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                        .setAudioFormat(new AudioFormat.Builder().setSampleRate(SR).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                        .setBufferSizeInBytes(pcm.length * 2).setTransferMode(AudioTrack.MODE_STATIC).build();
                tr.write(pcm, 0, pcm.length);
                tr.play();
                Thread.sleep(pcm.length * 1000L / SR + 100);
                tr.release();
            } catch (Exception ignored) {}
        }, "chime").start();
    }
}
