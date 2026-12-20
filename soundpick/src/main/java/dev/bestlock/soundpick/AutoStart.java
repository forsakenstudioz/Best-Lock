package dev.bestlock.soundpick;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

/**
 * After the phone restarts (or SoundPick updates), start the helper again by itself, in a short
 * foreground service. If that fails (no Wi-Fi yet...), a job retries a few times.
 */
public class AutoStart extends BroadcastReceiver {

    private static final int RETRY = 41, KEEP_ALIVE = 42;

    @Override
    public void onReceive(Context c, Intent i) {
        if (!Starter.autoStart(c)) return;
        scheduleKeepAlive(c);
        if (!StartService.start(c, false)) retryLater(c);
    }

    /** Wireless debugging needs Wi-Fi: wait for an unmetered network (Wi-Fi), then retry, backing off. */
    static void retryLater(Context c) {
        c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(RETRY, new ComponentName(c, Job.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setMinimumLatency(20_000)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build());
    }

    /** Every few days: reconnect briefly so Android doesn't forget the pairing (it does after 7 unused days). */
    static void scheduleKeepAlive(Context c) {
        if (!Starter.paired(c)) return;
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(KEEP_ALIVE) != null) return;
        js.schedule(new JobInfo.Builder(KEEP_ALIVE, new ComponentName(c, Job.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setPeriodic(3L * 24 * 3600 * 1000)
                .setPersisted(true)
                .build());
    }

    public static class Job extends JobService {
        private static int tries;

        @Override
        public boolean onStartJob(JobParameters params) {
            boolean keepAlive = params.getJobId() == KEEP_ALIVE;
            new Thread(() -> {
                String err = Starter.start(getApplicationContext(),
                        t -> android.util.Log.i("SoundPick", "job: " + t), keepAlive);
                android.util.Log.i("SoundPick", "job result: " + (err == null ? "ok" : err));
                if (err == null) {
                    tries = 0;
                    Helper.changed();
                }
                jobFinished(params, !keepAlive && err != null && ++tries < 12);
            }).start();
            return true;
        }

        @Override
        public boolean onStopJob(JobParameters params) {
            return true;
        }
    }
}
