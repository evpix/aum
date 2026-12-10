package ru.evpix.aum;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.PowerManager;

/**
 * Self-rearming watchdog alarm. OEM battery managers (MIUI, EMUI…) kill the
 * monitoring service and defer manifest receivers; the system, however,
 * still delivers AlarmManager alarms — setExactAndAllowWhileIdle /
 * setAndAllowWhileIdle fire even in Doze. Every interval the watchdog:
 *   1. re-arms itself,
 *   2. restarts the monitoring service if the ROM killed it,
 *   3. reconciles the installed set with the stored snapshot, recording and
 *      notifying about anything the receivers missed.
 * So the worst-case gap between a missed change and its record is one
 * interval, whatever the ROM did to the process. The JobScheduler task
 * stays as an additional, reboot-persistent backup.
 */
public class WatchdogReceiver extends BroadcastReceiver {

    static final String ACTION = "ru.evpix.aum.action.WATCHDOG";

    static void schedule(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            long at = System.currentTimeMillis() + Prefs.intervalMin(ctx) * 60_000L;
            PendingIntent pi = pi(ctx);
            // Exact alarms need SCHEDULE_EXACT_ALARM on Android 12+; without
            // it (off by default on Android 14+) fall back to the inexact
            // while-idle variant, which still fires in Doze windows.
            boolean exact = true;
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    exact = am.canScheduleExactAlarms();
                } catch (Throwable t) {
                    exact = false;
                }
            }
            // RTC_WAKEUP: the check must run on time even when the device
            // sleeps; Doze throttles it to one fire per 9 minutes, which the
            // 15+ minute interval fits into.
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Throwable t) {
            // never crash — the JobScheduler reconciliation stays as a backup
        }
    }

    private static PendingIntent pi(Context ctx) {
        Intent i = new Intent(ctx, WatchdogReceiver.class).setAction(ACTION);
        // explicit intent — works without an intent-filter, receiver is own
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, 0, i, flags);
    }

    @Override
    public void onReceive(final Context ctx, Intent intent) {
        final PendingResult pr = goAsync();
        new Thread() {
            @Override
            public void run() {
                PowerManager.WakeLock wl = Wake.hold(ctx);
                try {
                    schedule(ctx);             // re-arm first of all
                    MonitorService.start(ctx); // bring the service back if killed
                    Reconciler.reconcile(ctx, true); // catch missed changes
                } catch (Throwable t) {
                    // never crash
                } finally {
                    Wake.drop(wl);
                    pr.finish();
                }
            }
        }.start();
    }
}
