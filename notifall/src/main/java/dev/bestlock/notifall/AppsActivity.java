package dev.bestlock.notifall;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Pick which apps make it rain, and give single apps their own style/amount/size. */
public class AppsActivity extends Activity {

    private static final class App {
        String pkg, label;
        boolean seen;
    }

    private final List<App> apps = new ArrayList<>();
    private Set<String> selected;
    private BaseAdapter adapter;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        selected = Prefs.selected(this);
        loadApps();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, 0);

        RadioGroup mode = new RadioGroup(this);
        RadioButton all = new RadioButton(this);
        all.setText("Every app");
        all.setId(View.generateViewId());
        RadioButton only = new RadioButton(this);
        only.setText("Only the apps I tick");
        only.setId(View.generateViewId());
        mode.addView(all);
        mode.addView(only);
        (Prefs.load(this).appMode == Prefs.APPS_SELECTED ? only : all).setChecked(true);
        mode.setOnCheckedChangeListener((g, id) -> {
            Prefs.putInt(this, "appMode", id == only.getId() ? Prefs.APPS_SELECTED : Prefs.APPS_ALL);
            adapter.notifyDataSetChanged();
        });
        root.addView(mode);

        TextView hint = new TextView(this);
        hint.setText("Tap an app to give it its own style, amount or size. Apps that have sent notifications are listed first.");
        hint.setPadding(0, dp(8), 0, dp(8));
        root.addView(hint);

        ListView list = new ListView(this);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return apps.size(); }
            @Override public Object getItem(int i) { return apps.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup parent) { return row(apps.get(i)); }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, i, id) -> editApp(apps.get(i)));
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
    }

    private void loadApps() {
        PackageManager pm = getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Set<String> seen = Prefs.seen(this);
        Set<String> done = new HashSet<>();
        for (ResolveInfo ri : pm.queryIntentActivities(i, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName()) || !done.add(pkg)) continue;
            App a = new App();
            a.pkg = pkg;
            a.label = ri.loadLabel(pm).toString();
            a.seen = seen.contains(pkg);
            apps.add(a);
        }
        apps.sort((x, y) -> x.seen != y.seen ? (x.seen ? -1 : 1) : x.label.compareToIgnoreCase(y.label));
    }

    private View row(App a) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(6), 0, dp(6));

        ImageView icon = new ImageView(this);
        try { icon.setImageDrawable(getPackageManager().getApplicationIcon(a.pkg)); } catch (Exception ignored) { }
        r.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, 0, 0);
        TextView name = new TextView(this);
        name.setText(a.label);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        texts.addView(name);
        String custom = customSummary(a.pkg);
        if (custom != null) {
            TextView sub = new TextView(this);
            sub.setText(custom);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            texts.addView(sub);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        CheckBox cb = new CheckBox(this);
        cb.setChecked(selected.contains(a.pkg));
        cb.setEnabled(Prefs.load(this).appMode == Prefs.APPS_SELECTED);
        cb.setFocusable(false);
        cb.setOnCheckedChangeListener((v, on) -> {
            if (on) selected.add(a.pkg); else selected.remove(a.pkg);
            Prefs.setSelected(this, a.pkg, on);
        });
        r.addView(cb);
        return r;
    }

    private String customSummary(String pkg) {
        List<String> parts = new ArrayList<>();
        int s = Prefs.getInt(this, "a_style_" + pkg, -1);
        int n = Prefs.getInt(this, "a_amount_" + pkg, -1);
        int z = Prefs.getInt(this, "a_size_" + pkg, -1);
        if (s >= 0) parts.add(Prefs.STYLE_NAMES[s]);
        if (n >= 0) parts.add(n + " icons");
        if (z >= 0) parts.add(z + " dp");
        return parts.isEmpty() ? null : "Custom: " + String.join(", ", parts);
    }

    /** Per-app overrides. "Default" means: follow the main settings. */
    private void editApp(App a) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);

        box.addView(label("Style"));
        RadioGroup styles = new RadioGroup(this);
        int cur = Prefs.getInt(this, "a_style_" + a.pkg, -1);
        int[] ids = new int[Prefs.STYLE_NAMES.length + 1];
        for (int i = -1; i < Prefs.STYLE_NAMES.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(i < 0 ? "Default" : Prefs.STYLE_NAMES[i]);
            rb.setId(View.generateViewId());
            ids[i + 1] = rb.getId();
            styles.addView(rb);
            if (i == cur) rb.setChecked(true);
        }
        box.addView(styles);

        int amount = Prefs.getInt(this, "a_amount_" + a.pkg, -1);
        TextView amountLabel = label("");
        SeekBar amountBar = bar(0, 80, Math.max(0, amount), amountLabel, "Amount", "", 0);
        box.addView(amountLabel);
        box.addView(amountBar);

        int size = Prefs.getInt(this, "a_size_" + a.pkg, -1);
        TextView sizeLabel = label("");
        SeekBar sizeBar = bar(19, 80, size < 0 ? 19 : size, sizeLabel, "Size", " dp", 19);
        box.addView(sizeLabel);
        box.addView(sizeBar);

        new AlertDialog.Builder(this)
                .setTitle(a.label)
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    int st = -1;
                    for (int i = 0; i < ids.length; i++) if (ids[i] == styles.getCheckedRadioButtonId()) st = i - 1;
                    Prefs.putInt(this, "a_style_" + a.pkg, st);
                    Prefs.putInt(this, "a_amount_" + a.pkg, amountBar.getProgress() == 0 ? -1 : amountBar.getProgress());
                    Prefs.putInt(this, "a_size_" + a.pkg, sizeBar.getProgress() == 19 ? -1 : sizeBar.getProgress());
                    adapter.notifyDataSetChanged();
                })
                .setNeutralButton("Reset", (d, w) -> {
                    Prefs.putInt(this, "a_style_" + a.pkg, -1);
                    Prefs.putInt(this, "a_amount_" + a.pkg, -1);
                    Prefs.putInt(this, "a_size_" + a.pkg, -1);
                    adapter.notifyDataSetChanged();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** A slider whose lowest position (defaultAt) means "Default". */
    private SeekBar bar(int min, int max, int value, TextView label, String name, String unit, int defaultAt) {
        SeekBar sb = new SeekBar(this);
        sb.setMin(min);
        sb.setMax(max);
        sb.setProgress(value);
        Runnable show = () -> label.setText(name + ": " +
                (sb.getProgress() == defaultAt ? "Default" : sb.getProgress() + unit));
        show.run();
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean u) { show.run(); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        return sb;
    }

    private TextView label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setPadding(0, dp(10), 0, dp(2));
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
