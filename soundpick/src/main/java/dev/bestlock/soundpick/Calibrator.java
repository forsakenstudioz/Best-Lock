package dev.bestlock.soundpick;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.SystemClock;

/**
 * Sync calibration, done by the phone. Only Bluetooth's delay is unknown: the speaker, wired and USB
 * outputs all play the same delayed copy, on the same playback path, so they come out together.
 *
 * So during calibration the phone speaker is added to the copy as an audible reference, whatever
 * the user picked (wired headphones can't be heard by the microphone, the speaker can). SoundPick
 * plays short chirps as media: they come out of Bluetooth, and (as the delayed copy) out of the
 * speaker. With the Bluetooth device held at the microphone, the gap between the two arrivals is
 * how far off the delay is. A second run with the copy held back a further 150 ms tells which
 * arrival is which. Afterwards the user's own outputs are restored; the delay found fits them too.
 */
final class Calibrator {

    interface Progress {
        void step(String text);
    }

    private static final int RATE = 48000;
    private static final int PERIOD_MS = 1000, CHIRPS = 4, CHIRP_MS = 60, SHIFT_MS = 150;

    /**
     * The new adjustment (ms) for this Bluetooth device, or throws with a readable reason.
     * outputs: what the user picked (one Bluetooth device plus speaker/wired/USB).
     */
    static int run(Context c, java.util.List<Outputs.Device> outputs, int offsetMs, int gainPct, Progress p)
            throws Exception {
        Outputs.Device bt = Helper.bluetoothOf(outputs);
        if (bt == null) throw new IllegalStateException("Pick a Bluetooth device first.");
        String btAddress = bt.address;
        // Add the phone speaker to the copy for the measurement (it's the one the microphone can hear).
        java.util.List<Outputs.Device> withSpeaker = new java.util.ArrayList<>(outputs);
        boolean added = true;
        for (Outputs.Device d : outputs) if (d.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) added = false;
        if (added) withSpeaker.add(new Outputs.Device(android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "", ""));
        try {
            p.step("Getting ready\u2026");
            String err = Helper.syncOn(withSpeaker, offsetMs, gainPct);
            if (err != null) throw new IllegalStateException(err);
            return measureAndSave(c, btAddress, offsetMs, gainPct, p);
        } finally {
            if (added) Helper.syncOn(outputs, Helper.syncOffset(c, btAddress), gainPct);   // back to the user's outputs
        }
    }

    private static int measureAndSave(Context c, String btAddress, int offsetMs, int gainPct, Progress p)
            throws Exception {
        AudioManager am = c.getSystemService(AudioManager.class);
        AudioFocusRequest focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs()).build();
        am.requestAudioFocus(focus);   // pauses music players while we listen
        try {
            SystemClock.sleep(600);
            p.step("Listening (1 of 2)\u2026");
            Helper.adjustSync(offsetMs, gainPct);
            float[] a = peaks(measure());
            p.step("Listening (2 of 2)\u2026");
            Helper.adjustSync(offsetMs + SHIFT_MS, gainPct);
            SystemClock.sleep(300);
            float[] b = peaks(measure());
            Helper.adjustSync(offsetMs, gainPct);

            if (b == null) throw new IllegalStateException("Couldn't hear the Bluetooth device. Hold its speaker "
                    + "(the earcup or earbud) right next to the phone's microphone, keep it quiet, and try again.");
            float gapB = b[0];
            float gapA = a == null ? 0 : a[0];   // one peak: already in time (within a few ms)
            // Copy later than Bluetooth by gapA: the second run's gap grows to gapA + 150.
            // Copy earlier by gapA: it becomes |150 - gapA|.
            float later = Math.abs(gapB - (gapA + SHIFT_MS)), earlier = Math.abs(gapB - Math.abs(SHIFT_MS - gapA));
            if (Math.min(later, earlier) > 40)
                throw new IllegalStateException("The result wasn't clear (too much noise?). Try again somewhere quiet.");
            int fixed = Math.round(later <= earlier ? offsetMs - gapA : offsetMs + gapA);
            fixed = Math.max(-300, Math.min(500, fixed));
            Helper.saveSync(c, btAddress, fixed, gainPct);
            Helper.adjustSync(fixed, gainPct);
            return fixed;
        } finally {
            am.abandonAudioFocusRequest(focus);
        }
    }

    private static AudioAttributes attrs() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }

    /** Plays the chirps and records the microphone meanwhile. */
    private static short[] measure() throws Exception {
        short[] chirp = chirp();
        int periodN = RATE * PERIOD_MS / 1000;
        short[] seq = new short[periodN * CHIRPS];
        for (int k = 0; k < CHIRPS; k++) System.arraycopy(chirp, 0, seq, k * periodN, chirp.length);

        int recN = seq.length + RATE;   // plus a second for the late arrivals
        AudioRecord mic = new AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)   // little processing
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                .setBufferSizeInBytes(recN * 2)
                .build();
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(attrs())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(seq.length * 2)
                .build();
        try {
            track.write(seq, 0, seq.length);
            short[] rec = new short[recN];
            mic.startRecording();
            int got = mic.read(rec, 0, RATE / 5);   // a little silence first
            track.play();
            while (got < recN) {
                int n = mic.read(rec, got, Math.min(4800, recN - got));
                if (n <= 0) break;
                got += n;
            }
            return rec;
        } finally {
            track.release();
            mic.release();
        }
    }

    /** A 60 ms sweep, 1.5 to 6 kHz, softened at the ends: easy to find in a recording. */
    private static short[] chirp() {
        int n = RATE * CHIRP_MS / 1000;
        short[] s = new short[n];
        double f0 = 1500, f1 = 6000, dur = CHIRP_MS / 1000.0;
        for (int i = 0; i < n; i++) {
            double t = i / (double) RATE;
            double phase = 2 * Math.PI * (f0 * t + (f1 - f0) * t * t / (2 * dur));
            double win = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (n - 1));
            s[i] = (short) (Math.sin(phase) * win * 26000);
        }
        return s;
    }

    /**
     * Finds the two arrivals. Correlates the recording with the chirp, folds the chirp periods onto
     * each other, and returns {gap ms between the two strongest arrivals}, or null if there's only one.
     */
    static float[] peaks(short[] rec) {
        short[] tpl = chirp();
        float[] env = correlate(rec, tpl);
        int periodN = RATE * PERIOD_MS / 1000;
        float[] fold = new float[periodN];
        for (int i = 0; i < env.length; i++) fold[i % periodN] += env[i];
        int a = 0;
        for (int i = 1; i < periodN; i++) if (fold[i] > fold[a]) a = i;
        int minSep = RATE * 15 / 1000;   // arrivals closer than 15 ms count as one
        int b = -1;
        for (int i = 0; i < periodN; i++) {
            int d = Math.abs(i - a);
            d = Math.min(d, periodN - d);
            if (d < minSep) continue;
            if (b < 0 || fold[i] > fold[b]) b = i;
        }
        // The second arrival must stand out from the noise floor.
        float[] sorted = fold.clone();
        java.util.Arrays.sort(sorted);
        float noise = sorted[periodN / 2];
        if (b < 0 || fold[b] < noise * 4 || fold[b] < fold[a] * 0.08f) return null;
        int d = Math.abs(a - b);
        d = Math.min(d, periodN - d);
        return new float[]{d * 1000f / RATE};
    }

    /** |cross-correlation|, smoothed over 1 ms, via FFT. */
    private static float[] correlate(short[] x, short[] t) {
        int n = 1;
        while (n < x.length + t.length) n <<= 1;
        double[] xr = new double[n], xi = new double[n], tr = new double[n], ti = new double[n];
        for (int i = 0; i < x.length; i++) xr[i] = x[i];
        for (int i = 0; i < t.length; i++) tr[i] = t[i];
        fft(xr, xi, false);
        fft(tr, ti, false);
        for (int i = 0; i < n; i++) {   // X * conj(T)
            double r = xr[i] * tr[i] + xi[i] * ti[i], im = xi[i] * tr[i] - xr[i] * ti[i];
            xr[i] = r;
            xi[i] = im;
        }
        fft(xr, xi, true);
        float[] env = new float[x.length];
        int w = RATE / 1000;
        double acc = 0;
        for (int i = 0; i < x.length; i++) {
            acc += Math.abs(xr[i]);
            if (i >= w) acc -= Math.abs(xr[i - w]);
            env[i] = (float) acc;
        }
        return env;
    }

    private static void fft(double[] re, double[] im, boolean inverse) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i];
                re[i] = re[j];
                re[j] = t;
                t = im[i];
                im[i] = im[j];
                im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = 2 * Math.PI / len * (inverse ? 1 : -1);
            double wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1, ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int u = i + k, v = i + k + len / 2;
                    double vr = re[v] * cr - im[v] * ci, vi = re[v] * ci + im[v] * cr;
                    re[v] = re[u] - vr;
                    im[v] = im[u] - vi;
                    re[u] += vr;
                    im[u] += vi;
                    double ncr = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = ncr;
                }
            }
        }
        if (inverse) for (int i = 0; i < n; i++) {
            re[i] /= n;
            im[i] /= n;
        }
    }

    private Calibrator() {
    }
}
