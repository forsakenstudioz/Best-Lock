package dev.bestlock.notifall;

import android.app.Application;

/** Starts the bug-report log and the screen watcher before anything else runs. */
public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        DiagLog.init(this);
        Rain.init(this);
    }
}