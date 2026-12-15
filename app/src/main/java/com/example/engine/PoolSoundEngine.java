package com.example.engine;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * Lazily synthesized pure-Java procedural billiard sound engine for 3D PS Vita Pool mode.
 *
 * Generates 4 tiny 16-bit mono 22050 Hz WAV clips on demand into app cacheDir ONLY when the user
 * enters Pool mode (0 ms cold-boot cost, 0 KB APK bloat!), loaded into Android SoundPool respecting
 * system media volume & user mute preference.
 */
public final class PoolSoundEngine {

    private static final int SAMPLE_RATE = 22050;

    private SoundPool soundPool;
    private int sndClack = 0;
    private int sndCushion = 0;
    private int sndPocket = 0;
    private int sndCueStrike = 0;
    private volatile boolean initialized = false;
    private volatile boolean initStarted = false;
    private volatile boolean enabled = true;
    private long lastClackMs = 0L;
    private long lastCushionMs = 0L;

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** Synthesizes WAV files and loads SoundPool asynchronously off the GL thread (0ms Pool entry!). */
    public void ensureInitializedAsync(Context context) {
        if (initialized || initStarted || context == null) return;
        initStarted = true;
        final Context appCtx = context.getApplicationContext();
        Thread t = new Thread(() -> ensureInitialized(appCtx), "Vita3D-PoolAudio");
        t.setDaemon(true);
        t.start();
    }

    public void ensureInitialized(Context context) {
        if (initialized || context == null) return;
        synchronized (this) {
            if (initialized) return;
            try {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                soundPool = new SoundPool.Builder()
                        .setMaxStreams(6)
                        .setAudioAttributes(attrs)
                        .build();

                File cacheDir = context.getCacheDir();
                sndClack = loadSynth(cacheDir, "vita_pool_clack.wav", synthPhenolicClack());
                sndCushion = loadSynth(cacheDir, "vita_pool_cushion.wav", synthCushionThump());
                sndPocket = loadSynth(cacheDir, "vita_pool_pocket.wav", synthPocketDrop());
                sndCueStrike = loadSynth(cacheDir, "vita_pool_cue.wav", synthCueStrike());
                initialized = true;
            } catch (Throwable ignored) {
                initialized = false;
            }
        }
    }

    public void playClack(float speed) {
        if (!enabled || !initialized || soundPool == null || sndClack == 0) return;
        long now = System.currentTimeMillis();
        if (now - lastClackMs < 24L) return;
        lastClackMs = now;
        float vol = Math.max(0.12f, Math.min(1.0f, speed * 0.14f));
        float rate = 0.94f + Math.min(0.16f, speed * 0.015f);
        soundPool.play(sndClack, vol, vol, 1, 0, rate);
    }

    public void playCushion(float speed) {
        if (!enabled || !initialized || soundPool == null || sndCushion == 0) return;
        long now = System.currentTimeMillis();
        if (now - lastCushionMs < 40L) return;
        lastCushionMs = now;
        float vol = Math.max(0.10f, Math.min(0.85f, speed * 0.12f));
        soundPool.play(sndCushion, vol, vol, 1, 0, 0.96f);
    }

    public void playPocketDrop() {
        if (!enabled || !initialized || soundPool == null || sndPocket == 0) return;
        soundPool.play(sndPocket, 0.90f, 0.90f, 2, 0, 1.0f);
    }

    public void playCueStrike(float power01) {
        if (!enabled || !initialized || soundPool == null || sndCueStrike == 0) return;
        float vol = 0.25f + 0.75f * Math.max(0f, Math.min(1f, power01));
        soundPool.play(sndCueStrike, vol, vol, 2, 0, 0.92f + 0.16f * power01);
    }

    public void release() {
        synchronized (this) {
            if (soundPool != null) {
                try { soundPool.release(); } catch (Throwable ignored) {}
                soundPool = null;
            }
            initialized = false;
        }
    }

    private int loadSynth(File dir, String name, short[] pcm) throws IOException {
        File out = new File(dir, name);
        if (!out.exists() || out.length() < 44) {
            writeWav(out, pcm);
        }
        return soundPool.load(out.getAbsolutePath(), 1);
    }

    // Crisp dual-resonance phenolic resin billiard clack (2.65kHz + 4.9kHz fast exponential decay)
    private static short[] synthPhenolicClack() {
        int n = (int) (SAMPLE_RATE * 0.048f);
        short[] s = new short[n];
        for (int i = 0; i < n; i++) {
            double t = i / (double) SAMPLE_RATE;
            double env = Math.exp(-t * 145.0);
            double v = (Math.sin(2.0 * Math.PI * 2650.0 * t) * 0.62
                    + Math.sin(2.0 * Math.PI * 4920.0 * t) * 0.32
                    + Math.sin(2.0 * Math.PI * 7300.0 * t) * 0.14) * env;
            s[i] = clampSample(v * 0.92);
        }
        return s;
    }

    // Warm vulcanized rubber cushion thump (145Hz pitch drop)
    private static short[] synthCushionThump() {
        int n = (int) (SAMPLE_RATE * 0.075f);
        short[] s = new short[n];
        for (int i = 0; i < n; i++) {
            double t = i / (double) SAMPLE_RATE;
            double env = Math.exp(-t * 58.0);
            double freq = 165.0 - 55.0 * Math.min(1.0, t * 20.0);
            double v = (Math.sin(2.0 * Math.PI * freq * t) * 0.78
                    + Math.sin(2.0 * Math.PI * 310.0 * t) * 0.22) * env;
            s[i] = clampSample(v * 0.85);
        }
        return s;
    }

    // Deep pocket leather thunk + subtle wooden rail rattle
    private static short[] synthPocketDrop() {
        int n = (int) (SAMPLE_RATE * 0.22f);
        short[] s = new short[n];
        for (int i = 0; i < n; i++) {
            double t = i / (double) SAMPLE_RATE;
            double thunk = Math.sin(2.0 * Math.PI * 125.0 * t) * Math.exp(-t * 28.0) * 0.70;
            double rattleT = Math.max(0.0, t - 0.065);
            double rattle = (t > 0.065)
                    ? (Math.sin(2.0 * Math.PI * 820.0 * rattleT) * Math.exp(-rattleT * 42.0) * 0.35)
                    : 0.0;
            s[i] = clampSample((thunk + rattle) * 0.90);
        }
        return s;
    }

    // Leather cue-tip tap on cue ball (warm mid-click)
    private static short[] synthCueStrike() {
        int n = (int) (SAMPLE_RATE * 0.055f);
        short[] s = new short[n];
        for (int i = 0; i < n; i++) {
            double t = i / (double) SAMPLE_RATE;
            double env = Math.exp(-t * 115.0);
            double v = (Math.sin(2.0 * Math.PI * 980.0 * t) * 0.52
                    + Math.sin(2.0 * Math.PI * 2150.0 * t) * 0.36
                    + Math.sin(2.0 * Math.PI * 320.0 * t) * 0.28) * env;
            s[i] = clampSample(v * 0.88);
        }
        return s;
    }

    private static short clampSample(double v) {
        int iv = (int) (v * 32767.0);
        if (iv > 32767) return 32767;
        if (iv < -32768) return -32768;
        return (short) iv;
    }

    private static void writeWav(File file, short[] pcm) throws IOException {
        int dataLen = pcm.length * 2;
        byte[] header = new byte[44];
        header[0] = 'R'; header[1] = 'I'; header[2] = 'F'; header[3] = 'F';
        putLeInt(header, 4, 36 + dataLen);
        header[8] = 'W'; header[9] = 'A'; header[10] = 'V'; header[11] = 'E';
        header[12] = 'f'; header[13] = 'm'; header[14] = 't'; header[15] = ' ';
        putLeInt(header, 16, 16);
        putLeShort(header, 20, 1); // PCM
        putLeShort(header, 22, 1); // mono
        putLeInt(header, 24, SAMPLE_RATE);
        putLeInt(header, 28, SAMPLE_RATE * 2);
        putLeShort(header, 32, 2);
        putLeShort(header, 34, 16);
        header[36] = 'd'; header[37] = 'a'; header[38] = 't'; header[39] = 'a';
        putLeInt(header, 40, dataLen);

        byte[] data = new byte[dataLen];
        for (int i = 0; i < pcm.length; i++) {
            data[i * 2] = (byte) (pcm[i] & 0xFF);
            data[i * 2 + 1] = (byte) ((pcm[i] >> 8) & 0xFF);
        }
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(header);
            fos.write(data);
        }
    }

    private static void putLeInt(byte[] b, int off, int v) {
        b[off]     = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >> 8) & 0xFF);
        b[off + 2] = (byte) ((v >> 16) & 0xFF);
        b[off + 3] = (byte) ((v >> 24) & 0xFF);
    }

    private static void putLeShort(byte[] b, int off, int v) {
        b[off]     = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >> 8) & 0xFF);
    }
}
