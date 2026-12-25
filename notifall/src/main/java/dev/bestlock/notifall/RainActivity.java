package dev.bestlock.notifall;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import java.lang.reflect.Field;
import java.util.List;

/**
 * Full-screen effect shown over the lock screen (it doesn't unlock the phone).
 *
 * Normal: see-through, touches go to the lock screen underneath.
 * Dark:   pure black so only the icons light up the AMOLED panel. When the rain ends
 *         it stays black and asks for the shortest screen timeout, so the screen goes
 *         back off without the lock screen ever lighting up. Tap to see the lock screen
 *         (double tap if it stayed black because the phone was covered or face down).
 */
public class RainActivity extends Activity {

    private static final long HOLD_MAX_MS = 60_000;   // dark: give up waiting for screen-off

    private final Handler main = new Handler(Looper.getMainLooper());
    private RainView view;
    private boolean dark;
    private long resumedAt;
    private boolean covered;      // pocketed(): black, no icons
    private int taps;
    private final Runnable close = this::finish;
    private final Runnable tapsDone = this::onTapsDone;

    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { finish(); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        // No opening/closing zoom (HyperOS animates even with the theme's animation off):
        // the edge of the lock screen would show around it for a moment.
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0);
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0);
        } else {
            overridePendingTransition(0, 0);
        }
        dark = Rain.pendingDark;

        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        // No screenBrightness override in dark mode: it only applies once the window has
        // focus (~0.8 s after the screen wakes), so the rain went from bright to dim halfway.
        // The black background costs nothing on AMOLED anyway.
        if (!dark) {
            // Let touches fall through to the lock screen.
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        }
        getWindow().setAttributes(lp);

        view = new RainView(this, dark, this::onRainFinished);
        if (dark) {
            view.setOnTouchListener(this::onDarkTouch);
        }
        setContentView(view);
        // After setContentView: the window's views exist only from here on.
        getWindow().setDecorFitsSystemWindows(false);
        WindowInsetsController ic = getWindow().getInsetsController();
        if (ic != null && dark) {
            ic.hide(WindowInsets.Type.systemBars());
            ic.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
        registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));

        List<Rain.Burst> bursts = Rain.opened(this);
        // Nothing to show (opened too late): never sit here black.
        if (bursts.isEmpty() && !covered) { finish(); return; }
        for (Rain.Burst burst : bursts) add(burst.art, burst.prefs);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        for (Rain.Burst burst : Rain.opened(this)) add(burst.art, burst.prefs);
    }

    /**
     * Touches on the black screen. It looks like a switched-off phone, so people double tap
     * it. Closing on the first tap would drop the second one onto the lock screen, so wait
     * for the second tap (or for the double tap time to pass) before closing.
     */
    private boolean onDarkTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                main.removeCallbacks(tapsDone);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (++taps >= 2) finish();
                else main.postDelayed(tapsDone, ViewConfiguration.getDoubleTapTimeout());
                break;
        }
        return true;
    }

    /** Only one tap came. Covered: probably the pocket touching the screen, so ignore it. */
    private void onTapsDone() {
        taps = 0;
        if (!covered) finish();
    }

    /** False if nothing will be shown, because the phone is covered. */
    boolean add(Icons.Art art, Prefs p) {
        if (view == null) return false;
        // A new rain while waiting for the screen to go off: stop waiting.
        main.removeCallbacks(close);
        if (dark) setScreenTimeout(-1);
        // Give the screen a moment to light up, so the first icons aren't missed.
        main.postDelayed(() -> { if (view != null) view.addBurst(art, p); }, 50);
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumedAt = SystemClock.uptimeMillis();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Left (unlocked, another app came up…). Ignore a stop during the opening itself.
        if (resumedAt != 0 && SystemClock.uptimeMillis() - resumedAt > 800) finish();
    }

    /** In a pocket or face down: no icons, stay black and let the screen go off. */
    void pocketed() {
        if (view == null) return;
        main.removeCallbacksAndMessages(null);
        view = null;
        covered = true;
        taps = 0;
        View black = new View(this);
        black.setBackgroundColor(0xFF000000);
        black.setOnTouchListener(this::onDarkTouch);
        setContentView(black);
        shortenScreenTimeout();
        main.postDelayed(close, HOLD_MAX_MS);
    }

    private void onRainFinished() {
        if (!dark) { finish(); return; }
        // Stay black until the screen goes off by itself.
        shortenScreenTimeout();
        main.postDelayed(close, HOLD_MAX_MS);
    }

    /** Ask for the screen to turn off as soon as possible. Hidden field; fine if refused. */
    private void shortenScreenTimeout() {
        DiagLog.i("dark rain done, short screen timeout " + (setScreenTimeout(1000)
                ? "set" : "refused: waiting for the normal timeout"));
    }

    /** -1 = back to the normal timeout. */
    private boolean setScreenTimeout(long ms) {
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            Field f = WindowManager.LayoutParams.class.getField("userActivityTimeout");
            if (f.getLong(lp) == ms) return true;
            f.setLong(lp, ms);
            getWindow().setAttributes(lp);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        try { unregisterReceiver(screenOff); } catch (Exception ignored) { }
        view = null;
        Rain.closed(this);
        super.onDestroy();
    }
}
