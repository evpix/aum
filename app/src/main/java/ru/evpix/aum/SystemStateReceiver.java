package ru.evpix.aum;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * BOOT_COMPLETED / MY_PACKAGE_REPLACED: package broadcasts are not sticky, so
 * changes that happened while the process was dead are recovered by comparing
 * the installed set with the stored snapshot.
 */
public class SystemStateReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(final Context ctx, final Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;

        final boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action);
        final PendingResult pr = goAsync();
        new Thread() {
            @Override
            public void run() {
                android.os.PowerManager.WakeLock wl = Wake.hold(ctx);
                try {
                    // Restart the constant monitoring service first — on many
                    // ROMs (and always below Android 12) a service may be
                    // started right from BOOT_COMPLETED.
                    MonitorService.start(ctx);
                    // Re-arm the watchdog alarm: it restarts the service and
                    // reconciles missed changes even if this receiver is the
                    // only thing the ROM lets through.
                    WatchdogReceiver.schedule(ctx);
                    // After boot — notify about recovered events; after our own
                    // update — silently, to avoid noise right after installing.
                    Reconciler.reconcile(ctx, boot);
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
