package dev.bestlock.notivault;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Typeface;
import android.os.Build;
import android.os.PowerManager;
import android.util.Log;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Technical log for bug reports, kept in the app's private storage.
 *
 * PRIVACY RULE: never log notification content (titles, message text, sender names).
 * Only log what the app did, package names, counts and errors.
 * NotiVault handles private messages, so exception messages are never logged either.
 */
public final class DiagLog {
    private static final String TAG = "NotiVault";
    private static final long MAX_BYTES = 128 * 1024;          // then rotate to diag.old.log
    private static final int REPORT_LINES = 400;
    /** Exception messages can contain text the app was handling, so they are left out here. */
    private static final boolean LOG_EXCEPTION_MESSAGES = false;
    private static final SimpleDateFormat FMT = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);

    private static Context app;

    private DiagLog() { }

    /** Call once from Application.onCreate: remembers the context and records crashes. */
    public static void init(Context c) {
        app = c.getApplicationContext();
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try { write("CRASH in thread " + t.getName() + "\n" + trace(e)); } catch (Throwable ignored) { }
            if (previous != null) previous.uncaughtException(t, e);
        });
        i("app started, version " + version());
    }

    public static void i(String msg) {
        Log.i(TAG, msg);
        write(msg);
    }

    public static void e(String msg, Throwable t) {
        Log.w(TAG, msg + ": " + t.getClass().getName());
        write("ERROR " + msg + "\n" + trace(t));
    }

    private static synchronized void write(String msg) {
        if (app == null) return;
        try {
            File f = new File(app.getFilesDir(), "diag.log");
            if (f.length() > MAX_BYTES) {
                File old = new File(app.getFilesDir(), "diag.old.log");
                //noinspection ResultOfMethodCallIgnored
                old.delete();
                //noinspection ResultOfMethodCallIgnored
                f.renameTo(old);
            }
            try (FileWriter w = new FileWriter(f, true)) {
                w.write(FMT.format(new Date()) + "  " + msg + "\n");
            }
        } catch (Exception ignored) { }
    }

    /** Stack trace with only class names and code lines (plus messages, where that is safe). */
    private static String trace(Throwable t) {
        if (LOG_EXCEPTION_MESSAGES) {
            StringWriter sw = new StringWriter();
            t.printStackTrace(new PrintWriter(sw));
            return sw.toString().trim();
        }
        StringBuilder b = new StringBuilder();
        int depth = 0;
        while (t != null && depth++ < 5) {
            b.append(depth == 1 ? "" : "Caused by: ").append(t.getClass().getName()).append('\n');
            StackTraceElement[] st = t.getStackTrace();
            for (int i = 0; i < Math.min(st.length, 25); i++) b.append("    at ").append(st[i]).append('\n');
            t = t.getCause();
        }
        return b.toString().trim();
    }

    private static String version() {
        try {
            PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            return pi.versionName + " (" + pi.getLongVersionCode() + ")";
        } catch (Exception e) {
            return "?";
        }
    }

    private static String prop(String name) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Object v = sp.getMethod("get", String.class).invoke(null, name);
            return v == null ? "" : v.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** The full report: phone details, the app's state, then the newest log lines. */
    public static String report(Context c, String state) {
        StringBuilder b = new StringBuilder();
        b.append(TAG).append(" bug report\n");
        b.append("Made: ").append(FMT.format(new Date())).append('\n');
        b.append("App version: ").append(version()).append('\n');
        b.append("Phone: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" (").append(Build.DEVICE).append(")\n");
        b.append("Android: ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        String os = prop("ro.mi.os.version.name");
        if (os.isEmpty()) os = prop("ro.miui.ui.version.name");
        if (!os.isEmpty()) b.append("HyperOS/MIUI: ").append(os).append(' ').append(prop("ro.mi.os.version.incremental")).append('\n');
        b.append("Build: ").append(Build.DISPLAY).append('\n');
        PowerManager pm = c.getSystemService(PowerManager.class);
        if (pm != null) {
            b.append("Battery optimisation: ")
                    .append(pm.isIgnoringBatteryOptimizations(c.getPackageName()) ? "off (good)" : "on (Android may stop the app)")
                    .append('\n');
        }
        if (state != null && !state.isEmpty()) b.append(state.trim()).append('\n');

        List<String> lines = new ArrayList<>();
        for (String name : new String[]{"diag.old.log", "diag.log"}) {
            File f = new File(c.getFilesDir(), name);
            if (!f.exists()) continue;
            try { lines.addAll(Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)); } catch (Exception ignored) { }
        }
        if (lines.size() > REPORT_LINES) lines = lines.subList(lines.size() - REPORT_LINES, lines.size());
        b.append("\n--- Log, oldest first (").append(lines.size()).append(" lines) ---\n");
        if (lines.isEmpty()) b.append("(empty)\n");
        for (String l : lines) b.append(l).append('\n');
        return b.toString();
    }

    /** Shows the user exactly what will be sent, then opens the share menu. */
    public static void share(Activity a, String state) {
        String text = report(a, state);
        TextView tv = new TextView(a);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        int pad = Math.round(16 * a.getResources().getDisplayMetrics().density);
        tv.setPadding(pad, pad / 2, pad, pad / 2);
        ScrollView sv = new ScrollView(a);
        sv.addView(tv);
        // Fixed height, so a long log scrolls inside and the buttons stay on screen
        FrameLayout box = new FrameLayout(a);
        box.addView(sv, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                Math.round(a.getResources().getDisplayMetrics().heightPixels * 0.45f)));
        new AlertDialog.Builder(a)
                .setTitle("Bug report")
                .setMessage("This is everything that will be shared. It has no message text, only what "
                        + TAG + " did and your phone's model and settings.")
                .setView(box)
                .setPositiveButton("Share", (d, w) -> {
                    Intent send = new Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, TAG + " bug report")
                            .putExtra(Intent.EXTRA_TEXT, text);
                    a.startActivity(Intent.createChooser(send, "Send bug report with"));
                })
                .setNeutralButton("Clear log", (d, w) -> clear(a))
                .setNegativeButton("Close", null)
                .show();
    }

    public static synchronized void clear(Context c) {
        //noinspection ResultOfMethodCallIgnored
        new File(c.getFilesDir(), "diag.log").delete();
        //noinspection ResultOfMethodCallIgnored
        new File(c.getFilesDir(), "diag.old.log").delete();
        i("log cleared");
    }
}
