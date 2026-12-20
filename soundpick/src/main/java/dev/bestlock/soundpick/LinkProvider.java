package dev.bestlock.soundpick;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;

/**
 * Where the helper (Server, running as the adb shell) hands us its Binder. Only the shell or root
 * may call it; for everyone else it does nothing.
 */
public class LinkProvider extends ContentProvider {

    /** Sent back to the helper so it can tell when our process dies. */
    private static final Binder alive = new Binder();

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        int uid = Binder.getCallingUid();
        if (uid != 2000 && uid != 0) return null;
        if ("changed".equals(method)) {   // a device was plugged in or went away
            Helper.changed();
            return new Bundle();
        }
        if (!"attach".equals(method) || extras == null) return null;
        IBinder link = extras.getBinder("link");
        if (link == null) return null;
        IBinder old = Helper.attach(link);
        Bundle r = new Bundle();
        r.putBinder("app", alive);
        if (old != null) r.putBinder("old", old);
        return r;
    }

    @Override
    public boolean onCreate() {
        Helper.app = getContext().getApplicationContext();
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] p, String s, String[] a, String o) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues v) {
        return null;
    }

    @Override
    public int delete(Uri uri, String s, String[] a) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues v, String s, String[] a) {
        return 0;
    }
}
