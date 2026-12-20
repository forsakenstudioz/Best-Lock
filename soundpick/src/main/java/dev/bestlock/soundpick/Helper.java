package dev.bestlock.soundpick;

import android.content.Context;
import android.os.IBinder;

/** Talks to the helper (Server) through the Binder it handed us. Call from a background thread. */
public final class Helper {

    private static final Object lock = new Object();
    private static IBinder link;

    /** The helper handed us its Binder (see LinkProvider). Returns the one it replaces. */
    static IBinder attach(IBinder b) {
        synchronized (lock) {
            IBinder old = link;
            link = b;
            lock.notifyAll();
            return old == b ? null : old;
        }
    }

    /** Sends one command; returns the reply, or null when the helper isn't running. */
    public static String send(String command) {
        IBinder b;
        synchronized (lock) {
            // Just after our process starts, the helper may still be on its way to hand over its Binder.
            long until = android.os.SystemClock.uptimeMillis() + 3000;
            while ((link == null || !link.isBinderAlive()) && android.os.SystemClock.uptimeMillis() < until) {
                try {
                    lock.wait(100);
                } catch (InterruptedException e) {
                    break;
                }
            }
            b = link;
        }
        if (b == null || !b.isBinderAlive()) return null;
        return Server.send(b, command);
    }

    /** Called (on any thread) after the output was changed, so open screens can update. */
    public static volatile Runnable onChanged;

    /** Set when our process starts (LinkProvider.onCreate). */
    static volatile Context app;

    /** The output changed (picked here, or a device came or went): update open screens and widgets. */
    static void changed() {
        Runnable r = onChanged;
        if (r != null) r.run();
        Context c = app;
        if (c != null) Widget.updateAll(c);
    }

    public static boolean running() {
        String r = send("PING");
        return r != null && r.startsWith("OK");
    }

    /** null when the helper isn't running. */
    public static Outputs.State state() {
        String r = send("LIST");
        return r == null || !r.endsWith("END") ? null : Outputs.parse(r);
    }

    /** Makes media play on this device. Returns null on success, else why it failed. */
    public static String choose(Outputs.Device d) {
        String err = result(send("SET " + d.type + " " + (d.address.isEmpty() ? "-" : d.address)));
        changed();
        return err;
    }

    /** Plays media on all of these at once (empty = Automatic). */
    public static String chooseMany(java.util.List<Outputs.Device> ds) {
        if (ds.isEmpty()) return automatic();
        Context c = app;
        Outputs.Device bt = bluetoothOf(ds);
        StringBuilder sb = new StringBuilder(c != null && syncOn(c) && canSync(ds)
                ? "SYNC " + syncOffset(c, bt.address) + " " + syncGain(c, bt.address) : "SETM");
        for (Outputs.Device d : ds) sb.append(' ').append(d.spec());
        String err = result(send(sb.toString()));
        changed();
        return err;
    }

    /**
     * What tapping a device does. One at a time: play only there. Several at once: add it to or take it
     * out of the set; starting from Automatic, the set starts as wherever media plays now. Only one
     * Bluetooth device can play at a time (Android's limit), so picking another one replaces it.
     * Returns null on success, else why it failed.
     */
    public static String tap(Outputs.State s, Outputs.Device d, boolean several) {
        if (!several) return choose(d);
        java.util.List<Outputs.Device> set = s.chosen.isEmpty() ? s.playingAll() : s.chosenAll();
        boolean had = false;
        for (int i = set.size() - 1; i >= 0; i--) {
            Outputs.Device x = set.get(i);
            if (x.same(d.type, d.address)) {
                set.remove(i);
                had = true;
            } else if (Outputs.isBluetooth(d.type) && Outputs.isBluetooth(x.type)) {
                set.remove(i);
            }
        }
        if (!had) set.add(d);
        return chooseMany(set);
    }

    /** Sync works when exactly one Bluetooth device plays together with at least one other output. */
    public static boolean canSync(java.util.List<Outputs.Device> ds) {
        int bt = 0, local = 0;
        for (Outputs.Device d : ds) {
            if (Outputs.isBluetooth(d.type)) bt++;
            else local++;
        }
        return bt == 1 && local > 0;
    }

    /** Starts sync on exactly these outputs (one Bluetooth plus others) with this delay and volume. */
    public static String syncOn(java.util.List<Outputs.Device> ds, int offsetMs, int gainPct) {
        StringBuilder sb = new StringBuilder("SYNC " + offsetMs + " " + gainPct);
        for (Outputs.Device d : ds) sb.append(' ').append(d.spec());
        String err = result(send(sb.toString()));
        changed();
        return err;
    }

    /** Changes the running sync's delay and volume (no restart, no gap). */
    public static String adjustSync(int offsetMs, int gainPct) {
        return result(send("SYNCADJ " + offsetMs + " " + gainPct));
    }

    private static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("soundpick", Context.MODE_PRIVATE);
    }

    /** Keep speaker/wired in time with Bluetooth (on by default). */
    public static boolean syncOn(Context c) {
        return prefs(c).getBoolean("sync", true);
    }

    /**
     * The user's own adjustment on top of the measured Bluetooth delay, in ms, remembered for each
     * Bluetooth device (every model has its own delay).
     */
    public static int syncOffset(Context c, String btAddress) {
        return prefs(c).getInt("syncOffset_" + key(btAddress), 0);
    }

    /** Speaker/wired volume in sync mode, percent, remembered for each Bluetooth device. */
    public static int syncGain(Context c, String btAddress) {
        return prefs(c).getInt("syncGain_" + key(btAddress), 100);
    }

    /** True once this Bluetooth device's delay was set by ear or by calibration. */
    public static boolean syncTuned(Context c, String btAddress) {
        return prefs(c).contains("syncOffset_" + key(btAddress));
    }

    public static void saveSync(Context c, String btAddress, int offsetMs, int gainPct) {
        prefs(c).edit().putInt("syncOffset_" + key(btAddress), offsetMs)
                .putInt("syncGain_" + key(btAddress), gainPct).apply();
    }

    public static void setSyncOn(Context c, boolean on) {
        prefs(c).edit().putBoolean("sync", on).apply();
    }

    private static String key(String address) {
        return address == null ? "" : address.toUpperCase(java.util.Locale.ROOT);
    }

    /** The Bluetooth device in a set of outputs (null if none). */
    public static Outputs.Device bluetoothOf(java.util.List<Outputs.Device> ds) {
        for (Outputs.Device d : ds) if (Outputs.isBluetooth(d.type)) return d;
        return null;
    }

    /** "Play on several at once" mode, shared by the app, tile and widget. */
    public static boolean several(Context c) {
        return c.getSharedPreferences("soundpick", Context.MODE_PRIVATE).getBoolean("several", false);
    }

    public static void setSeveral(Context c, boolean on) {
        c.getSharedPreferences("soundpick", Context.MODE_PRIVATE).edit().putBoolean("several", on).apply();
    }

    /** Lets Android pick the output again. */
    public static String automatic() {
        String err = result(send("AUTO"));
        changed();
        return err;
    }

    private static String result(String r) {
        if (r == null) return "The helper isn't running.";
        return r.startsWith("OK") ? null : r.replaceFirst("^ERR ", "");
    }

    /** The command that starts the helper, typed on a computer with adb. */
    public static String startCommand(Context c) {
        return "adb shell \"CLASSPATH=$(pm path " + Outputs.PACKAGE + " | grep base.apk | cut -d: -f2) "
                + "setsid app_process / " + Server.class.getName() + " > /data/local/tmp/soundpick.log 2>&1 & "
                + "sleep 2; cat /data/local/tmp/soundpick.log\"";
    }

    private Helper() {
    }
}
