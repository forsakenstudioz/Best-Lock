package dev.bestlock.notifall;

import android.Manifest;
import android.app.Activity;
import android.app.AppOpsManager;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The steps NotiFall needs on this phone, each with a check and a way to open the
 * right settings page. Phone makers add their own switches (autostart, lock screen
 * display…), so the list depends on the brand.
 */
public final class Setup {

    public static final int OK = 0, MISSING = 1, UNKNOWN = 2;

    public interface Check { int status(Context c); }
    public interface Opener { void open(Activity a); }

    public static final class Step {
        public final String title, help;
        public final boolean required;
        public final Check check;      // null: can't be checked, just a tip
        public final Opener opener;    // null: nothing to open
        Step(String title, String help, boolean required, Check check, Opener opener) {
            this.title = title; this.help = help; this.required = required;
            this.check = check; this.opener = opener;
        }
        public int status(Context c) {
            if (check == null) return UNKNOWN;
            try { return check.status(c); } catch (Throwable t) { return UNKNOWN; }
        }
    }

    // ---- brand ----

    public enum Brand { XIAOMI, SAMSUNG, OPPO, VIVO, HUAWEI, OTHER }

    public static Brand brand() {
        String m = (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(Locale.ROOT);
        if (m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")) return Brand.XIAOMI;
        if (m.contains("samsung")) return Brand.SAMSUNG;
        if (m.contains("oppo") || m.contains("realme") || m.contains("oneplus")) return Brand.OPPO;
        if (m.contains("vivo") || m.contains("iqoo")) return Brand.VIVO;
        if (m.contains("huawei") || m.contains("honor")) return Brand.HUAWEI;
        return Brand.OTHER;
    }

    // ---- the steps ----

    public static List<Step> steps() {
        List<Step> s = new ArrayList<>();
        Brand b = brand();

        s.add(new Step("Notification access",
                "Lets NotiFall know when a notification arrives and from which app. It never reads the message.",
                true,
                c -> {
                    String v = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
                    return v != null && v.contains(new ComponentName(c, NotiListener.class).flattenToString()) ? OK : MISSING;
                },
                a -> a.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));

        s.add(new Step("Notifications allowed",
                "NotiFall opens its effect with a silent notification of its own, removed straight away.",
                true,
                c -> c.getSystemService(NotificationManager.class).areNotificationsEnabled() ? OK : MISSING,
                a -> {
                    if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED
                            && !a.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                        a.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
                    } else {
                        a.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName()));
                    }
                }));

        if (Build.VERSION.SDK_INT >= 34) {
            s.add(new Step("Full-screen notifications",
                    "Lets the effect appear over the lock screen, the way alarm and call screens do.",
                    true,
                    c -> c.getSystemService(NotificationManager.class).canUseFullScreenIntent() ? OK : MISSING,
                    a -> open(a, new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkgUri(a)))));
        }

        String batteryHelp;
        switch (b) {
            case XIAOMI:  batteryHelp = "Tap, then Battery saver (or Power → Battery saver) → No restrictions."; break;
            case SAMSUNG: batteryHelp = "Tap, then Battery → Unrestricted."; break;
            default:      batteryHelp = "Tap, find NotiFall and choose Don't optimise / Unrestricted.";
        }
        s.add(new Step("No battery restrictions",
                "Otherwise the phone pauses NotiFall in the background and the effect comes late or not at all. "
                        + batteryHelp,
                true,
                c -> c.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(c.getPackageName()) ? OK : MISSING,
                a -> {
                    if (b == Brand.XIAOMI || b == Brand.SAMSUNG) appDetails(a);
                    else open(a, new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                }));

        switch (b) {
            case XIAOMI:
                s.add(new Step("Autostart",
                        "Without it, HyperOS/MIUI won't restart NotiFall after closing it. Tap, find NotiFall and switch it on.",
                        true,
                        c -> miuiOp(c, 10008),
                        a -> open(a, component("com.miui.securitycenter",
                                "com.miui.permcenter.autostart.AutoStartManagementActivity"))));
                s.add(new Step("Show on Lock screen",
                        "Xiaomi's own switch for drawing over the lock screen. Tap → Show on Lock screen → Allow.",
                        true,
                        c -> miuiOp(c, 10020),
                        Setup::miuiOtherPermissions));
                s.add(new Step("Lock NotiFall in Recents",
                        "Open Recents, long-press NotiFall's card and tap the lock, so clearing Recents doesn't stop it.",
                        false, null, null));
                s.add(new Step("Don't wake the screen for notifications",
                        "Recommended. Otherwise the phone shows the normal lock screen for a moment before the effect. "
                                + "Settings → Lock screen → turn off \"Wake lock screen when receiving notifications\". "
                                + "NotiFall then wakes the screen itself.",
                        false,
                        c -> {
                            int v = Settings.System.getInt(c.getContentResolver(), "wakeup_for_keyguard_notification", -1);
                            return v == 0 ? OK : v == 1 ? MISSING : UNKNOWN;
                        },
                        a -> open(a, component("com.android.settings",
                                        "com.android.settings.Settings$LockScreenSettingsActivity"),
                                new Intent(Settings.ACTION_SECURITY_SETTINGS),
                                new Intent(Settings.ACTION_SETTINGS))));
                break;
            case OPPO:
                s.add(new Step("Auto launch",
                        "Lets NotiFall restart in the background. Tap, find NotiFall and allow Auto launch.",
                        true, null,
                        a -> open(a,
                                component("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                                component("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                                component("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                                details(a))));
                break;
            case VIVO:
                s.add(new Step("Background start and lock screen display",
                        "Tap, then allow NotiFall to run in the background and to display on the lock screen.",
                        true, null,
                        a -> open(a,
                                component("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                                component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                                details(a))));
                break;
            case HUAWEI:
                s.add(new Step("App launch: manage manually",
                        "Tap, find NotiFall, turn off \"Manage automatically\" and allow all three options.",
                        true, null,
                        a -> open(a,
                                component("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                                component("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
                                details(a))));
                break;
            default:
                break;
        }

        s.add(new Step("Display over other apps",
                "Optional: only needed for the effect while the phone is unlocked.",
                false,
                c -> Settings.canDrawOverlays(c) ? OK : MISSING,
                a -> open(a, new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri(a)))));
        return s;
    }

    /** Required steps that are known to be missing. Unknown ones don't count. */
    public static int missingRequired(Context c) {
        int n = 0;
        for (Step st : steps()) if (st.required && st.status(c) == MISSING) n++;
        return n;
    }

    // ---- helpers ----

    /** Xiaomi's own permission switches are app ops with private numbers. */
    private static int miuiOp(Context c, int op) {
        try {
            AppOpsManager ao = c.getSystemService(AppOpsManager.class);
            Method m = AppOpsManager.class.getMethod("checkOpNoThrow", int.class, int.class, String.class);
            int mode = (Integer) m.invoke(ao, op, Process.myUid(), c.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED ? OK : MISSING;
        } catch (Throwable t) {
            return UNKNOWN;
        }
    }

    private static void miuiOtherPermissions(Activity a) {
        Intent editor = new Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", a.getPackageName());
        open(a,
                new Intent(editor).setClassName("com.miui.securitycenter",
                        "com.miui.permcenter.permissions.PermissionsEditorActivity"),
                new Intent(editor).setClassName("com.miui.securitycenter",
                        "com.miui.permcenter.permissions.AppPermissionsEditorActivity"),
                details(a));
    }

    private static Uri pkgUri(Context c) { return Uri.parse("package:" + c.getPackageName()); }

    private static Intent details(Context c) {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri(c));
    }

    private static void appDetails(Activity a) { open(a, details(a)); }

    private static Intent component(String pkg, String cls) {
        return new Intent().setComponent(new ComponentName(pkg, cls));
    }

    /** Opens the first of these pages the phone has and lets us open; else the app's info page. */
    private static void open(Activity a, Intent... candidates) {
        for (Intent i : candidates) {
            try {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                a.startActivity(i);
                return;
            } catch (Exception ignored) {
                // not on this phone, or not exported: try the next one
            }
        }
        try { a.startActivity(details(a)); } catch (Exception ignored) { }
    }

    private Setup() { }
}
