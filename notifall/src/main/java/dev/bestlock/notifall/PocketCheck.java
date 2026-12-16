package dev.bestlock.notifall;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;

/**
 * Briefly reads the proximity sensor and accelerometer to tell whether the
 * phone is in a pocket / bag or lying face down. Calls back once, on the main
 * thread, within about half a second.
 */
public final class PocketCheck {

    public interface Result { void done(boolean covered, String why); }

    public static void run(Context c, Result result) {
        SensorManager sm = c.getSystemService(SensorManager.class);
        Handler h = new Handler(Looper.getMainLooper());
        if (sm == null) { result.done(false, null); return; }
        Sensor prox = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        Sensor acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);

        final boolean[] finished = {false};
        final Float[] proxVal = {null};
        final float[] z = {Float.NaN};

        SensorEventListener l = new SensorEventListener() {
            @Override public void onSensorChanged(SensorEvent e) {
                if (e.sensor.getType() == Sensor.TYPE_PROXIMITY) proxVal[0] = e.values[0];
                else z[0] = e.values[2];
            }
            @Override public void onAccuracyChanged(Sensor s, int a) { }
        };
        Runnable finish = () -> {
            if (finished[0]) return;
            finished[0] = true;
            sm.unregisterListener(l);
            boolean near = prox != null && proxVal[0] != null
                    && proxVal[0] < Math.min(prox.getMaximumRange(), 3f);
            boolean faceDown = !Float.isNaN(z[0]) && z[0] < -7f;
            if (near) result.done(true, "skipped: phone covered / in pocket");
            else if (faceDown) result.done(true, "skipped: phone face down");
            else result.done(false, null);
        };
        if (prox != null) sm.registerListener(l, prox, SensorManager.SENSOR_DELAY_FASTEST, h);
        if (acc != null) sm.registerListener(l, acc, SensorManager.SENSOR_DELAY_GAME, h);
        h.postDelayed(finish, 450);
    }
}
