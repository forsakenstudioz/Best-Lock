package dev.bestlock.soundpick;

import android.Manifest;
import android.app.Activity;
import android.app.StatusBarManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The outputs; tap one to play media there without disconnecting the others. Helper setup when the
 * helper isn't running; sync controls when Bluetooth plays together with other outputs.
 *
 * Kept light: all helper calls go through one background thread, the screen is only rebuilt when
 * what it shows changed, and never while a slider is being dragged.
 */
public class MainActivity extends Activity {

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Runnable refreshTask = this::refresh;
    private LinearLayout content;
    private TextView status;
    private String shown;            // signature of what's on screen
    private boolean refreshQueued, dragging, busy;
    private String starting;         // progress text while starting the helper

    private final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            refreshSoon();
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            refreshSoon();
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (getActionBar() != null) getActionBar().hide();
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        LinearLayout root = vertical();
        int pad = dp(18);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = text("SoundPick", 26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(dim(text("Choose where media plays. The other devices stay connected.", 14)));
        status = text("", 14);
        status.setPadding(0, dp(14), 0, dp(4));
        root.addView(status);
        content = vertical();
        root.addView(content);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        getSystemService(AudioManager.class).registerAudioDeviceCallback(deviceCallback, ui);
        Helper.onChanged = () -> ui.post(this::refreshSoon);
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        getSystemService(AudioManager.class).unregisterAudioDeviceCallback(deviceCallback);
        Helper.onChanged = null;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdown();
    }

    /** Pulling down quick settings doesn't pause us, but it takes focus: refresh when it comes back. */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) refreshSoon();
    }

    private void refreshSoon() {
        ui.removeCallbacks(refreshTask);
        ui.postDelayed(refreshTask, 250);
    }

    /** Reads the state in the background; at most one read waiting at a time. */
    private void refresh() {
        if (refreshQueued || isFinishing()) return;
        refreshQueued = true;
        io.execute(() -> {
            Outputs.State s = Helper.state();
            ui.post(() -> {
                refreshQueued = false;
                show(s);
            });
        });
    }

    private void show(Outputs.State s) {
        if (isFinishing() || isDestroyed() || dragging) return;
        boolean several = Helper.several(this);
        String sig = (s == null ? "none:" + starting + Starter.paired(this) + Starter.wirelessDebuggingOn(this)
                : s.signature) + several + Helper.syncOn(this) + busy;
        if (sig.equals(shown)) return;
        shown = sig;
        content.removeAllViews();
        if (s == null) {
            status.setText("The SoundPick helper isn't running.");
            showSetup();
            return;
        }
        status.setText(busy ? "Switching\u2026" : "Playing on: " + s.playingLabel());

        Switch mode = new Switch(this);
        mode.setText("Play on several at once");
        mode.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        mode.setChecked(several);
        mode.setPadding(dp(4), dp(8), dp(4), dp(4));
        mode.setOnCheckedChangeListener((v, on) -> {
            Helper.setSeveral(this, on);
            Widget.updateAll(this);
            // Leaving "several" with more than one output chosen: keep just the first.
            if (!on && s.chosen.size() > 1) run(() -> Helper.choose(s.chosenAll().get(0)));
            else refresh();
        });
        content.addView(mode);
        if (several) content.addView(dim(text("Tick every output that should play. Only one Bluetooth device "
                + "can play at a time.", 12)));

        content.addView(row("Automatic", "Android decides, like before", s.chosen.isEmpty(), false, false,
                v -> run(Helper::automatic)));
        for (Outputs.Device d : s.devices) {
            String detail = s.isCurrent(d) ? "Playing now" : d.standby ? "Connected, tap to play here" : null;
            content.addView(row(d.label(), detail, s.isChosen(d), s.isCurrent(d), several,
                    v -> run(() -> Helper.tap(s, d, several))));
        }
        if (s.syncing || (several && Helper.canSync(s.chosenAll()))) showSync(s);
        showFooter();
    }

    private interface Action {
        String go();
    }

    /** Runs a helper action in the background; shows "Switching…" meanwhile. */
    private void run(Action a) {
        if (busy) return;
        busy = true;
        status.setText("Switching\u2026");
        io.execute(() -> {
            String err = a.go();
            ui.post(() -> {
                busy = false;
                if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                shown = null;
                refresh();
            });
        });
    }

    // ---- sync ----

    private void showSync(Outputs.State s) {
        LinearLayout box = card();
        Outputs.Device bt = Helper.bluetoothOf(s.chosenAll());
        String btName = bt == null ? "Bluetooth" : bt.label();
        String addr = bt == null ? "" : bt.address;

        boolean on = Helper.syncOn(this);
        Switch sw = new Switch(this);
        sw.setText("Keep speaker & wired in time with " + btName);
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        sw.setChecked(on);
        List<Outputs.Device> set = s.chosenAll();
        sw.setOnCheckedChangeListener((v, checked) -> {
            Helper.setSyncOn(this, checked);
            run(() -> Helper.chooseMany(set));   // switches between synced and plain
        });
        box.addView(sw);
        if (!on) {
            box.addView(dim(text("Off: all outputs play the same stream; Bluetooth will be a little behind.", 12)));
            return;
        }

        int[] offset = {Helper.syncOffset(this, addr)};
        int[] gain = {Helper.syncGain(this, addr)};
        TextView info = text("", 13);
        info.setPadding(0, dp(8), 0, 0);
        box.addView(info);
        Runnable describe = () -> info.setText((s.syncing ? "Bluetooth delay measured: " + s.btDelayMs + " ms\n"
                : "Starting\u2026\n") + "Adjustment for " + btName + ": " + (offset[0] > 0 ? "+" : "") + offset[0] + " ms"
                + (Helper.syncTuned(this, addr) ? " (saved)" : ""));
        describe.run();

        // Calibrate: the phone measures it.
        Button calibrate = button("Calibrate automatically");
        box.addView(calibrate);
        box.addView(dim(text("Hold " + btName + " (its earcup or earbud) next to the phone's microphone and keep it "
                + "quiet. SoundPick plays a few beeps through it and the phone speaker and measures the gap. "
                + "Wired headphones get the speaker's timing, so they're synced too.", 12)));
        calibrate.setOnClickListener(v -> calibrate(s, offset[0], gain[0]));

        // Manual: -300 ... +500 ms on top of what was measured, in 10 ms steps.
        final int MIN = -300, MAX = 500;
        TextView manual = text("Or set it by ear: if speaker/wired sound early, move right; if late, move left.", 13);
        manual.setPadding(0, dp(12), 0, 0);
        box.addView(manual);
        SeekBar delay = new SeekBar(this);
        delay.setMax((MAX - MIN) / 10);
        delay.setProgress((offset[0] - MIN) / 10);
        box.addView(delay);
        LinearLayout fine = new LinearLayout(this);
        Button minus = button("\u221210 ms"), plus = button("+10 ms"), reset = button("Reset");
        fine.addView(minus);
        fine.addView(plus);
        fine.addView(reset);
        box.addView(fine);

        TextView volLabel = text("", 13);
        volLabel.setPadding(0, dp(10), 0, 0);
        box.addView(volLabel);
        Runnable describeVol = () -> volLabel.setText("Speaker & wired volume: " + gain[0] + "%  (" + btName
                + " uses its normal volume)");
        describeVol.run();
        SeekBar vol = new SeekBar(this);
        vol.setMax(19);   // 10 ... 200 %
        vol.setProgress(gain[0] / 10 - 1);
        box.addView(vol);

        Runnable apply = () -> {
            Helper.saveSync(this, addr, offset[0], gain[0]);
            send(offset[0], gain[0]);
            describe.run();
        };
        delay.setOnSeekBarChangeListener(slider(p -> {
            offset[0] = MIN + p * 10;
            apply.run();
        }));
        View.OnClickListener step = v -> {
            offset[0] = v == reset ? 0 : Math.max(MIN, Math.min(MAX, offset[0] + (v == plus ? 10 : -10)));
            delay.setProgress((offset[0] - MIN) / 10);
            apply.run();
        };
        minus.setOnClickListener(step);
        plus.setOnClickListener(step);
        reset.setOnClickListener(step);
        vol.setOnSeekBarChangeListener(slider(p -> {
            gain[0] = (p + 1) * 10;
            describeVol.run();
            apply.run();
        }));

        box.addView(dim(text("Each Bluetooth device keeps its own delay and volume. Sync copies what media apps "
                + "play; a few streaming apps block that, and their sound then plays on Bluetooth only.", 11)));
    }

    private interface IntConsumer {
        void accept(int v);
    }

    private SeekBar.OnSeekBarChangeListener slider(IntConsumer onChange) {
        return new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar b, int p, boolean user) {
                if (user) onChange.accept(p);
            }

            @Override
            public void onStartTrackingTouch(SeekBar b) {
                dragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar b) {
                dragging = false;
            }
        };
    }

    /** Live changes while dragging: only the newest value is sent, never a queue of old ones. */
    private volatile int pendingOffset, pendingGain;
    private boolean sendQueued;

    private void send(int offset, int gain) {
        pendingOffset = offset;
        pendingGain = gain;
        if (sendQueued) return;
        sendQueued = true;
        io.execute(() -> {
            ui.post(() -> sendQueued = false);
            Helper.adjustSync(pendingOffset, pendingGain);
        });
    }

    private void calibrate(Outputs.State s, int offset, int gain) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 2);
            Toast.makeText(this, "SoundPick needs the microphone to hear its test beeps", Toast.LENGTH_LONG).show();
            return;
        }
        if (busy) return;
        busy = true;
        List<Outputs.Device> set = s.chosenAll();
        io.execute(() -> {
            String msg;
            try {
                int fixed = Calibrator.run(this, set, offset, gain, t -> ui.post(() -> status.setText(t)));
                msg = "Calibrated: " + (fixed > 0 ? "+" : "") + fixed + " ms, saved for this device";
            } catch (Exception e) {
                msg = e.getMessage() != null ? e.getMessage() : "Calibration failed";
            }
            String m = msg;
            ui.post(() -> {
                busy = false;
                Toast.makeText(this, m, Toast.LENGTH_LONG).show();
                shown = null;
                refresh();
            });
        });
    }

    // ---- setup (helper not running) ----

    private void showSetup() {
        if (starting != null) {
            content.addView(text(starting, 14));
            return;
        }
        boolean paired = Starter.paired(this);
        LinearLayout box = card();
        box.addView(bold(text(paired ? "Start the helper" : "One-time setup (about 2 minutes)", 16)));
        box.addView(text("Android doesn't let normal apps decide where all sound plays; only the system can. "
                + "But Android has an official, built-in tool that can: Wireless debugging, part of Developer "
                + "options. SoundPick uses it on your phone itself to start a small helper whose only job is "
                + "routing audio.", 13));

        if (paired || Starter.hasRoot()) {
            Button start = button("Start helper");
            start.setOnClickListener(v -> startHelper());
            box.addView(start);
        }

        if (Build.VERSION.SDK_INT >= 30) {
            if (!paired) {
                LinearLayout safe = card();
                safe.addView(bold(text("Is this safe?", 14)));
                safe.addView(text("\u2022 Developer options is a normal settings page that every Android phone has. Turning "
                        + "it on doesn't root your phone, doesn't affect your warranty and doesn't change how anything "
                        + "else works.", 13));
                safe.addView(text("\u2022 Wireless debugging only lets in what you pair with a code. Here that's SoundPick, "
                        + "on this phone. Nothing outside your phone gets access.", 13));
                safe.addView(text("\u2022 SoundPick doesn't use the internet and sends nothing anywhere. It switches "
                        + "Wireless debugging off again as soon as the helper is running.", 13));
                safe.addView(text("\u2022 Some banking and UPI apps won't open while Developer options is on. If you "
                        + "use one, turn on \"Hide Developer options\" below.", 13));
                safe.addView(bold(text("Why Wi-Fi?", 14)));
                safe.addView(text("Android only allows Wireless debugging while the phone is connected to a Wi-Fi network. "
                        + "No internet is needed and nothing is sent over it: any Wi-Fi works, even another phone's "
                        + "hotspot. You need it now for the setup, and after the phone restarts for a few seconds. If the "
                        + "phone restarts without Wi-Fi, SoundPick waits and starts as soon as you connect to one.", 13));
                if (!Starter.onWifi(this)) {
                    TextView w = text("This phone isn't on Wi-Fi right now: connect to one (or another phone's hotspot) first.", 13);
                    w.setTextColor(getColor(R.color.warn));
                    safe.addView(w);
                }

                LinearLayout steps = card();
                steps.addView(bold(text("Steps", 14)));
                steps.addView(text("1. Turn on Developer options: Settings \u2192 About phone \u2192 tap Build number "
                        + "7 times (Xiaomi: tap OS version; Samsung: Software information \u2192 Build number).", 13));
                Button about = button("Open About phone");
                about.setOnClickListener(v -> open(Settings.ACTION_DEVICE_INFO_SETTINGS));
                steps.addView(about);
                steps.addView(text("2. Tap Pair below. Developer options opens: turn on Wireless debugging, tap it, then "
                        + "\"Pair device with pairing code\". Type the 6-digit code into SoundPick's notification "
                        + "(pull down the notifications; you don't need to leave Settings).", 13));
                Button pair = button("Pair");
                pair.setOnClickListener(v -> startPairing());
                steps.addView(pair);
                steps.addView(dim(text("Using split screen? You can type the code here instead:", 12)));
                LinearLayout codeRow = new LinearLayout(this);
                EditText code = new EditText(this);
                code.setHint("123456");
                code.setInputType(InputType.TYPE_CLASS_NUMBER);
                codeRow.addView(code, new LinearLayout.LayoutParams(0, -2, 1));
                Button go = button("Pair");
                go.setOnClickListener(v -> pairWith(code.getText().toString()));
                codeRow.addView(go);
                steps.addView(codeRow);
                box = steps;
            } else if (!Starter.wirelessDebuggingOn(this) && !Starter.canChangeSettings(this)) {
                box.addView(text("Turn on Wireless debugging in Developer options, then tap Start helper.", 13));
                Button dev = button("Open Developer options");
                dev.setOnClickListener(v -> open(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
                box.addView(dev);
            }
            Switch auto = new Switch(this);
            auto.setText("Start by itself after the phone restarts");
            auto.setChecked(Starter.autoStart(this));
            auto.setOnCheckedChangeListener((v, on) -> Starter.setAutoStart(this, on));
            box.addView(auto);
            addHideDevSwitch(box);
            addBackgroundStep(box);
        }

        LinearLayout pc = card();
        pc.addView(bold(text("Or from a computer", 14)));
        pc.addView(dim(text("With adb (USB or wireless debugging), run:", 12)));
        String cmd = Helper.startCommand(this);
        TextView code = text(cmd, 12);
        code.setTypeface(Typeface.MONOSPACE);
        code.setTextIsSelectable(true);
        code.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(getColor(R.color.code));
        code.setBackground(bg);
        pc.addView(code);
        Button copy = button("Copy command");
        copy.setOnClickListener(v -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("SoundPick", cmd));
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
        });
        pc.addView(copy);
    }

    private void startHelper() {
        progress("Starting\u2026");
        io.execute(() -> {
            String err = Starter.start(this, t -> ui.post(() -> progress(t)));
            done(err);
        });
    }

    private void startPairing() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            return;   // onRequestPermissionsResult continues
        }
        PairReceiver.ask(this, "In Wireless debugging, tap \"Pair device with pairing code\", then type the code here.");
        open(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
        Toast.makeText(this, "Open Wireless debugging \u2192 Pair device with pairing code", Toast.LENGTH_LONG).show();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == 1) startPairing();   // works without notifications too: the in-app box remains
    }

    private void pairWith(String code) {
        progress("Pairing\u2026");
        io.execute(() -> {
            String err = Starter.pair(this, code);
            if (err == null) err = Starter.start(this, t -> ui.post(() -> progress(t)));
            if (err == null) {
                AutoStart.scheduleKeepAlive(this);
                String msg = Starter.finishSetup(this);
                ui.post(() -> new android.app.AlertDialog.Builder(this).setTitle("SoundPick is ready \u2713")
                        .setMessage(msg).setPositiveButton("OK", null).show());
            }
            done(err);
        });
    }

    private void progress(String text) {
        starting = text;
        shown = null;
        show(null);
    }

    private void done(String err) {
        ui.post(() -> {
            starting = null;
            if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            shown = null;
            refresh();
        });
    }

    private void open(String action) {
        try {
            startActivity(new Intent(action));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    /** For banking/UPI apps that refuse to run while Developer options is on. */
    private void addHideDevSwitch(LinearLayout box) {
        Switch hide = new Switch(this);
        hide.setText("Hide Developer options when not needed");
        hide.setChecked(Starter.hideDeveloperOptions(this));
        hide.setOnCheckedChangeListener((v, on) -> {
            Starter.setHideDeveloperOptions(this, on);
            if (on && !Starter.canChangeSettings(this))
                Toast.makeText(this, "Works after the helper has run once", Toast.LENGTH_LONG).show();
            else if (on) new Thread(() -> {
                if (Helper.running()) Starter.hideDeveloperOptionsNow(this);
            }).start();
        });
        box.addView(hide);
        box.addView(dim(text("For banking and UPI apps that won't open while Developer options is on. SoundPick turns "
                + "it on for a few seconds after a restart, then off again.", 12)));
    }

    /** Brands that block background starts: point to their switch (only if not known to be on). */
    private void addBackgroundStep(LinearLayout box) {
        if (!Starter.autoStart(this) || !Background.hasSwitch() || Boolean.TRUE.equals(Background.allowed(this))) return;
        box.addView(text("Your phone blocks apps from starting by themselves. Allow " + Background.name()
                + " for SoundPick so it can start again after a restart. " + Background.help(), 13));
        Button b = button("Open " + Background.name());
        b.setOnClickListener(v -> Background.open(this));
        box.addView(b);
    }

    // ---- footer ----

    private void showFooter() {
        if (Build.VERSION.SDK_INT >= 30 && Starter.paired(this)) {
            LinearLayout box = card();
            box.addView(bold(text("Helper", 14)));
            Switch auto = new Switch(this);
            auto.setText("Start by itself after the phone restarts");
            auto.setChecked(Starter.autoStart(this));
            auto.setOnCheckedChangeListener((v, on) -> Starter.setAutoStart(this, on));
            box.addView(auto);
            addHideDevSwitch(box);
            addBackgroundStep(box);
        }
        if (Build.VERSION.SDK_INT >= 33) {
            Button addTile = button("Add the quick settings tile");
            addTile.setOnClickListener(v -> getSystemService(StatusBarManager.class).requestAddTileService(
                    new ComponentName(this, PickTile.class), "Sound output",
                    Icon.createWithResource(this, R.drawable.ic_tile), getMainExecutor(), r -> {
                        if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED)
                            Toast.makeText(this, "The tile is already in quick settings", Toast.LENGTH_SHORT).show();
                    }));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(20);
            content.addView(addTile, lp);
        }
        TextView note = dim(text("Calls and ringtones keep using Android's own choice. If a device you chose "
                + "disconnects, Android uses the next available output and switches back when it returns. "
                + "There's also a home screen widget.", 12));
        note.setPadding(0, dp(12), 0, 0);
        content.addView(note);
    }

    // ---- views ----

    private View row(String name, String detail, boolean chosen, boolean playing, boolean box, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(12), dp(14), dp(12));
        int accent = getColor(R.color.accent);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(getColor(chosen ? R.color.chosen : R.color.card));
        if (chosen) bg.setStroke(dp(2), accent);
        r.setBackground(bg);
        r.setOnClickListener(v -> {
            if (busy) return;
            // Show the tap right away; the switch itself happens in the background.
            bg.setStroke(dp(2), accent);
            click.onClick(v);
        });

        TextView dot = text(box ? (chosen ? "\u2611" : "\u2610") : chosen ? "\u25C9" : "\u25CB", 20);
        dot.setTextColor(chosen ? accent : getColor(R.color.dim));
        dot.setPadding(0, 0, dp(12), 0);
        r.addView(dot);

        LinearLayout texts = vertical();
        TextView n = text(name, 16);
        if (chosen) n.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(n);
        if (detail != null) texts.addView(dim(text((playing ? "\u266A " : "") + detail, 12)));
        r.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        r.setLayoutParams(lp);
        return r;
    }

    private LinearLayout card() {
        LinearLayout box = vertical();
        box.setPadding(dp(14), dp(10), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(getColor(R.color.card));
        box.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(16);
        content.addView(box, lp);
        return box;
    }

    private LinearLayout vertical() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        return b;
    }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setPadding(0, dp(2), 0, dp(2));
        return t;
    }

    private TextView dim(TextView t) {
        t.setTextColor(getColor(R.color.dim));
        return t;
    }

    private TextView bold(TextView t) {
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(8), 0, dp(2));
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
