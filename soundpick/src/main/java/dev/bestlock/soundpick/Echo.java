package dev.bestlock.soundpick;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * Sync mode, run by the helper. Bluetooth is always late (a few hundred ms), so when media plays on
 * Bluetooth and on the speaker or wired headphones at the same time, they don't line up. Here media
 * plays on Bluetooth only; we capture it (it keeps playing on Bluetooth) and play a copy on the
 * speaker/wired, held back by Bluetooth's delay, at its own volume.
 *
 * The copy uses the accessibility audio category, whose output the helper points at the speaker/wired,
 * so it never follows media to Bluetooth.
 */
final class Echo {

    private static final String TAG = "SoundPickHelper";
    private static final int RATE = 48000;
    private static final int FALLBACK_MS = 200;   // a typical Bluetooth delay
    private static final int FRAME = 4;                 // 16-bit stereo
    private static final int CHUNK = RATE / 100 * FRAME; // 10 ms
    static final int COPY_USAGE = AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY;

    private static Echo running;

    /** Extra delay the user dialed in, on top of the measured one (ms, may be negative). */
    private volatile int offsetMs;
    /** Volume of the copy, 1 = as is. */
    private volatile float gain;
    /** Measured: Bluetooth's delay, and how long capture takes. */
    private volatile int btMs = 200, captureMs = 20;

    private volatile boolean stop;
    private Thread thread;
    private Object policy;

    // ---- control (called from the helper's command handler) ----

    static synchronized String start(int offsetMs, float gain) throws Exception {
        stopRunning();
        Echo e = new Echo();
        e.offsetMs = offsetMs;
        e.gain = gain;
        e.begin();
        running = e;
        return "OK";
    }

    static synchronized void stopRunning() {
        if (running != null) {
            running.end();
            running = null;
        }
    }

    static synchronized String adjust(int offsetMs, float gain) {
        if (running == null) return "ERR sync is off";
        running.offsetMs = offsetMs;
        running.gain = gain;
        return "OK";
    }

    /** "S" line for LIST: on, offset, Bluetooth delay, capture delay. */
    static synchronized String status() {
        Echo e = running;
        return e == null ? null : "S\t1\t" + e.offsetMs + "\t" + e.btMs + "\t" + e.captureMs + "\t" + Math.round(e.gain * 100);
    }

    static synchronized boolean on() {
        return running != null;
    }

    // ---- the work ----

    private void begin() throws Exception {
        btMs = measureBluetooth();
        if (btMs == FALLBACK_MS) {   // Bluetooth may still be switching over: try once more
            SystemClock.sleep(700);
            btMs = measureBluetooth();
        }
        AudioFormat inFmt = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build();

        // Capture media and games from every app but ourselves; it still plays where it was going.
        Class<?> ruleB = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
        Object rb = ruleB.getConstructor().newInstance();
        Method add = ruleB.getMethod("addMixRule", int.class, Object.class);
        add.invoke(rb, 1 /* RULE_MATCH_ATTRIBUTE_USAGE */, attrs(AudioAttributes.USAGE_MEDIA));
        add.invoke(rb, 1, attrs(AudioAttributes.USAGE_GAME));
        add.invoke(rb, 1, attrs(AudioAttributes.USAGE_UNKNOWN));
        ruleB.getMethod("excludeMixRule", int.class, Object.class).invoke(rb, 4 /* RULE_MATCH_UID */, Process.myUid());
        Object rule = ruleB.getMethod("build").invoke(rb);

        Class<?> mixC = Class.forName("android.media.audiopolicy.AudioMix");
        Class<?> mixB = Class.forName("android.media.audiopolicy.AudioMix$Builder");
        Object mb = mixB.getConstructor(rule.getClass()).newInstance(rule);
        mixB.getMethod("setFormat", AudioFormat.class).invoke(mb, inFmt);
        mixB.getMethod("setRouteFlags", int.class).invoke(mb, 3 /* ROUTE_FLAG_LOOP_BACK_RENDER */);
        Object mix = mixB.getMethod("build").invoke(mb);

        Class<?> polC = Class.forName("android.media.audiopolicy.AudioPolicy");
        Class<?> polB = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");
        Object pb = polB.getConstructor(Context.class).newInstance((Object) null);
        polB.getMethod("addMix", mixC).invoke(pb, mix);
        policy = polB.getMethod("build").invoke(pb);
        Method register = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", polC);
        register.setAccessible(true);
        int r = (Integer) register.invoke(null, policy);
        if (r != 0) throw new IllegalStateException("audio capture refused (" + r + ")");
        AudioRecord rec = (AudioRecord) polC.getMethod("createAudioRecordSink", mixC).invoke(policy, mix);
        if (rec == null) {
            end();
            throw new IllegalStateException("Android didn't allow copying the audio");
        }

        thread = new Thread(() -> loop(rec), "SoundPickSync");
        thread.start();
    }

    private void end() {
        stop = true;
        if (thread != null) {
            try {
                thread.join(1500);
            } catch (InterruptedException ignored) {
            }
        }
        if (policy != null) {
            try {
                Method m = AudioManager.class.getDeclaredMethod("unregisterAudioPolicyAsyncStatic", policy.getClass());
                m.setAccessible(true);
                m.invoke(null, policy);
            } catch (Throwable t) {
                Log.w(TAG, "unregister: " + t);
            }
        }
    }

    private void loop(AudioRecord rec) {
        AudioTrack track = null;
        try {
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(COPY_USAGE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(RATE * FRAME)   // up to 1 s held back
                    .build();
            rec.startRecording();
            byte[] buf = new byte[CHUNK];
            long written = 0;           // frames
            boolean playing = false;
            int quiet = 0;              // silent chunks in a row
            int skipBytes = 0;          // to drop, when we're running late
            long nextCheck = 0;
            AudioTimestamp ts = new AudioTimestamp(), rts = new AudioTimestamp();

            while (!stop) {
                int n = rec.read(buf, 0, buf.length);
                if (n <= 0) {
                    SystemClock.sleep(5);
                    continue;
                }
                boolean silent = isSilent(buf, n);
                quiet = silent ? quiet + 1 : 0;
                if (playing && quiet > 300) {           // 3 s of nothing: let the speaker rest
                    track.pause();
                    track.flush();
                    playing = false;
                    written = 0;
                    continue;
                }
                if (!playing) {
                    if (silent) continue;
                    track.play();
                    playing = true;
                    written = writeSilence(track, target() * RATE / 1000);
                    nextCheck = SystemClock.uptimeMillis() + 500;
                }
                if (skipBytes > 0) {                    // drop audio to catch up
                    int s = Math.min(skipBytes, n);
                    skipBytes -= s;
                    if (s == n) continue;
                    System.arraycopy(buf, s, buf, 0, n - s);
                    n -= s;
                }
                scale(buf, n, gain);
                track.write(buf, 0, n);
                written += n / FRAME;

                long now = SystemClock.uptimeMillis();
                if (now >= nextCheck) {
                    nextCheck = now + 500;
                    if (rec.getTimestamp(rts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                        long ago = (System.nanoTime() - rts.nanoTime) / 1_000_000;
                        if (ago >= 0 && ago < 500) captureMs = (int) ago;
                    }
                    if (track.getTimestamp(ts)) {
                        long pendingMs = (written - ts.framePosition) * 1000 / RATE
                                - (System.nanoTime() - ts.nanoTime) / 1_000_000;
                        long want = target();
                        long diff = want - pendingMs;
                        if (diff > 15) written += writeSilence(track, diff * RATE / 1000);
                        else if (diff < -15) skipBytes = (int) (-diff * RATE / 1000) * FRAME;
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "sync stopped: " + t);
        } finally {
            try {
                rec.stop();
                rec.release();
            } catch (Throwable ignored) {
            }
            try {
                if (track != null) track.release();
            } catch (Throwable ignored) {
            }
        }
    }

    /** How long our copy should sit in its buffer so it comes out with Bluetooth. */
    private long target() {
        return Math.max(0, Math.min(900, btMs - captureMs + offsetMs));
    }

    private static long writeSilence(AudioTrack t, long frames) {
        if (frames <= 0) return 0;
        byte[] z = new byte[(int) frames * FRAME];
        t.write(z, 0, z.length);
        return frames;
    }

    private static boolean isSilent(byte[] b, int n) {
        for (int i = 0; i < n; i += 2) {
            int v = (short) ((b[i] & 0xff) | (b[i + 1] << 8));
            if (v > 8 || v < -8) return false;
        }
        return true;
    }

    private static void scale(byte[] b, int n, float g) {
        if (Math.abs(g - 1f) < 0.01f) return;
        for (int i = 0; i < n; i += 2) {
            int v = Math.round((short) ((b[i] & 0xff) | (b[i + 1] << 8)) * g);
            if (v > 32767) v = 32767;
            else if (v < -32768) v = -32768;
            b[i] = (byte) v;
            b[i + 1] = (byte) (v >> 8);
        }
    }

    /**
     * Bluetooth's delay: play a moment of silence where media goes (Bluetooth) and ask Android when
     * those frames come out. Falls back to 200 ms, a typical value.
     */
    private static int measureBluetooth() {
        AudioTrack t = null;
        try {
            t = new AudioTrack.Builder()
                    .setAudioAttributes(attrs(AudioAttributes.USAGE_MEDIA))
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            int bufFrames = t.getBufferSizeInFrames();
            byte[] z = new byte[CHUNK];
            t.play();
            long written = 0, end = SystemClock.uptimeMillis() + 800;
            AudioTimestamp ts = new AudioTimestamp();
            int best = -1;
            while (SystemClock.uptimeMillis() < end) {
                t.write(z, 0, z.length);
                written += CHUNK / FRAME;
                if (t.getTimestamp(ts) && ts.framePosition > 0) {
                    long ms = (written - ts.framePosition) * 1000 / RATE - (System.nanoTime() - ts.nanoTime) / 1_000_000;
                    // what the frames spend past our own buffer
                    long beyond = ms - (long) bufFrames * 1000 / RATE;
                    if (beyond > 0) best = (int) beyond;
                }
            }
            Log.i(TAG, "bluetooth delay measured: " + best + " ms");
            return best > 60 && best < 900 ? best : FALLBACK_MS;
        } catch (Throwable e) {
            Log.w(TAG, "bluetooth delay unknown: " + e);
            return FALLBACK_MS;
        } finally {
            if (t != null) t.release();
        }
    }

    private static AudioAttributes attrs(int usage) {
        return new AudioAttributes.Builder().setUsage(usage).build();
    }

    private Echo() {
    }
}
