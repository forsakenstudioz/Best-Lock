package dev.iconrain;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.pm.ApplicationInfo;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.HashMap;
import java.util.Map;

/** Starts the icon effect when a real (alerting) notification arrives. */
public class NotiListener extends NotificationListenerService {

    private static final long SAME_APP_COOLDOWN_MS = 2500;
    private final Map<String, Long> lastRain = new HashMap<>();

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        String pkg = sbn.getPackageName();
        if (pkg.equals(getPackageName())) return;
        if (sbn.isOngoing() || !sbn.isClearable()) return;      // music, downloads, etc.

        Notification n = sbn.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

        // Notification.EXTRA_BUILDER_APPLICATION_INFO (hidden constant): the posting app's info,
        // lets us load its icon even if the package isn't otherwise visible to us.
        ApplicationInfo info = null;
        try { info = n.extras.getParcelable("android.appInfo", ApplicationInfo.class); }
        catch (Exception ignored) { }
        String name = Icons.label(this, pkg, info);

        // Skip silent notifications and ones blocked by Do Not Disturb
        Ranking r = new Ranking();
        if (getCurrentRanking() != null && getCurrentRanking().getRanking(sbn.getKey(), r)) {
            if (r.getImportance() < NotificationManager.IMPORTANCE_DEFAULT) return;   // silent: not logged
            if (!r.matchesInterruptionFilter()) { EventLog.add(name, "skipped: Do Not Disturb"); return; }
        }
        Prefs.markSeen(this, pkg);

        Prefs p = Prefs.forApp(this, pkg);
        if (p.appMode == Prefs.APPS_SELECTED && !Prefs.selected(this).contains(pkg)) {
            EventLog.add(name, "skipped: app not chosen"); return;
        }
        if (p.inQuietHours()) { EventLog.add(name, "skipped: quiet hours"); return; }
        if (p.onlyLocked) {
            KeyguardManager km = getSystemService(KeyguardManager.class);
            if (km == null || !km.isKeyguardLocked()) { EventLog.add(name, "skipped: phone unlocked"); return; }
        }

        long now = SystemClock.uptimeMillis();
        Long last = lastRain.get(pkg);
        if (last != null && now - last < SAME_APP_COOLDOWN_MS) return;
        lastRain.put(pkg, now);

        RainService svc = RainService.get();
        if (svc == null) { EventLog.add(name, "skipped: accessibility switch is off"); return; }
        Icons.Art art = Icons.forPackage(this, pkg, info, n.color);
        if (art == null) { EventLog.add(name, "skipped: couldn't load icon"); return; }
        svc.rain(art, p, name);
    }
}
