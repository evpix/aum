package ru.evpix.aum;

import android.app.Application;

/** Creates the notification channel, runs the first-launch baseline and
 *  schedules the periodic reconciliation job. */
public class App extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        Notifier.ensureChannels(this);
        ReconcileJob.schedule(this);
        WatchdogReceiver.schedule(this); // alarm watchdog: restarts tracking
                                         // and reconciles gaps even after the
                                         // ROM killed the process
        MonitorService.start(this); // works when the process is in the foreground,
                                    // silently skipped in the background on Android 12+
        new Thread() {
            @Override
            public void run() {
                try {
                    Reconciler.backfillInstallers(App.this); // v2 upgrade: sources for old events
                    Reconciler.reconcile(App.this, false);
                } catch (Throwable t) {
                    Diag.lastError = "reconcile: " + t; // visible in settings
                }
            }
        }.start();
    }
}
