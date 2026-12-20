package dev.bestlock.soundpick;

import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/** Quick settings tile: shows where media plays; tap for a list of outputs to pick from. */
public class PickTile extends TileService {

    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    public void onStartListening() {
        new Thread(() -> {
            Outputs.State s = Helper.state();
            ui.post(() -> update(s));
        }).start();
    }

    private void update(Outputs.State s) {
        Tile t = getQsTile();
        if (t == null) return;
        t.setLabel("Sound output");
        Outputs.Device playing = s == null ? null : s.playing();
        String sub = s == null ? "Helper not running" : playing != null ? s.playingLabel() : "Automatic";
        if (Build.VERSION.SDK_INT >= 29) t.setSubtitle(sub);
        t.setState(s != null && !s.chosen.isEmpty() ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.updateTile();
    }

    @Override
    public void onClick() {
        new Thread(() -> {
            Outputs.State s = Helper.state();
            ui.post(() -> {
                if (s == null) openApp();
                else pick(s);
            });
        }).start();
    }

    private void pick(Outputs.State s) {
        boolean several = Helper.several(this);
        int n = s.devices.size();
        String[] names = new String[n];
        boolean[] ticked = new boolean[n];
        for (int i = 0; i < n; i++) {
            Outputs.Device d = s.devices.get(i);
            names[i] = d.label() + (s.isCurrent(d) ? "  \u266A" : "");
            ticked[i] = s.isChosen(d);
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setNegativeButton("Cancel", null);
        if (several) {
            // Tick several outputs, then OK. Only one Bluetooth device can play at a time.
            b.setTitle("Play media on (several)")
                    .setMultiChoiceItems(names, ticked, (dlg, which, on) -> {
                        ticked[which] = on;
                        Outputs.Device d = s.devices.get(which);
                        if (!on || !Outputs.isBluetooth(d.type)) return;
                        android.widget.ListView lv = ((AlertDialog) dlg).getListView();
                        for (int i = 0; i < n; i++) {
                            if (i != which && ticked[i] && Outputs.isBluetooth(s.devices.get(i).type)) {
                                ticked[i] = false;
                                lv.setItemChecked(i, false);
                            }
                        }
                    })
                    .setPositiveButton("OK", (dlg, w) -> apply(() -> {
                        java.util.List<Outputs.Device> set = new java.util.ArrayList<>();
                        for (int i = 0; i < n; i++) if (ticked[i]) set.add(s.devices.get(i));
                        return Helper.chooseMany(set);
                    }))
                    .setNeutralButton("Automatic", (dlg, w) -> apply(Helper::automatic));
        } else {
            String[] withAuto = new String[n + 1];
            withAuto[0] = "Automatic";
            System.arraycopy(names, 0, withAuto, 1, n);
            int checked = s.chosen.isEmpty() ? 0 : -1;
            for (int i = 0; i < n; i++) if (ticked[i]) checked = i + 1;
            b.setTitle("Play media on").setSingleChoiceItems(withAuto, checked, (dlg, which) -> {
                dlg.dismiss();
                apply(() -> which == 0 ? Helper.automatic() : Helper.choose(s.devices.get(which - 1)));
            });
        }
        showDialog(b.create());
    }

    private interface Action {
        String go();
    }

    private void apply(Action a) {
        new Thread(() -> {
            String err = a.go();
            Outputs.State now = Helper.state();
            ui.post(() -> {
                if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                update(now);
            });
        }).start();
    }

    private void openApp() {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE));
        } else {
            startActivityAndCollapse(i);
        }
    }
}
