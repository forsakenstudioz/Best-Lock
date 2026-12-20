package dev.bestlock.soundpick;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;

import java.io.File;
import java.util.concurrent.TimeUnit;

import dev.bestlock.soundpick.adb.AdbPairing;
import dev.bestlock.soundpick.adb.AdbServices;
import dev.bestlock.soundpick.adb.AdbShell;

/**
 * Starts the helper from the phone itself, without a computer: with root if the phone has it, else
 * through the phone's own Wireless debugging (Android 11+, paired once with a pairing code).
 */
public final class Starter {

    public interface Progress {
        void step(String text);
    }

    private static final String ADB_WIFI = "adb_wifi_enabled";

    /** The shell command that launches the helper from our installed APK. */
    static String shellCommand(Context c) {
        return "CLASSPATH=" + c.getApplicationInfo().sourceDir + " setsid app_process / " + Server.class.getName()
                + " > /data/local/tmp/soundpick.log 2>&1 < /dev/null & sleep 2";
        // The sleep keeps the shell open while the helper detaches; adb ends everything still
        // attached to the shell when the connection closes.
    }

    /** Returns null when the helper is running, else what to do about it. Slow: call off the main thread. */
    public static synchronized String start(Context c, Progress p) {
        return start(c, p, false);
    }

    /**
     * keepAlive: connect even if the helper runs. Android forgets a wireless pairing that isn't used
     * for 7 days; connecting now and then keeps it.
     */
    static synchronized String start(Context c, Progress p, boolean keepAlive) {
        Progress shown = p == null ? t -> { } : p;
        String r = startLogged(c, t -> {
            android.util.Log.i("SoundPick", "start: " + t);
            shown.step(t);
        }, keepAlive);
        android.util.Log.i("SoundPick", "start result: " + (r == null ? "helper running" : r));
        return r;
    }

    private static String startLogged(Context c, Progress p, boolean keepAlive) {
        String ping = Helper.send("PING");
        android.util.Log.i("SoundPick", "helper says: " + ping);
        boolean current = ping != null && ping.equals("OK " + Server.VERSION);
        if (current && !keepAlive) return null;
        if (current) {
            if (!paired(c) || !canChangeSettings(c)) return null;
            return connect(c, p, "true") == null ? null : "keep-alive failed";
        }
        if (ping != null) {   // an older helper from before an update: replace it
            Helper.send("STOP");
            SystemClock.sleep(600);
        }
        String cmd = shellCommand(c);

        if (hasRoot()) {
            p.step("Starting with root\u2026");
            if (su(new String[]{"su", "2000", "-c", cmd}) || su(new String[]{"su", "-c", cmd})) {
                if (waitForHelper(8000)) return null;
            }
        }

        if (Build.VERSION.SDK_INT < 30)
            return "This Android version has no Wireless debugging. Start the helper with root or from a computer.";
        if (!paired(c)) return "Pair SoundPick with Wireless debugging first (step 3 below).";

        String err = connect(c, p, cmd);
        if (err != null) return err;
        return waitForHelper(8000) ? null : "The helper didn't start. Try again, or restart Wireless debugging.";
    }

    /** Runs a command through the phone's Wireless debugging, switching it on only for the moment. */
    private static String connect(Context c, Progress p, String cmd) {
        boolean turnedOn = false;
        if (hideDeveloperOptions(c) && canChangeSettings(c) && !developerOptionsOn(c)) {
            Settings.Global.putInt(c.getContentResolver(), DEV, 1);   // hidden between starts: show it for now
        }
        if (!wirelessDebuggingOn(c)) {
            if (!canChangeSettings(c))
                return "Turn on Wireless debugging (Settings \u2192 Developer options), then tap Start again.";
            p.step("Turning on Wireless debugging\u2026");
            Settings.Global.putInt(c.getContentResolver(), ADB_WIFI, 1);
            turnedOn = true;
            SystemClock.sleep(2500);
        }
        p.step("Connecting to Wireless debugging\u2026");
        int port = AdbServices.find(c, AdbServices.CONNECT, 4000);
        if (port < 0) {
            p.step("Looking for Wireless debugging\u2026");
            port = AdbServices.probe(20000);
        }
        if (port < 0) return onWifi(c) ? "Couldn't reach Wireless debugging. Is it switched on in Developer options?"
                : "Wireless debugging needs Wi-Fi: connect to any Wi-Fi (no internet needed), then try again.";
        try {
            p.step("Starting the helper\u2026");
            AdbShell.run(c, port, cmd);
            return null;
        } catch (AdbShell.NotPaired e) {
            prefs(c).edit().putBoolean("paired", false).apply();   // e.g. the user revoked it
            return e.getMessage();
        } catch (Exception e) {
            return e.getMessage() != null ? e.getMessage() : "Couldn't connect to Wireless debugging.";
        } finally {
            // Only leave it on if it was on before and we can't switch it ourselves.
            if (turnedOn) {
                SystemClock.sleep(500);
                Settings.Global.putInt(c.getContentResolver(), ADB_WIFI, 0);
            }
            if (hideDeveloperOptions(c)) hideDeveloperOptionsNow(c);
        }
    }

    private static final String DEV = Settings.Global.DEVELOPMENT_SETTINGS_ENABLED;

    static boolean developerOptionsOn(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), DEV, 0) == 1;
    }

    /** Some banking/UPI apps refuse to run while Developer options is on: keep it off between starts. */
    public static boolean hideDeveloperOptions(Context c) {
        return prefs(c).getBoolean("hideDev", false);
    }

    public static void setHideDeveloperOptions(Context c, boolean on) {
        prefs(c).edit().putBoolean("hideDev", on).apply();
    }

    /** Wireless debugging and Developer options off (the helper keeps running). */
    static void hideDeveloperOptionsNow(Context c) {
        if (!canChangeSettings(c)) return;
        try {
            Settings.Global.putInt(c.getContentResolver(), ADB_WIFI, 0);
            Settings.Global.putInt(c.getContentResolver(), DEV, 0);
        } catch (Exception e) {
            android.util.Log.w("SoundPick", "can't hide developer options: " + e);
        }
    }

    /** Wireless debugging needs a Wi-Fi network (no internet needed). */
    public static boolean onWifi(Context c) {
        android.net.ConnectivityManager cm = c.getSystemService(android.net.ConnectivityManager.class);
        for (android.net.Network n : cm.getAllNetworks()) {
            android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            if (nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) return true;
        }
        return false;
    }

    /**
     * After the first setup: Wireless debugging isn't needed any more, SoundPick switches it on by
     * itself for a few seconds after each restart. Returns the message for the user.
     */
    public static String finishSetup(Context c) {
        if (canChangeSettings(c)) {
            if (wirelessDebuggingOn(c)) Settings.Global.putInt(c.getContentResolver(), ADB_WIFI, 0);
            if (hideDeveloperOptions(c)) {
                hideDeveloperOptionsNow(c);
                return "Setup complete. Wireless debugging and Developer options are off again. After a restart, "
                        + "SoundPick turns them on for a few seconds to start its helper, then off again.";
            }
            return "Setup complete. Wireless debugging is off again: SoundPick doesn't need it. After a restart it "
                    + "switches it on for a few seconds to start its helper, then off again. Leave Developer options "
                    + "on (or turn on \"Hide Developer options\" in SoundPick if a banking app complains).";
        }
        return "Setup complete. Your phone doesn't let SoundPick switch Wireless debugging by itself"
                + (Background.brand() == Background.Brand.XIAOMI
                ? " (on Xiaomi: turn on \"USB debugging (Security settings)\" in Developer options, then tap Start helper once more)." : ".")
                + " You can turn Wireless debugging off now; after a restart, turn it on for a moment and SoundPick "
                + "starts its helper by itself.";
    }

    /** Pairs with the code shown under Wireless debugging → Pair device with pairing code. */
    public static String pair(Context c, String code) {
        if (code == null || !code.trim().matches("\\d{6}")) return "The pairing code has 6 digits.";
        int port = AdbServices.find(c, AdbServices.PAIRING, 8000);
        if (port < 0) return "Couldn't find the pairing screen. Keep \"Pair device with pairing code\" open, then try again.";
        try {
            AdbPairing.pair(c, port, code);
        } catch (Exception e) {
            return e.getMessage() != null ? e.getMessage() : "Pairing failed.";
        }
        prefs(c).edit().putBoolean("paired", true).apply();
        return null;
    }

    private static boolean waitForHelper(long ms) {
        long end = SystemClock.uptimeMillis() + ms;
        while (SystemClock.uptimeMillis() < end) {
            if (Helper.running()) return true;
            SystemClock.sleep(300);
        }
        return false;
    }

    public static boolean paired(Context c) {
        return prefs(c).getBoolean("paired", false);
    }

    public static boolean wirelessDebuggingOn(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), ADB_WIFI, 0) == 1;
    }

    /** Granted by the helper the first time it runs, so later starts can switch Wireless debugging on. */
    public static boolean canChangeSettings(Context c) {
        return c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean autoStart(Context c) {
        return prefs(c).getBoolean("autoStart", true);
    }

    public static void setAutoStart(Context c, boolean on) {
        prefs(c).edit().putBoolean("autoStart", on).apply();
    }

    public static boolean hasRoot() {
        for (String d : new String[]{"/system/bin/", "/system/xbin/", "/sbin/", "/su/bin/", "/debug_ramdisk/",
                "/data/adb/ksu/bin/", "/data/adb/ap/bin/", "/system/sbin/", "/vendor/bin/"}) {
            if (new File(d + "su").exists()) return true;
        }
        return false;
    }

    private static boolean su(String[] argv) {
        try {
            Process p = new ProcessBuilder(argv).redirectErrorStream(true).start();
            return p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("soundpick", Context.MODE_PRIVATE);
    }

    private Starter() {
    }
}
