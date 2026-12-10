package ru.evpix.aum;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/**
 * Periodic reconciliation. OEM battery management (MIUI, EMUI…) often defers
 * manifest receivers by 10+ minutes; this job catches such missed changes
 * even without a reboot.
 */
public class ReconcileJob extends JobService {

    private static final int JOB_ID = 1001;

    static void schedule(Context ctx) {
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            long period = Prefs.intervalMin(ctx) * 60_000L; // user-configurable
            JobInfo info = new JobInfo.Builder(JOB_ID,
                    new ComponentName(ctx, ReconcileJob.class))
                    .setPeriodic(period)
                    .setPersisted(true) // survives reboots, needs RECEIVE_BOOT_COMPLETED
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                    .build();
            js.schedule(info);
        } catch (Throwable t) {
            // never crash the app process because of scheduling
        }
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        new Thread() {
            @Override
            public void run() {
                try {
                    Reconciler.reconcile(ReconcileJob.this, true);
                } catch (Throwable t) {
                    // ignore
                } finally {
                    jobFinished(params, false);
                }
            }
        }.start();
        return true; // work continues on the background thread
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false; // the next periodic run will reconcile again
    }
}
