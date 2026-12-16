package dev.bestlock.notifall;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.service.notification.NotificationListenerService;

/**
 * HyperOS doesn't always reconnect a notification listener after the app is
 * updated or the phone restarts. Ask for it explicitly.
 */
public class RebindReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        try {
            NotificationListenerService.requestRebind(new ComponentName(c, NotiListener.class));
        } catch (Exception ignored) { }   // throws if notification access is off
    }
}
