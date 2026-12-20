package dev.bestlock.soundpick;

import android.app.Activity;
import android.app.AppOpsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Some brands block apps from starting in the background (after a restart) unless the user allows
 * it in the brand's own settings. Without that, SoundPick can't restart its helper by itself.
 */
final class Background {

    enum Brand { XIAOMI, OPPO, VIVO, HUAWEI, OTHER }

    static Brand brand() {
        String m = (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(Locale.ROOT);
        if (m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")) return Brand.XIAOMI;
        if (m.contains("oppo") || m.contains("realme") || m.contains("oneplus")) return Brand.OPPO;
        if (m.contains("vivo") || m.contains("iqoo")) return Brand.VIVO;
        if (m.contains("huawei") || m.contains("honor")) return Brand.HUAWEI;
        return Brand.OTHER;
    }

    /** The brand has such a switch. */
    static boolean hasSwitch() {
        return brand() != Brand.OTHER;
    }

    /** true / false when we can tell (Xiaomi), null when we can't. */
    static Boolean allowed(Context c) {
        if (brand() != Brand.XIAOMI) return null;
        try {
            AppOpsManager ao = c.getSystemService(AppOpsManager.class);
            Method m = AppOpsManager.class.getMethod("checkOpNoThrow", int.class, int.class, String.class);
            return (Integer) m.invoke(ao, 10008 /* Xiaomi autostart */, Process.myUid(), c.getPackageName())
                    == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return null;
        }
    }

    static String name() {
        switch (brand()) {
            case XIAOMI: return "Autostart";
            case OPPO: return "Auto launch";
            case VIVO: return "Background start";
            case HUAWEI: return "App launch";
            default: return "Background start";
        }
    }

    static String help() {
        switch (brand()) {
            case XIAOMI: return "Tap, find SoundPick and switch Autostart on.";
            case OPPO: return "Tap, find SoundPick and allow Auto launch.";
            case VIVO: return "Tap and allow SoundPick to start in the background.";
            case HUAWEI: return "Tap, find SoundPick, turn off \"Manage automatically\" and allow all three options.";
            default: return "";
        }
    }

    static void open(Activity a) {
        switch (brand()) {
            case XIAOMI:
                open(a, component("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"));
                break;
            case OPPO:
                open(a, component("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                        component("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                        component("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"));
                break;
            case VIVO:
                open(a, component("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                        component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"));
                break;
            case HUAWEI:
                open(a, component("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                        component("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"));
                break;
            default:
                open(a);
        }
    }

    private static Intent component(String pkg, String cls) {
        return new Intent().setComponent(new ComponentName(pkg, cls));
    }

    /** The first page this phone has; else SoundPick's app info. */
    private static void open(Activity a, Intent... candidates) {
        for (Intent i : candidates) {
            try {
                a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + a.getPackageName())));
        } catch (Exception ignored) {
        }
    }

    private Background() {
    }
}
