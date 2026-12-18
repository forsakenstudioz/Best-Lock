package dev.bestlock.notifall;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;

/** User settings, read fresh each time a rain starts. */
public final class Prefs {
    public static final int DIR_DOWN = 0;
    public static final int DIR_RIGHT = 1;

    public static final int STYLE_RAIN = 0;
    public static final int STYLE_SNOW = 1;
    public static final int STYLE_BUBBLES = 2;
    public static final int STYLE_SPARKLE = 3;
    public static final int STYLE_BURST = 4;
    public static final int STYLE_FIREWORKS = 5;
    public static final int STYLE_FOUNTAIN = 6;
    public static final int STYLE_BOUNCE = 7;
    public static final int STYLE_VORTEX = 8;
    public static final int STYLE_CONFETTI = 9;
    public static final String[] STYLE_NAMES = {"Rain", "Snow", "Bubbles", "Sparkle", "Burst",
            "Fireworks", "Fountain", "Bounce", "Vortex", "Confetti"};

    public static final int OFF_DARK = 0;  // black screen, only icons glow, screen off again after
    public static final int OFF_WAKE = 1;  // light up the lock screen and rain over it
    public static final int OFF_NONE = 2;  // do nothing while the screen is off

    public static final int APPS_ALL = 0;
    public static final int APPS_SELECTED = 1;

    public int style;
    public int amount;        // icons per burst
    public int sizeDp;        // size of the nearest icons
    public int speed;         // 1..10
    public int durationSec;   // how long new icons keep appearing
    public int rotation;      // max tilt in degrees
    public int direction;     // rain only: DIR_DOWN or DIR_RIGHT
    public boolean glow;
    public boolean blur;
    public boolean onlyLocked;
    public int offMode;
    public boolean quiet;
    public int quietStart;    // minutes after midnight
    public int quietEnd;
    public boolean pocketCheck;
    public int appMode;

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    public static Prefs load(Context c) {
        SharedPreferences s = sp(c);
        Prefs p = new Prefs();
        p.style = s.getInt("style", STYLE_RAIN);
        p.amount = s.getInt("amount", 35);
        p.sizeDp = s.getInt("sizeDp", 40);
        p.speed = s.getInt("speed", 5);
        p.durationSec = s.getInt("durationSec", 4);
        p.rotation = s.getInt("rotation", 25);
        p.direction = s.getInt("direction", DIR_DOWN);
        p.glow = s.getBoolean("glow", true);
        p.blur = s.getBoolean("blur", true);
        p.onlyLocked = s.getBoolean("onlyLocked", true);
        p.offMode = s.getInt("offMode", OFF_DARK);
        p.quiet = s.getBoolean("quiet", false);
        p.quietStart = s.getInt("quietStart", 23 * 60);
        p.quietEnd = s.getInt("quietEnd", 7 * 60);
        p.pocketCheck = s.getBoolean("pocketCheck", true);
        p.appMode = s.getInt("appMode", APPS_ALL);
        return p;
    }

    /** Global settings with this app's own overrides applied. */
    public static Prefs forApp(Context c, String pkg) {
        Prefs p = load(c);
        SharedPreferences s = sp(c);
        int v;
        if ((v = s.getInt("a_style_" + pkg, -1)) >= 0) p.style = v;
        if ((v = s.getInt("a_amount_" + pkg, -1)) >= 0) p.amount = v;
        if ((v = s.getInt("a_size_" + pkg, -1)) >= 0) p.sizeDp = v;
        return p;
    }

    public boolean inQuietHours() {
        if (!quiet || quietStart == quietEnd) return false;
        Calendar now = Calendar.getInstance();
        int m = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        return quietStart < quietEnd
                ? (m >= quietStart && m < quietEnd)
                : (m >= quietStart || m < quietEnd);      // wraps past midnight
    }

    // ---- simple accessors ----

    public static void putInt(Context c, String key, int v) { sp(c).edit().putInt(key, v).apply(); }
    public static void putBool(Context c, String key, boolean v) { sp(c).edit().putBoolean(key, v).apply(); }
    public static int getInt(Context c, String key, int def) { return sp(c).getInt(key, def); }

    /** Apps chosen to rain when appMode == APPS_SELECTED. */
    public static Set<String> selected(Context c) {
        return new HashSet<>(sp(c).getStringSet("selected", new HashSet<>()));
    }

    public static void setSelected(Context c, String pkg, boolean on) {
        Set<String> s = selected(c);
        if (on) s.add(pkg); else s.remove(pkg);
        sp(c).edit().putStringSet("selected", s).apply();
    }

    /** Apps that have posted notifications, listed first in the app picker. */
    public static Set<String> seen(Context c) {
        return new HashSet<>(sp(c).getStringSet("seen", new HashSet<>()));
    }

    public static void markSeen(Context c, String pkg) {
        Set<String> s = seen(c);
        if (s.add(pkg)) sp(c).edit().putStringSet("seen", s).apply();
    }
}
