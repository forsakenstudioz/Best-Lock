package dev.bestlock.notifall;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Last notifications and what NotiFall did with them, shown in the app.
 * Saved to storage so it survives HyperOS killing the app.
 */
public final class EventLog {
    private static final int MAX = 30;
    private static final List<String> lines = new ArrayList<>();
    private static final SimpleDateFormat fmt = new SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault());
    private static SharedPreferences store;

    private static void ensure(Context c) {
        if (store != null) return;
        store = c.getApplicationContext().getSharedPreferences("eventlog", Context.MODE_PRIVATE);
        String saved = store.getString("lines", "");
        if (!saved.isEmpty()) lines.addAll(Arrays.asList(saved.split("\n")));
    }

    public static synchronized void add(Context c, String app, String what) {
        ensure(c);
        String line = fmt.format(new Date()) + "  " + app + ": " + what;
        DiagLog.i(app + ": " + what);   // app name and what we did only, never message text
        lines.add(0, line);
        while (lines.size() > MAX) lines.remove(lines.size() - 1);
        store.edit().putString("lines", String.join("\n", lines)).apply();
    }

    public static synchronized String text(Context c) {
        ensure(c);
        if (lines.isEmpty()) return "Nothing yet. Notifications will show up here.";
        return String.join("\n", lines);
    }

    public static synchronized void clear(Context c) {
        ensure(c);
        lines.clear();
        store.edit().remove("lines").apply();
    }
}
