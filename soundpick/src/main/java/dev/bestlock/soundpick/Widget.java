package dev.bestlock.soundpick;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;
import android.widget.Toast;

/** Home screen widget: the outputs, tap one to play there (or tick several in "several" mode). */
public class Widget extends AppWidgetProvider {

    private static final String PICK = "dev.bestlock.soundpick.PICK";
    private static final String AUTO = "dev.bestlock.soundpick.AUTO";
    private static final String MODE = "dev.bestlock.soundpick.MODE";
    private static final String REFRESH = "dev.bestlock.soundpick.REFRESH";
    private static final String START = "dev.bestlock.soundpick.START";
    private static final int MAX_ROWS = 6;

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        background(c, null);
    }

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (PICK.equals(a) || AUTO.equals(a) || MODE.equals(a) || REFRESH.equals(a) || START.equals(a)) background(c, i);
        else super.onReceive(c, i);
    }

    /** Does the work off the main thread, then redraws every widget. */
    private void background(Context c, Intent i) {
        PendingResult pending = goAsync();
        Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                String err = i == null ? null : act(app, i);
                if (err != null) new android.os.Handler(android.os.Looper.getMainLooper())
                        .post(() -> Toast.makeText(app, err, Toast.LENGTH_LONG).show());
                draw(app, Helper.state());
            } finally {
                pending.finish();
            }
        }).start();
    }

    private static String act(Context c, Intent i) {
        String a = i.getAction();
        if (MODE.equals(a)) {
            Helper.setSeveral(c, !Helper.several(c));
            return null;
        }
        if (AUTO.equals(a)) return Helper.automatic();
        if (START.equals(a)) return StartService.start(c, false) ? null : Starter.start(c, null);
        if (!PICK.equals(a)) return null;
        Outputs.State s = Helper.state();
        if (s == null) return "The SoundPick helper isn't running.";
        int type = i.getIntExtra("type", -1);
        String address = i.getStringExtra("address");
        for (Outputs.Device d : s.devices) {
            if (d.same(type, address)) return Helper.tap(s, d, Helper.several(c));
        }
        return "That output isn't connected any more.";
    }

    /** Redraws all widgets (from any thread; reads the state itself). */
    public static void updateAll(Context c) {
        Context app = c.getApplicationContext();
        if (ids(app).length == 0) return;
        new Thread(() -> draw(app, Helper.state())).start();
    }

    private static int[] ids(Context c) {
        return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, Widget.class));
    }

    private static void draw(Context c, Outputs.State s) {
        int[] ids = ids(c);
        if (ids.length == 0) return;
        boolean several = Helper.several(c);
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        v.removeAllViews(R.id.rows);
        v.setTextViewText(R.id.mode, several ? "Several" : "One");
        v.setOnClickPendingIntent(R.id.mode, broadcast(c, MODE, 1, null));
        v.setOnClickPendingIntent(R.id.refresh, broadcast(c, REFRESH, 2, null));
        v.setOnClickPendingIntent(R.id.title, PendingIntent.getActivity(c, 3,
                new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));

        if (s == null) {
            boolean canStart = Starter.paired(c) || Starter.hasRoot();
            RemoteViews r = row(c, canStart ? "Helper not running. Tap to start it." : "Helper not running. Tap to set it up.",
                    false, false);
            r.setOnClickPendingIntent(R.id.row, canStart ? broadcast(c, START, 4, null)
                    : PendingIntent.getActivity(c, 4, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
            v.addView(R.id.rows, r);
        } else {
            RemoteViews auto = row(c, "Automatic", s.chosen.isEmpty(), false);
            auto.setOnClickPendingIntent(R.id.row, broadcast(c, AUTO, 5, null));
            v.addView(R.id.rows, auto);
            int n = 0;
            for (Outputs.Device d : s.devices) {
                if (++n > MAX_ROWS) break;
                String mark = several ? (s.isChosen(d) ? "\u2611 " : "\u2610 ") : "";
                RemoteViews r = row(c, mark + d.label() + (s.isCurrent(d) ? "  \u266A" : ""), s.isChosen(d), d.standby);
                Intent pick = new Intent().putExtra("type", d.type).putExtra("address", d.address);
                r.setOnClickPendingIntent(R.id.row, broadcast(c, PICK, 100 + n, pick));
                v.addView(R.id.rows, r);
            }
        }
        AppWidgetManager.getInstance(c).updateAppWidget(ids, v);
    }

    private static RemoteViews row(Context c, String text, boolean on, boolean dim) {
        RemoteViews r = new RemoteViews(c.getPackageName(), on ? R.layout.widget_row_on : R.layout.widget_row);
        r.setTextViewText(R.id.row, text);
        if (dim) r.setFloat(R.id.row, "setAlpha", 0.6f);
        return r;
    }

    private static PendingIntent broadcast(Context c, String action, int code, Intent extras) {
        Intent i = extras != null ? extras : new Intent();
        i.setClass(c, Widget.class).setAction(action);
        return PendingIntent.getBroadcast(c, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
