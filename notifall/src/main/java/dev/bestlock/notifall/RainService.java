package dev.bestlock.notifall;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.hardware.display.DisplayManager;
import android.os.SystemClock;
import android.view.Display;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

/**
 * Accessibility service used only for its overlay window type, which Android
 * draws above the lock screen. It ignores all accessibility events.
 *
 * Screen on  -> transparent layer, icons fall over the lock screen.
 * Screen off -> (dark mode) black layer so only the icons glow on the AMOLED panel,
 *               then the screen is switched off again when the rain ends.
 */
public class RainService extends AccessibilityService {

    private static volatile RainService instance;

    public static RainService get() { return instance; }

    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private PowerManager pm;
    private RainView view;
    private boolean darkSession;          // we woke the screen in dark mode
    private PowerManager.WakeLock wakeLock;

    // When the display last switched on. HyperOS can wake the screen for a
    // notification just before we hear about it; this lets us tell that apart
    // from the user looking at the phone.
    private long screenOnAt;
    private int lastDisplayState = Display.STATE_UNKNOWN;
    private DisplayManager dm;
    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) {
            if (id != Display.DEFAULT_DISPLAY) return;
            Display d = dm.getDisplay(id);
            int s = d == null ? Display.STATE_UNKNOWN : d.getState();
            if (s == Display.STATE_ON && lastDisplayState != Display.STATE_ON) {
                screenOnAt = SystemClock.uptimeMillis();
            }
            lastDisplayState = s;
        }
    };

    @Override
    protected void onServiceConnected() {
        wm = getSystemService(WindowManager.class);
        pm = getSystemService(PowerManager.class);
        dm = getSystemService(DisplayManager.class);
        Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
        if (d != null) lastDisplayState = d.getState();
        dm.registerDisplayListener(displayListener, main);
        instance = this;
        DiagLog.i("accessibility service connected");
    }

    /** Screen just came on by itself (not by the user) while the phone is locked. */
    private boolean justWokenForNotification() {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        return km != null && km.isKeyguardLocked()
                && SystemClock.uptimeMillis() - screenOnAt < 2500;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }

    @Override
    public void onDestroy() {
        DiagLog.i("accessibility service stopped");
        instance = null;
        if (dm != null) dm.unregisterDisplayListener(displayListener);
        removeOverlay();
        releaseWake();
        super.onDestroy();
    }

    /** Safe to call from any thread. name is only used for the event log. */
    public void rain(Icons.Art art, Prefs p, String name) {
        if (art == null) return;
        main.post(() -> {
            boolean screenOff = pm != null && !pm.isInteractive();
            // HyperOS may already be waking the screen for this notification:
            // "interactive" is true but the display hasn't actually lit yet (or
            // only just did). Treat that as screen-off.
            boolean systemWoke = !screenOff && view == null && p.offMode != Prefs.OFF_WAKE
                    && (displayNotOnYet() || justWokenForNotification());
            if (systemWoke) screenOff = true;
            if (!screenOff) {
                if (view == null && !showOverlay(false)) { EventLog.add(this, name, "failed: couldn't draw"); return; }
                view.addBurst(art, p);
                EventLog.add(this, name, Prefs.STYLE_NAMES[p.style] + " over lock screen");
                return;
            }
            if (p.offMode == Prefs.OFF_NONE) { EventLog.add(this, name, "skipped: screen off"); return; }
            final boolean woke = systemWoke;
            if (view != null) {                      // already raining: just add to it
                view.addBurst(art, p);
                EventLog.add(this, name, "added to current rain");
                return;
            }
            boolean dark = p.offMode == Prefs.OFF_DARK;
            // Put the (black) layer up first, so the lock screen never flashes
            // while we check the sensors / wake the screen.
            if (!showOverlay(dark)) { EventLog.add(this, name, "failed: couldn't draw"); return; }
            darkSession = dark;
            if (p.pocketCheck) {
                PocketCheck.run(this, (covered, why) -> {
                    if (covered) {
                        EventLog.add(this, name, why);
                        darkSession = false;
                        removeOverlay();
                        if (woke) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);   // screen back off
                    } else {
                        startScreenOff(art, p, name);
                    }
                });
            } else {
                startScreenOff(art, p, name);
            }
        });
    }

    private boolean displayNotOnYet() {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km == null || !km.isKeyguardLocked()) return false;
        Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
        return d != null && d.getState() != Display.STATE_ON;
    }

    private void startScreenOff(Icons.Art art, Prefs p, String name) {
        if (view == null) return;          // tapped away meanwhile
        boolean dark = p.offMode == Prefs.OFF_DARK;
        wake();
        main.postDelayed(() -> { if (view != null) view.addBurst(art, p); }, 250);
        EventLog.add(this, name, Prefs.STYLE_NAMES[p.style] + (dark ? " (dark)" : " (woke screen)"));
    }

    private boolean showOverlay(boolean dark) {
        view = new RainView(this, dark, this::onRainFinished);
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        if (!dark) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                flags,
                dark ? PixelFormat.OPAQUE : PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setFitInsetsTypes(0);
        lp.setTitle("NotiFall");
        if (dark) {
            // Tap during a dark rain: stop it and show the normal lock screen.
            view.setOnTouchListener((v, e) -> {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    darkSession = false;
                    removeOverlay();
                    releaseWake();
                }
                return true;
            });
        }
        try {
            wm.addView(view, lp);
            return true;
        } catch (Exception e) {
            DiagLog.e("couldn't add the rain layer (dark=" + dark + ")", e);
            view = null;
            return false;
        }
    }

    private void onRainFinished() {
        removeOverlay();
        releaseWake();
        if (darkSession) {
            darkSession = false;
            // Locks the phone and switches the screen back off.
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        }
    }

    private void removeOverlay() {
        if (view != null) {
            try { wm.removeViewImmediate(view); } catch (Exception ignored) { }
            view = null;
        }
    }

    @SuppressWarnings("deprecation")
    private void wake() {
        if (pm == null || pm.isInteractive()) return;
        try {
            releaseWake();
            wakeLock = pm.newWakeLock(
                    PowerManager.SCREEN_DIM_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "notifall:wake");
            wakeLock.acquire(15000);
        } catch (Exception ignored) { }
    }

    private void releaseWake() {
        if (wakeLock != null) {
            try { if (wakeLock.isHeld()) wakeLock.release(); } catch (Exception ignored) { }
            wakeLock = null;
        }
    }
}
