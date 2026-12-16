package dev.bestlock.notifall;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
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
    public void onListenerConnected() {
        EventLog.add(this, "NotiFall", "listening for notifications");
    }

    @Override
    public void onListenerDisconnected() {
        EventLog.add(this, "NotiFall", "listener disconnected, asking to reconnect");
        requestRebind(new ComponentName(this, NotiListener.class));
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        String pkg = sbn.getPackageName();
        if (pkg.equals(getPackageName())) return;
        // Android's own housekeeping notifications (USB, charging…): not worth logging
        if (pkg.equals("android") || pkg.equals("com.android.systemui")) return;

        Notification n = sbn.getNotification();
        // Notification.EXTRA_BUILDER_APPLICATION_INFO (hidden constant): the posting app's info,
        // lets us load its icon even if the package isn't otherwise visible to us.
        ApplicationInfo info = null;
        try { info = n.extras.getParcelable("android.appInfo", ApplicationInfo.class); }
        catch (Exception ignored) { }
        String name = Icons.label(this, pkg, info);

        if (sbn.isOngoing() || !sbn.isClearable()) { EventLog.add(this, name, "skipped: ongoing (music, download…)"); return; }
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) { EventLog.add(this, name, "skipped: group summary (the message itself is separate)"); return; }

        Ranking r = new Ranking();
        if (getCurrentRanking() != null && getCurrentRanking().getRanking(sbn.getKey(), r)) {
            if (r.getImportance() < NotificationManager.IMPORTANCE_DEFAULT) {
                EventLog.add(this, name, "skipped: silent notification (importance " + r.getImportance() + ")"); return;
            }
            if (!r.matchesInterruptionFilter()) { EventLog.add(this, name, "skipped: Do Not Disturb"); return; }
        }
        Prefs.markSeen(this, pkg);

        Prefs p = Prefs.forApp(this, pkg);
        if (p.appMode == Prefs.APPS_SELECTED && !Prefs.selected(this).contains(pkg)) {
            EventLog.add(this, name, "skipped: app not chosen"); return;
        }
        if (p.inQuietHours()) { EventLog.add(this, name, "skipped: quiet hours"); return; }
        if (p.onlyLocked) {
            KeyguardManager km = getSystemService(KeyguardManager.class);
            if (km == null || !km.isKeyguardLocked()) { EventLog.add(this, name, "skipped: phone unlocked"); return; }
        }

        long now = SystemClock.uptimeMillis();
        Long last = lastRain.get(pkg);
        if (last != null && now - last < SAME_APP_COOLDOWN_MS) { EventLog.add(this, name, "skipped: just rained for this app"); return; }
        lastRain.put(pkg, now);

        RainService svc = RainService.get();
        if (svc == null) { EventLog.add(this, name, "skipped: accessibility switch is off"); return; }
        Icons.Art art = Icons.forPackage(this, pkg, info, n.color);
        if (art == null) { EventLog.add(this, name, "skipped: couldn't load icon"); return; }
        svc.rain(art, p, name);
    }
}
