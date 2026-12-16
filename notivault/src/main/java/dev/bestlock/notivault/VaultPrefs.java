package dev.bestlock.notivault;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

public final class VaultPrefs {
    public static final int[] KEEP_DAYS = {7, 30, 90, 365, 0};          // 0 = forever
    public static final String[] KEEP_LABELS = {"7 days", "30 days", "90 days", "1 year", "Forever"};

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("vault", Context.MODE_PRIVATE);
    }

    public static int keepDays(Context c) { return sp(c).getInt("keepDays", 30); }
    public static void setKeepDays(Context c, int d) { sp(c).edit().putInt("keepDays", d).apply(); }

    public static boolean saveSilent(Context c) { return sp(c).getBoolean("saveSilent", true); }
    public static boolean saveOngoing(Context c) { return sp(c).getBoolean("saveOngoing", false); }
    public static boolean lock(Context c) { return sp(c).getBoolean("lock", false); }
    public static void putBool(Context c, String k, boolean v) { sp(c).edit().putBoolean(k, v).apply(); }

    public static Set<String> excluded(Context c) {
        return new HashSet<>(sp(c).getStringSet("excluded", new HashSet<>()));
    }

    public static void setExcluded(Context c, Set<String> s) {
        sp(c).edit().putStringSet("excluded", s).apply();
    }

    public static long lastCleanup(Context c) { return sp(c).getLong("lastCleanup", 0); }
    public static void setLastCleanup(Context c, long t) { sp(c).edit().putLong("lastCleanup", t).apply(); }
}
