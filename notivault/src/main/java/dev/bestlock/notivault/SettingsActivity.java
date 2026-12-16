package dev.bestlock.notivault;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.List;
import java.util.Set;

public class SettingsActivity extends Activity {

    private LinearLayout root;
    private TextView stats, excludedSummary;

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

        header("Keep notifications for");
        RadioGroup keep = new RadioGroup(this);
        int[] ids = new int[VaultPrefs.KEEP_DAYS.length];
        int cur = VaultPrefs.keepDays(this);
        for (int i = 0; i < ids.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(VaultPrefs.KEEP_LABELS[i]);
            ids[i] = View.generateViewId();
            rb.setId(ids[i]);
            keep.addView(rb);
            if (VaultPrefs.KEEP_DAYS[i] == cur) rb.setChecked(true);
        }
        keep.setOnCheckedChangeListener((g, id) -> {
            for (int i = 0; i < ids.length; i++) if (ids[i] == id) {
                VaultPrefs.setKeepDays(this, VaultPrefs.KEEP_DAYS[i]);
                VaultPrefs.setLastCleanup(this, 0);       // apply on the next notification
            }
        });
        root.addView(keep);

        header("What to save");
        toggle("Save silent notifications", "saveSilent", VaultPrefs.saveSilent(this));
        toggle("Save ongoing ones (music, downloads, calls)", "saveOngoing", VaultPrefs.saveOngoing(this));
        excludedSummary = text("", 14);
        root.addView(excludedSummary);
        root.addView(button("Exclude apps…", v -> pickExcluded()));

        header("Privacy");
        toggle("Lock NotiVault with fingerprint / PIN", "lock", VaultPrefs.lock(this));
        root.addView(text("Everything is stored only on this phone. Nothing is uploaded or backed up.", 13));

        header("Storage");
        stats = text("", 14);
        root.addView(stats);
        root.addView(button("Delete everything", v -> new AlertDialog.Builder(this)
                .setTitle("Delete all saved notifications?")
                .setMessage("This can't be undone.")
                .setPositiveButton("Delete", (d, w) -> { VaultDb.get(this).deleteAll(); refresh(); })
                .setNegativeButton("Cancel", null)
                .show()));

        header("Permission");
        root.addView(button("Notification access settings", v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));

        header("Something not working?");
        root.addView(text("Send a bug report to the developer. You'll see everything in it first. "
                + "It never includes your messages or who sent them.", 14));
        root.addView(button("Send bug report", v -> DiagLog.share(this, state())));
    }

    /** Permissions and settings for the bug report. Counts only, no notification content. */
    private String state() {
        String listeners = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean access = listeners != null && listeners.contains(
                new android.content.ComponentName(this, VaultListener.class).flattenToString());
        return "Notification access: " + (access ? "on" : "OFF")
                + (VaultListener.connected ? ", connected" : ", not connected") + "\n"
                + "Saved: " + VaultDb.get(this).count() + " notifications\n"
                + "Settings: keepDays=" + VaultPrefs.keepDays(this) + " saveSilent=" + VaultPrefs.saveSilent(this)
                + " saveOngoing=" + VaultPrefs.saveOngoing(this) + " lock=" + VaultPrefs.lock(this)
                + " excludedApps=" + VaultPrefs.excluded(this).size();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        stats.setText(VaultDb.get(this).count() + " notifications saved");
        int n = VaultPrefs.excluded(this).size();
        excludedSummary.setText(n == 0 ? "No apps excluded" : n + " app(s) excluded");
    }

    /** Choose from apps that have sent notifications, plus anything already excluded. */
    private void pickExcluded() {
        List<VaultDb.AppCount> apps = VaultDb.get(this).apps();
        Set<String> excluded = VaultPrefs.excluded(this);
        for (String pkg : excluded) {
            boolean listed = false;
            for (VaultDb.AppCount a : apps) if (a.pkg.equals(pkg)) listed = true;
            if (!listed) {
                VaultDb.AppCount a = new VaultDb.AppCount();
                a.pkg = pkg;
                a.app = pkg;
                apps.add(a);
            }
        }
        if (apps.isEmpty()) {
            new AlertDialog.Builder(this).setMessage("No apps have sent notifications yet.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        String[] names = new String[apps.size()];
        boolean[] checked = new boolean[apps.size()];
        for (int i = 0; i < apps.size(); i++) {
            names[i] = apps.get(i).app;
            checked[i] = excluded.contains(apps.get(i).pkg);
        }
        new AlertDialog.Builder(this)
                .setTitle("Don't save notifications from")
                .setMultiChoiceItems(names, checked, (d, i, on) -> checked[i] = on)
                .setPositiveButton("Save", (d, w) -> {
                    excluded.clear();
                    for (int i = 0; i < apps.size(); i++) if (checked[i]) excluded.add(apps.get(i).pkg);
                    VaultPrefs.setExcluded(this, excluded);
                    refresh();
                })
                .setNeutralButton("Delete their history too", (d, w) -> {
                    excluded.clear();
                    for (int i = 0; i < apps.size(); i++) if (checked[i]) {
                        excluded.add(apps.get(i).pkg);
                        VaultDb.get(this).deleteApp(apps.get(i).pkg);
                    }
                    VaultPrefs.setExcluded(this, excluded);
                    refresh();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---- helpers ----

    private void header(String s) {
        TextView t = text(s, 18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(20), 0, dp(6));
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

    private void toggle(String label, String key, boolean value) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        sw.setChecked(value);
        sw.setPadding(0, dp(8), 0, dp(8));
        sw.setOnCheckedChangeListener((v, on) -> VaultPrefs.putBool(this, key, on));
        root.addView(sw);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
