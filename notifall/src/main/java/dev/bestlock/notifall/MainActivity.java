package dev.bestlock.notifall;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.app.TimePickerDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/** Settings screen: permissions, look and feel, rules, test buttons and a recent log. */
public class MainActivity extends Activity {

    private TextView notiStatus, postStatus, fullStatus, overlayStatus, logView, appsSummary;
    private Button quietFrom, quietTo;
    private LinearLayout root;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refreshLog = new Runnable() {
        @Override public void run() {
            logView.setText(EventLog.text(MainActivity.this));
            main.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        setContentView(scroll);

        TextView title = text("NotiFall", 26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(text("When a notification arrives, that app's icon rains across your lock screen.", 14));

        header("Permissions");
        notiStatus = text("", 15);
        root.addView(notiStatus);
        root.addView(button("Open notification access", v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));
        postStatus = text("", 15);
        root.addView(postStatus);
        root.addView(button("Allow notifications", v -> {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            } else {
                startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            }
        }));
        fullStatus = text("", 15);
        root.addView(fullStatus);
        root.addView(button("Open full-screen notifications setting", v -> {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                        Uri.parse("package:" + getPackageName())));
            }
        }));
        overlayStatus = text("", 15);
        root.addView(overlayStatus);
        root.addView(button("Open display over other apps", v ->
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())))));
        root.addView(text("No accessibility permission is used, so Google Pay, PhonePe and banking apps "
                + "work normally.", 13));

        Prefs p = Prefs.load(this);

        header("Style");
        radios(Prefs.STYLE_NAMES, p.style, i -> Prefs.putInt(this, "style", i));
        root.addView(text("Rain direction", 15));
        radios(new String[]{"Fall down", "Left to right"}, p.direction, i -> Prefs.putInt(this, "direction", i));

        header("Look");
        slider("Amount of icons", "amount", p.amount, 5, 80, "");
        slider("Icon size", "sizeDp", p.sizeDp, 20, 80, " dp");
        slider("Speed", "speed", p.speed, 1, 10, "");
        slider("Effect lasts", "durationSec", p.durationSec, 1, 10, " s");
        slider("Rotation", "rotation", p.rotation, 0, 180, "°");
        toggle("Glow in the app's colour", "glow", p.glow);
        toggle("Blur far-away icons (depth)", "blur", p.blur);

        header("Apps");
        appsSummary = text("", 14);
        root.addView(appsSummary);
        root.addView(button("Choose apps / per-app settings", v ->
                startActivity(new Intent(this, AppsActivity.class))));

        header("When");
        toggle("Only while the phone is locked", "onlyLocked", p.onlyLocked);
        root.addView(text("When the screen is off", 15));
        radios(new String[]{
                "Dark: only the icons glow, screen goes back off",
                "Light up the lock screen and rain over it",
                "Don't show anything"}, p.offMode, i -> Prefs.putInt(this, "offMode", i));
        toggle("Skip when in a pocket or face down", "pocketCheck", p.pocketCheck);

        toggle("Quiet hours (no effect)", "quiet", p.quiet);
        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        quietFrom = button("", v -> pickTime("quietStart", quietFrom, "From "));
        quietTo = button("", v -> pickTime("quietEnd", quietTo, "To "));
        quietFrom.setText("From " + hm(p.quietStart));
        quietTo.setText("To " + hm(p.quietEnd));
        times.addView(quietFrom, new LinearLayout.LayoutParams(0, -2, 1f));
        times.addView(quietTo, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(times);

        header("Try it");
        root.addView(button("Test now", v -> test()));
        root.addView(button("Test in 5 seconds (press power to turn screen off now)", v -> {
            Toast.makeText(this, "Turn the screen off…", Toast.LENGTH_SHORT).show();
            main.postDelayed(this::test, 5000);
        }));

        header("Recent notifications");
        logView = text("", 13);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        root.addView(logView);
        root.addView(button("Clear list", v -> { EventLog.clear(this); logView.setText(EventLog.text(this)); }));

        header("Something not working?");
        root.addView(text("Send a bug report to the developer. You'll see everything in it first. "
                + "It never includes message text.", 14));
        root.addView(button("Send bug report", v -> DiagLog.share(this, state())));
    }

    /** Permissions and settings for the bug report. No notification content. */
    private String state() {
        Prefs p = Prefs.load(this);
        return "Notification access: " + (notificationAccessOn() ? "on" : "OFF") + "\n"
                + "Notifications allowed: " + (postOn() ? "yes" : "NO") + "\n"
                + "Full-screen notifications: " + (fullScreenOn() ? "on" : "OFF") + "\n"
                + "Display over other apps: " + (Settings.canDrawOverlays(this) ? "on" : "off") + "\n"
                + "Settings: style=" + Prefs.STYLE_NAMES[p.style] + " direction=" + p.direction
                + " amount=" + p.amount + " size=" + p.sizeDp + " speed=" + p.speed
                + " lasts=" + p.durationSec + "s rotation=" + p.rotation + " glow=" + p.glow + " blur=" + p.blur + "\n"
                + "When: onlyLocked=" + p.onlyLocked + " screenOff=" + p.offMode + " pocketCheck=" + p.pocketCheck
                + " quiet=" + p.quiet + " (" + hm(p.quietStart) + "-" + hm(p.quietEnd) + ")\n"
                + "Apps: " + (p.appMode == Prefs.APPS_ALL ? "all" : Prefs.selected(this).size() + " chosen");
    }

    @Override
    protected void onResume() {
        super.onResume();
        notiStatus.setText((notificationAccessOn() ? "✅ " : "❌ ") + "Notification access");
        postStatus.setText((postOn() ? "✅ " : "❌ ") + "Notifications allowed (opens the effect, silent)");
        fullStatus.setText((fullScreenOn() ? "✅ " : "❌ ") + "Full-screen notifications (effect over the lock screen)");
        overlayStatus.setText((Settings.canDrawOverlays(this) ? "✅ " : "➖ ")
                + "Display over other apps (only for the effect while unlocked)");
        Prefs p = Prefs.load(this);
        appsSummary.setText(p.appMode == Prefs.APPS_ALL ? "Every app"
                : "Only " + Prefs.selected(this).size() + " chosen app(s)");
        main.post(refreshLog);
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacks(refreshLog);
    }

    private void test() {
        Rain.test(this, Icons.forPackage(this, getPackageName(), null, 0), Prefs.load(this));
    }

    private void pickTime(String key, Button btn, String prefix) {
        int m = Prefs.getInt(this, key, 0);
        new TimePickerDialog(this, (tp, h, min) -> {
            Prefs.putInt(this, key, h * 60 + min);
            btn.setText(prefix + hm(h * 60 + min));
        }, m / 60, m % 60, true).show();
    }

    private static String hm(int minutes) {
        return String.format(Locale.US, "%02d:%02d", minutes / 60, minutes % 60);
    }

    private boolean notificationAccessOn() {
        String s = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(new ComponentName(this, NotiListener.class).flattenToString());
    }

    private boolean postOn() {
        return getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    private boolean fullScreenOn() {
        return Build.VERSION.SDK_INT < 34
                || getSystemService(NotificationManager.class).canUseFullScreenIntent();
    }

    // ---- small UI helpers ----

    private interface IntChoice { void chosen(int i); }

    private void radios(String[] labels, int checked, IntChoice onChoose) {
        RadioGroup g = new RadioGroup(this);
        int[] ids = new int[labels.length];
        for (int i = 0; i < labels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(labels[i]);
            ids[i] = View.generateViewId();
            rb.setId(ids[i]);
            g.addView(rb);
            if (i == checked) rb.setChecked(true);
        }
        g.setOnCheckedChangeListener((grp, id) -> {
            for (int i = 0; i < ids.length; i++) if (ids[i] == id) onChoose.chosen(i);
        });
        root.addView(g);
    }

    private void header(String s) {
        TextView t = text(s, 18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(22), 0, dp(6));
        root.addView(t);
    }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private void slider(String label, String key, int value, int min, int max, String unit) {
        TextView t = text(label + ": " + value + unit, 15);
        root.addView(t);
        SeekBar sb = new SeekBar(this);
        sb.setMin(min);
        sb.setMax(max);
        sb.setProgress(value);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) {
                t.setText(label + ": " + v + unit);
                Prefs.putInt(MainActivity.this, key, v);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        root.addView(sb);
    }

    private void toggle(String label, String key, boolean value) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        sw.setChecked(value);
        sw.setPadding(0, dp(8), 0, dp(8));
        sw.setOnCheckedChangeListener((v, on) -> Prefs.putBool(this, key, on));
        root.addView(sw);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
