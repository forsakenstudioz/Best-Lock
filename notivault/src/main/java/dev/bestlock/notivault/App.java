package dev.bestlock.notivault;

import android.app.Application;

/** Starts the bug-report log before anything else runs. */
public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        DiagLog.init(this);
    }
}