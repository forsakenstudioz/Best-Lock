package dev.iconrain;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Last few notifications and what Icon Rain did with them, shown in the app. */
public final class EventLog {
    private static final int MAX = 15;
    private static final List<String> lines = new ArrayList<>();
    private static final SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());

    public static synchronized void add(String app, String what) {
        String line = fmt.format(new Date()) + "  " + app + ": " + what;
        Log.i("IconRain", line);
        lines.add(0, line);
        while (lines.size() > MAX) lines.remove(lines.size() - 1);
    }

    public static synchronized String text() {
        if (lines.isEmpty()) return "Nothing yet. Notifications will show up here.";
        return String.join("\n", lines);
    }
}
