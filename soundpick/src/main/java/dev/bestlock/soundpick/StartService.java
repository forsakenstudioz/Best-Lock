package dev.bestlock.soundpick;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Starts the helper inside a short foreground service ("Starting SoundPick…" for a few seconds).
 * Some phones (HyperOS, ColorOS…) freeze background apps within seconds, which would stop the
 * start halfway; a foreground service isn't frozen.
 */
public class StartService extends Service {

    private static final String CHANNEL = "starting";
    private static final int ID = 8;
    private static final String KEEP_ALIVE = "keepAlive", CODE = "code";

    /** Pair with this code, then start the helper (from the pairing notification). */
    static boolean pair(Context c, String code) {
        try {
            c.startForegroundService(new Intent(c, StartService.class).putExtra(CODE, code));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** From a restart, an update, a notification or widget tap (Android allows it then). */
    static boolean start(Context c, boolean keepAlive) {
        try {
            c.startForegroundService(new Intent(c, StartService.class).putExtra(KEEP_ALIVE, keepAlive));
            return true;
        } catch (Exception e) {   // not allowed from here (e.g. a background job on Android 12+)
            return false;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Starting the helper", NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("Starting SoundPick\u2026")
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE);
            else startForeground(ID, n);
        } catch (Exception e) {
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean keepAlive = intent != null && intent.getBooleanExtra(KEEP_ALIVE, false);
        String code = intent == null ? null : intent.getStringExtra(CODE);
        if (code != null) {
            new Thread(() -> {
                PairReceiver.pairAndStart(getApplicationContext(), code);
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf(startId);
            }).start();
            return START_NOT_STICKY;
        }
        new Thread(() -> {
            String err = Starter.start(getApplicationContext(),
                    t -> android.util.Log.i("SoundPick", "start: " + t), keepAlive);
            android.util.Log.i("SoundPick", "start result: " + (err == null ? "helper running" : err));
            if (err == null) Helper.changed();
            else if (!keepAlive) AutoStart.retryLater(getApplicationContext());
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf(startId);
        }).start();
        return START_NOT_STICKY;
    }

    @Override
    public void onTimeout(int startId) {   // short services get 3 minutes
        stopSelf(startId);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
