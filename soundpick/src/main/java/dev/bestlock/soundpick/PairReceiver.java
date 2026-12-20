package dev.bestlock.soundpick;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Bundle;

/**
 * The pairing code is shown in Settings, and leaving Settings closes it, so SoundPick asks for the
 * code in a notification you can type into without leaving Settings.
 */
public class PairReceiver extends BroadcastReceiver {

    private static final String CHANNEL = "setup";
    private static final String KEY = "code";
    private static final int ID = 7;

    /** Shows "Type the pairing code" with a reply box. */
    public static void ask(Context c, String text) {
        channel(c);
        Intent i = new Intent(c, PairReceiver.class).setAction("dev.bestlock.soundpick.PAIR");
        PendingIntent pi = PendingIntent.getBroadcast(c, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        RemoteInput in = new RemoteInput.Builder(KEY).setLabel("6-digit pairing code").build();
        Notification.Action reply = new Notification.Action.Builder(
                Icon.createWithResource(c, R.drawable.ic_tile), "Enter code", pi).addRemoteInput(in).build();
        notify(c, new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("SoundPick: pair with Wireless debugging")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .addAction(reply)
                .setOnlyAlertOnce(true)
                .build());
    }

    static void show(Context c, String title, String text) {
        channel(c);
        notify(c, new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
                        PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .build());
    }

    @Override
    public void onReceive(Context c, Intent i) {
        Bundle r = RemoteInput.getResultsFromIntent(i);
        CharSequence code = r == null ? null : r.getCharSequence(KEY);
        String text = code == null ? "" : code.toString();
        Context app = c.getApplicationContext();
        if (StartService.pair(app, text)) return;   // in a foreground service, so the phone doesn't freeze it
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                pairAndStart(app, text);
            } finally {
                pending.finish();
            }
        }).start();
    }

    static void pairAndStart(Context app, String code) {
        show(app, "SoundPick", "Pairing\u2026");
        String err = Starter.pair(app, code);
        if (err != null) {
            ask(app, err);
            return;
        }
        show(app, "SoundPick", "Paired. Starting the helper\u2026");
        String start = Starter.start(app, step -> show(app, "SoundPick", step));
        if (start == null) AutoStart.scheduleKeepAlive(app);
        show(app, start == null ? "SoundPick is ready \u2713" : "SoundPick",
                start == null ? Starter.finishSetup(app) : start);
        Helper.changed();
    }

    private static void channel(Context c) {
        c.getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Setup", NotificationManager.IMPORTANCE_HIGH));
    }

    private static void notify(Context c, Notification n) {
        try {
            c.getSystemService(NotificationManager.class).notify(ID, n);
        } catch (SecurityException ignored) {
            // notifications not allowed: the app's own pairing box still works
        }
    }
}
