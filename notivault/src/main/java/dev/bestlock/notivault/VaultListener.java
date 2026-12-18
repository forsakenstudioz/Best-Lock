package dev.bestlock.notivault;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.Person;
import android.content.ComponentName;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Set;

/**
 * Saves every notification to the vault. For chat apps (MessagingStyle, e.g.
 * WhatsApp) each message is stored separately, so messages survive even if
 * the sender deletes them or the notification is cleared.
 */
public class VaultListener extends NotificationListenerService {

    private static final SimpleDateFormat DAY = new SimpleDateFormat("yyyyMMdd", Locale.US);

    /** True while Android has us connected (same process as the UI). */
    public static volatile boolean connected;

    @Override
    public void onListenerConnected() {
        connected = true;
        DiagLog.i("listening for notifications");
        // Save whatever is already in the shade when we (re)connect
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) for (StatusBarNotification sbn : active) save(sbn);
        } catch (Exception e) {
            DiagLog.e("couldn't save the notifications already showing", e);
        }
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
        DiagLog.i("listener disconnected, asking to reconnect");
        requestRebind(new ComponentName(this, VaultListener.class));
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try { save(sbn); } catch (Exception e) {
            // Package name only: the log must never hold message content
            DiagLog.e("couldn't save a notification from " + sbn.getPackageName(), e);
        }
    }

    private void save(StatusBarNotification sbn) {
        String pkg = sbn.getPackageName();
        if (pkg.equals(getPackageName()) || pkg.equals("android") || pkg.equals("com.android.systemui")) return;
        // NotiFall's own trigger for its lock screen effect: removed straight away, nothing to keep.
        if (pkg.equals("dev.bestlock.notifall")) return;
        Set<String> excluded = VaultPrefs.excluded(this);
        if (excluded.contains(pkg)) return;

        Notification n = sbn.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;     // the children carry the content
        if ((sbn.isOngoing() || !sbn.isClearable()) && !VaultPrefs.saveOngoing(this)) return;
        if (!VaultPrefs.saveSilent(this)) {
            Ranking r = new Ranking();
            if (getCurrentRanking() != null && getCurrentRanking().getRanking(sbn.getKey(), r)
                    && r.getImportance() < NotificationManager.IMPORTANCE_DEFAULT) return;
        }

        Bundle x = n.extras;
        String app = label(pkg, x);
        boolean any = false;

        Parcelable[] msgs = x.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (msgs != null && msgs.length > 0) {
            CharSequence convo = x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
            if (convo == null) convo = x.getCharSequence(Notification.EXTRA_TITLE);
            for (Parcelable p : msgs) {
                if (!(p instanceof Bundle)) continue;
                Bundle m = (Bundle) p;
                CharSequence text = m.getCharSequence("text");
                if (text == null || text.length() == 0) continue;
                long time = m.getLong("time", sbn.getPostTime());
                String sender = senderName(m);
                VaultDb.Entry e = new VaultDb.Entry();
                e.pkg = pkg;
                e.app = app;
                e.title = sender != null ? sender : str(convo);
                e.sub = (convo != null && !str(convo).equals(e.title)) ? str(convo) : null;
                e.text = text.toString();
                e.time = time;
                any |= VaultDb.get(this).insert(e,
                        pkg + "|m|" + e.sub + "|" + e.title + "|" + e.text + "|" + time);
            }
        } else {
            CharSequence title = x.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = x.getCharSequence(Notification.EXTRA_BIG_TEXT);
            if (text == null || text.length() == 0) text = x.getCharSequence(Notification.EXTRA_TEXT);
            CharSequence[] lines = x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);   // inbox style
            if ((text == null || text.length() == 0) && lines != null) text = String.join("\n", lines);
            if ((title == null || title.length() == 0) && (text == null || text.length() == 0)) return;
            CharSequence sub = x.getCharSequence(Notification.EXTRA_SUB_TEXT);

            VaultDb.Entry e = new VaultDb.Entry();
            e.pkg = pkg;
            e.app = app;
            e.title = str(title);
            e.text = str(text);
            e.sub = str(sub);
            e.time = sbn.getPostTime();
            // Same notification updated with the same content on the same day = duplicate
            String day = DAY.format(new Date(e.time));
            any = VaultDb.get(this).insert(e,
                    pkg + "|n|" + sbn.getKey() + "|" + e.title + "|" + e.text + "|" + day);
        }

        if (any) {
            DiagLog.i("saved from " + pkg + (msgs != null && msgs.length > 0 ? " (chat, " + msgs.length + " in notification)" : ""));
            cleanupIfDue();
            VaultDb.changed();
        }
    }

    private void cleanupIfDue() {
        long now = System.currentTimeMillis();
        if (now - VaultPrefs.lastCleanup(this) < 60 * 60 * 1000L) return;
        VaultPrefs.setLastCleanup(this, now);
        int days = VaultPrefs.keepDays(this);
        if (days > 0) VaultDb.get(this).deleteOlderThan(now - days * 24L * 60 * 60 * 1000);
    }

    private static String senderName(Bundle m) {
        Object person = m.get("sender_person");
        if (person instanceof Person && ((Person) person).getName() != null) {
            return ((Person) person).getName().toString();
        }
        CharSequence s = m.getCharSequence("sender");
        return s == null ? null : s.toString();
    }

    private String label(String pkg, Bundle x) {
        PackageManager pm = getPackageManager();
        try { return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString(); }
        catch (Exception ignored) { }
        try {
            // Notification.EXTRA_BUILDER_APPLICATION_INFO (hidden constant)
            ApplicationInfo info = x.getParcelable("android.appInfo", ApplicationInfo.class);
            if (info != null) return pm.getApplicationLabel(info).toString();
        } catch (Exception ignored) { }
        return pkg;
    }

    private static String str(CharSequence s) {
        return s == null ? null : s.toString();
    }
}
