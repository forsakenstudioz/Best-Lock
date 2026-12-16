package dev.bestlock.notivault;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Notification history: search, filter by app, tap for details. */
public class MainActivity extends Activity {

    private static final int LIMIT = 1000;

    private final List<VaultDb.Entry> entries = new ArrayList<>();
    private final List<VaultDb.AppCount> apps = new ArrayList<>();
    private final Map<String, Drawable> icons = new HashMap<>();
    private BaseAdapter adapter;
    private ArrayAdapter<String> appAdapter;
    private Spinner appFilter;
    private EditText search;
    private TextView countView;
    private LinearLayout banner;
    private TextView bannerText;
    private Button grant;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    /** Access is on but Android hasn't connected us (HyperOS can skip this after an update). */
    private final Runnable checkConnected = () -> {
        if (!accessOn() || VaultListener.connected) return;
        DiagLog.i("notification access is on, but the listener is still not connected");
        showBanner("NotiVault isn't receiving notifications right now. This can happen after an update. "
                + "To fix it, turn NotiVault's notification access off and on again.", "Open notification access");
    };
    private String filterPkg;
    private boolean unlocked;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (getActionBar() != null) getActionBar().hide();   // we draw our own title row
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        int pad = dp(14);
        root.setPadding(pad, pad, pad, 0);

        // Title row
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("NotiVault");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        Button settings = new Button(this);
        settings.setText("Settings");
        settings.setAllCaps(false);
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        top.addView(settings);
        root.addView(top);

        // Shown while notification access is off, or on but not connected
        banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        bannerText = new TextView(this);
        bannerText.setPadding(0, dp(8), 0, dp(4));
        banner.addView(bannerText);
        grant = new Button(this);
        grant.setAllCaps(false);
        grant.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        banner.addView(grant);
        root.addView(banner);

        search = new EditText(this);
        search.setHint("Search notifications");
        search.setSingleLine(true);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c) { reload(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        root.addView(search);

        appFilter = new Spinner(this);
        appAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, new ArrayList<>());
        appFilter.setAdapter(appAdapter);
        appFilter.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                String pkg = pos == 0 || pos > apps.size() ? null : apps.get(pos - 1).pkg;
                if (!TextUtils.equals(pkg, filterPkg)) { filterPkg = pkg; reload(); }
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        root.addView(appFilter);

        countView = new TextView(this);
        countView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        countView.setPadding(0, dp(4), 0, dp(4));
        root.addView(countView);

        ListView list = new ListView(this);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return entries.size(); }
            @Override public Object getItem(int i) { return entries.get(i); }
            @Override public long getItemId(int i) { return entries.get(i).id; }
            @Override public View getView(int i, View v, ViewGroup parent) { return row(entries.get(i)); }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> showDetail(entries.get(i)));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));

        TextView empty = new TextView(this);
        empty.setText("No notifications saved yet.\nNew notifications will appear here as they arrive.");
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(16), dp(40), dp(16), dp(40));
        root.addView(empty);
        list.setEmptyView(empty);

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean on = accessOn();
        if (on) banner.setVisibility(View.GONE);
        else showBanner("NotiVault needs notification access to save your notifications.", "Turn on notification access");
        if (on && !VaultListener.connected) {
            RebindReceiver.rebind(this);
            ui.removeCallbacks(checkConnected);
            ui.postDelayed(checkConnected, 4000);     // give Android a moment to reconnect us
        }
        VaultDb.onChange = () -> runOnUiThread(this::reload);
        if (VaultPrefs.lock(this) && !unlocked) authenticate();
        else reload();
    }

    @Override
    protected void onPause() {
        super.onPause();
        VaultDb.onChange = null;
        ui.removeCallbacks(checkConnected);
    }

    private void showBanner(String text, String button) {
        bannerText.setText(text);
        grant.setText(button);
        banner.setVisibility(View.VISIBLE);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!isChangingConfigurations()) unlocked = false;   // lock again when you leave
    }

    private void reload() {
        if (VaultPrefs.lock(this) && !unlocked) return;
        VaultDb db = VaultDb.get(this);
        entries.clear();
        entries.addAll(db.query(filterPkg, search.getText().toString(), LIMIT));
        adapter.notifyDataSetChanged();

        apps.clear();
        apps.addAll(db.apps());
        List<String> names = new ArrayList<>();
        int total = 0;
        for (VaultDb.AppCount a : apps) total += a.count;
        names.add("All apps (" + total + ")");
        int sel = 0;
        for (int i = 0; i < apps.size(); i++) {
            VaultDb.AppCount a = apps.get(i);
            names.add(a.app + " (" + a.count + ")");
            if (a.pkg.equals(filterPkg)) sel = i + 1;
        }
        appAdapter.clear();
        appAdapter.addAll(names);
        appFilter.setSelection(sel);
        countView.setText(entries.size() >= LIMIT
                ? "Showing the newest " + LIMIT + ". Search to find older ones."
                : entries.size() + " shown");
    }

    // ---- rows & details ----

    private View row(VaultDb.Entry e) {
        LinearLayout r = new LinearLayout(this);
        r.setPadding(0, dp(10), 0, dp(10));
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(icon(e.pkg));
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(36), dp(36));
        ip.topMargin = dp(2);
        r.addView(icon, ip);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), 0, 0, 0);
        TextView meta = new TextView(this);
        meta.setText(e.app + " · " + when(e.time) + (e.sub != null ? " · " + e.sub : ""));
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        meta.setAlpha(0.7f);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(meta);
        if (!TextUtils.isEmpty(e.title)) {
            TextView t = new TextView(this);
            t.setText(e.title);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(t);
        }
        if (!TextUtils.isEmpty(e.text)) {
            TextView x = new TextView(this);
            x.setText(e.text);
            x.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            x.setMaxLines(3);
            x.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(x);
        }
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        return r;
    }

    private void showDetail(VaultDb.Entry e) {
        String full = new SimpleDateFormat("EEE d MMM yyyy, HH:mm:ss", Locale.getDefault()).format(new Date(e.time));
        StringBuilder msg = new StringBuilder();
        if (!TextUtils.isEmpty(e.text)) msg.append(e.text).append("\n\n");
        if (e.sub != null) msg.append(e.sub).append("\n");
        msg.append(e.app).append("\n").append(full);
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle(TextUtils.isEmpty(e.title) ? e.app : e.title)
                .setMessage(msg.toString())
                .setPositiveButton("Copy", (di, w) -> {
                    String text = (TextUtils.isEmpty(e.title) ? "" : e.title + ": ") + (e.text == null ? "" : e.text);
                    getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("notification", text));
                    Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("Open app", (di, w) -> {
                    Intent i = getPackageManager().getLaunchIntentForPackage(e.pkg);
                    if (i != null) startActivity(i);
                    else Toast.makeText(this, "Can't open this app", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Delete", (di, w) -> VaultDb.get(this).delete(e.id))
                .show();
        TextView body = d.findViewById(android.R.id.message);
        if (body != null) body.setTextIsSelectable(true);
    }

    private Drawable icon(String pkg) {
        Drawable d = icons.get(pkg);
        if (d == null) {
            try { d = getPackageManager().getApplicationIcon(pkg); }
            catch (Exception ex) { d = getPackageManager().getDefaultActivityIcon(); }
            icons.put(pkg, d);
        }
        return d;
    }

    private static String when(long t) {
        Calendar now = Calendar.getInstance();
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        String hm = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(t));
        if (sameDay(now, c)) return hm;
        now.add(Calendar.DAY_OF_YEAR, -1);
        if (sameDay(now, c)) return "Yesterday " + hm;
        return new SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(new Date(t));
    }

    private static boolean sameDay(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    // ---- lock ----

    private void authenticate() {
        BiometricPrompt.Builder pb = new BiometricPrompt.Builder(this)
                .setTitle("Unlock NotiVault")
                .setSubtitle("Your notification history is private");
        if (Build.VERSION.SDK_INT >= 30) {
            pb.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK
                    | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
        } else {
            pb.setDeviceCredentialAllowed(true);
        }
        pb.build().authenticate(new CancellationSignal(), getMainExecutor(),
                new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                        unlocked = true;
                        reload();
                    }
                    @Override public void onAuthenticationError(int code, CharSequence err) {
                        finish();
                    }
                });
    }

    private boolean accessOn() {
        String s = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(new ComponentName(this, VaultListener.class).flattenToString());
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
