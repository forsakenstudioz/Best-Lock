package dev.bestlock.notivault;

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
        DiagLog.i("asking to reconnect after " + i.getAction());
        rebind(c);
    }

    public static void rebind(Context c) {
        try {
            NotificationListenerService.requestRebind(new ComponentName(c, VaultListener.class));
        } catch (Exception e) {   // throws if notification access is off
            DiagLog.i("reconnect refused (is notification access off?): " + e.getClass().getSimpleName());
        }
    }
}
