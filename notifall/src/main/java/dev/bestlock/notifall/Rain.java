package dev.bestlock.notifall;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Decides where each rain is drawn. No accessibility service is used, so payment
 * apps (Google Pay, PhonePe…) have nothing to object to.
 *
 * Phone locked or screen off -> {@link RainActivity}, opened by a full-screen
 *   notification (the way alarm and call screens open over the lock screen).
 * Phone unlocked             -> a see-through "display over other apps" layer.
 */
public final class Rain {

    static final String CHANNEL = "rain";
    private static final int NOTIF_ID = 1;

    private static final Handler main = new Handler(Looper.getMainLooper());

    static final class Burst {
        final Icons.Art art; final Prefs prefs;
        Burst(Icons.Art a, Prefs p) { art = a; prefs = p; }
    }

    // Bursts waiting for RainActivity to open, and how it should look.
    static final List<Burst> pending = new ArrayList<>();
    static boolean pendingDark;
    static RainActivity activity;          // set while it's on screen
    private static long openingSince;      // waiting for RainActivity to appear
    private static boolean coveredBeforeOpen;  // pocket check said "covered" before it appeared
    private static String openingName;

    private static RainView overlay;       // unlocked: overlay layer
    private static WindowManager overlayWm;

    // When the display last switched on. HyperOS can wake the screen for a
    // notification just before we hear about it; this tells that apart from the
    // user looking at the phone.
    private static DisplayManager dm;
    private static long screenOnAt;
    private static int lastDisplayState = Display.STATE_UNKNOWN;
    // Same from the screen on/off broadcasts: with always-on display the display
    // state can stay "on" while dozing, so the display state alone isn't enough.
    private static long screenOnBroadcastAt, screenOffBroadcastAt;

    /** Called once from App. */
    static void init(Context app) {
        dm = app.getSystemService(DisplayManager.class);
        Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
        if (d != null) lastDisplayState = d.getState();
        dm.registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int id) { }
            @Override public void onDisplayRemoved(int id) { }
            @Override public void onDisplayChanged(int id) {
                if (id != Display.DEFAULT_DISPLAY) return;
                Display dd = dm.getDisplay(id);
                int s = dd == null ? Display.STATE_UNKNOWN : dd.getState();
                if (s == Display.STATE_ON && lastDisplayState != Display.STATE_ON) {
                    screenOnAt = SystemClock.uptimeMillis();
                }
                lastDisplayState = s;
            }
        }, main);
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (Intent.ACTION_SCREEN_ON.equals(i.getAction())) screenOnBroadcastAt = SystemClock.uptimeMillis();
                else screenOffBroadcastAt = SystemClock.uptimeMillis();
            }
        }, f);
        channel(app);
    }

    /** Safe from any thread. name is only used for the event log; postedAt is wall-clock time. */
    public static void start(Context c, Icons.Art art, Prefs p, String name, long postedAt) {
        if (art == null) return;
        Context app = c.getApplicationContext();
        main.post(() -> run(app, art, p, name, null, System.currentTimeMillis() - postedAt));
    }

    /**
     * The settings screen's test. With the app open, the effect screen can be opened
     * directly, so the unlocked test works without "display over other apps".
     */
    public static void test(Activity a, Icons.Art art, Prefs p) {
        if (art == null) return;
        main.post(() -> run(a.getApplicationContext(), art, p, "Test", a, 0));
    }

    private static void run(Context c, Icons.Art art, Prefs p, String name, Activity foreground, long ageMs) {
        PowerManager pm = c.getSystemService(PowerManager.class);
        KeyguardManager km = c.getSystemService(KeyguardManager.class);

        // Already raining: just add to it.
        if (activity != null) {
            EventLog.add(c, name, activity.add(art, p) ? "added to current rain" : "skipped: phone covered or face down");
            return;
        }
        if (overlay != null) { overlay.addBurst(art, p); EventLog.add(c, name, "added to current rain"); return; }
        if (openingSince != 0 && SystemClock.uptimeMillis() - openingSince < 3000) {
            pending.add(new Burst(art, p));
            EventLog.add(c, name, "added to current rain");
            return;
        }

        boolean locked = km != null && km.isKeyguardLocked();
        boolean screenOff = pm != null && !pm.isInteractive();
        // HyperOS may already be waking the screen for this notification:
        // treat that as screen-off, so dark mode still applies.
        long now = SystemClock.uptimeMillis();
        boolean systemWoke = !screenOff && locked && p.offMode != Prefs.OFF_WAKE
                && (displayNotOnYet()
                    || now - screenOnAt < 2500
                    || now - screenOnBroadcastAt < 2500
                    || screenOffBroadcastAt > screenOnBroadcastAt);   // waking, "screen on" not sent yet
        // Woken by hand around or after the time the notification was posted (we can hear of
        // it seconds late): they are already looking at the lock screen, so there is nothing
        // to announce, and the effect would only cover what they just asked for.
        long wokeAt = Math.max(screenOnAt, screenOnBroadcastAt);
        if (!screenOff && locked && !systemMayWake(c)
                && (systemWoke || wokeAt > now - Math.max(0, ageMs) - 2500)) {
            EventLog.add(c, name, "skipped: you had just woken the phone");
            return;
        }
        if (systemWoke) screenOff = true;

        if (!screenOff && !locked) {
            if (Settings.canDrawOverlays(c)) { showOverlay(c, art, p, name); return; }
            if (foreground != null && !foreground.isFinishing()) {
                pending.clear();
                pending.add(new Burst(art, p));
                pendingDark = false;
                openingSince = SystemClock.uptimeMillis();
                openingName = name;
                foreground.startActivity(new Intent(c, RainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
                EventLog.add(c, name, Prefs.STYLE_NAMES[p.style] + " (test)");
                return;
            }
            EventLog.add(c, name, "failed: \"display over other apps\" is off (needed while unlocked)");
            return;
        }
        if (!screenOff) { open(c, art, p, name, false, false, " over lock screen"); return; }

        if (p.offMode == Prefs.OFF_NONE) { EventLog.add(c, name, "skipped: screen off"); return; }
        boolean dark = p.offMode == Prefs.OFF_DARK;
        String how = dark ? " (dark)" : " (woke screen)";
        if (dark && p.pocketCheck) {
            // Dark: open at once (black, nothing to see) and check the sensors meanwhile,
            // so the effect isn't half a second behind the system's own lock screen.
            open(c, art, p, name, true, true, how);
            PocketCheck.run(c, (covered, why) -> {
                if (!covered) return;
                EventLog.add(c, name, why);
                if (activity != null) activity.pocketed();
                else coveredBeforeOpen = true;
            });
        } else if (p.pocketCheck) {
            // Lighting up the lock screen: check the sensors first.
            PocketCheck.run(c, (covered, why) -> {
                if (covered) EventLog.add(c, name, why);
                else open(c, art, p, name, dark, true, how);
            });
        } else {
            open(c, art, p, name, dark, true, how);
        }
    }

    /**
     * HyperOS can light the lock screen for a notification by itself. Only when its setting
     * for that is known to be off is a fresh wake certainly the person's own doing.
     */
    private static boolean systemMayWake(Context c) {
        try {
            return Settings.System.getInt(c.getContentResolver(), "wakeup_for_keyguard_notification", 1) != 0;
        } catch (Exception e) {
            return true;
        }
    }

    private static boolean displayNotOnYet() {
        if (dm == null) return false;
        Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
        return d != null && d.getState() != Display.STATE_ON;
    }

    // ---- locked: RainActivity via a full-screen notification ----

    private static void open(Context c, Icons.Art art, Prefs p, String name, boolean dark,
                             boolean fromOff, String how) {
        if (fromOff && !systemMayWake(c) && c.getSystemService(PowerManager.class).isInteractive()) {
            EventLog.add(c, name, "skipped: you had just woken the phone");   // during the pocket check
            return;
        }
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (!nm.areNotificationsEnabled()) {
            EventLog.add(c, name, "failed: NotiFall's notifications are off"); return;
        }
        if (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) {
            EventLog.add(c, name, "failed: full-screen notifications permission is off"); return;
        }
        pending.clear();
        pending.add(new Burst(art, p));
        pendingDark = dark;
        coveredBeforeOpen = false;
        openingSince = SystemClock.uptimeMillis();
        openingName = name;

        Intent i = new Intent(c, RainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        PendingIntent pi = PendingIntent.getActivity(c, 0, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_fg)
                .setContentTitle("NotiFall")
                .setContentText(name)
                .setCategory(Notification.CATEGORY_ALARM)
                .setFullScreenIntent(pi, true)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setTimeoutAfter(5000)
                .build();
        nm.notify(NOTIF_ID, n);
        EventLog.add(c, name, Prefs.STYLE_NAMES[p.style] + how);

        // Didn't open? Say so in the log rather than failing silently.
        main.postDelayed(() -> {
            if (openingSince != 0 && SystemClock.uptimeMillis() - openingSince >= 3000) {
                EventLog.add(c, openingName, "failed: Android didn't open the effect screen");
                DiagLog.i("RainActivity didn't open within 3 s of the full-screen notification");
                openingSince = 0;
                pending.clear();
                nm.cancel(NOTIF_ID);
            }
        }, 3100);
    }

    /** RainActivity is up: stop waiting, take the bursts, remove the trigger notification. */
    static List<Burst> opened(RainActivity a) {
        activity = a;
        openingSince = 0;
        a.getSystemService(NotificationManager.class).cancel(NOTIF_ID);
        List<Burst> out = new ArrayList<>(pending);
        pending.clear();
        if (coveredBeforeOpen) {
            coveredBeforeOpen = false;
            a.pocketed();
            out.clear();
        }
        return out;
    }

    static void closed(RainActivity a) {
        if (activity == a) activity = null;
    }

    static void channel(Context c) {
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Lock screen effect",
                NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Opens the icon effect over the lock screen. Removed straight away, silent.");
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.enableLights(false);
        ch.setShowBadge(false);
        c.getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    // ---- unlocked: overlay ----

    private static void showOverlay(Context c, Icons.Art art, Prefs p, String name) {
        overlayWm = c.getSystemService(WindowManager.class);
        overlay = new RainView(c, false, Rain::removeOverlay);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setFitInsetsTypes(0);
        lp.alpha = 0.8f;   // Android passes touches through overlays only up to 0.8 opacity
        lp.setTitle("NotiFall");
        try {
            overlayWm.addView(overlay, lp);
        } catch (Exception e) {
            DiagLog.e("couldn't add the overlay", e);
            overlay = null;
            EventLog.add(c, name, "failed: couldn't draw");
            return;
        }
        overlay.addBurst(art, p);
        EventLog.add(c, name, Prefs.STYLE_NAMES[p.style] + " over the screen");
    }

    private static void removeOverlay() {
        if (overlay != null) {
            try { overlayWm.removeViewImmediate(overlay); } catch (Exception ignored) { }
            overlay = null;
        }
    }

    private Rain() { }
}
