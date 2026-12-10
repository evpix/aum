package ru.evpix.aum;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

/**
 * System package lifecycle broadcasts: PACKAGE_ADDED / PACKAGE_REMOVED /
 * PACKAGE_REPLACED (+ PACKAGE_FULLY_REMOVED on Android 14+) — the primary
 * source of events.
 *
 * Two delivery paths, one handler:
 *  - the manifest receiver — catches broadcasts even when the process was
 *    dead (the system starts the process for them),
 *  - the runtime receiver inside MonitorService — while the foreground
 *    service keeps the process alive, broadcasts are delivered to it
 *    instantly, without depending on manifest dispatch, which OEM battery
 *    managers (MIUI, EMUI…) are known to defer.
 * Both paths can fire for the same broadcast, so the handlers deduplicate
 * by (package, event type, time window) — a single event is kept.
 *
 * During an update the system sends REMOVED and ADDED with EXTRA_REPLACING=true
 * first, then PACKAGE_REPLACED; the intermediate broadcasts are ignored and one
 * clean "updated" event is kept.
 */
public class PackageEventReceiver extends BroadcastReceiver {

    /** Duplicate window for the (package, type) check — both delivery paths
     *  fire within a second of each other; real changes are never this close. */
    private static final long DEDUP_MS = 60_000L;

    @Override
    public void onReceive(final Context ctx, final Intent intent) {
        dispatch(ctx, intent, goAsync());
    }

    /** Shared entry point for the manifest receiver and for the runtime
     *  receiver of MonitorService (which passes pr == null). */
    static void dispatch(final Context ctx, final Intent intent, final PendingResult pr) {
        final String action = intent != null ? intent.getAction() : null;
        Uri data = intent != null ? intent.getData() : null;
        if (action == null || data == null || !"package".equals(data.getScheme())) {
            if (pr != null) pr.finish();
            return;
        }
        final String pkg = data.getSchemeSpecificPart();
        final boolean replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false);

        // live diagnostics: shows in the settings screen which path works
        Diag.lastBroadcast = action;
        Diag.lastBroadcastAt = System.currentTimeMillis();

        new Thread() {
            @Override
            public void run() {
                android.os.PowerManager.WakeLock wl = Wake.hold(ctx);
                try {
                    // under the same lock as the reconciles and the poll:
                    // the snapshot check-then-write must not interleave
                    synchronized (Reconciler.LOCK) {
                        if (Intent.ACTION_PACKAGE_ADDED.equals(action)) handleAdded(ctx, pkg, replacing);
                        else if (Intent.ACTION_PACKAGE_REMOVED.equals(action)) handleRemoved(ctx, pkg, replacing);
                        else if (Intent.ACTION_PACKAGE_FULLY_REMOVED.equals(action)) handleRemoved(ctx, pkg, false);
                        else if (Intent.ACTION_PACKAGE_REPLACED.equals(action)) handleReplaced(ctx, pkg);
                    }
                } catch (Throwable t) {
                    // never crash the system process — but never hide it either
                    Diag.lastError = action + ": " + t;
                } finally {
                    Wake.drop(wl);
                    if (pr != null) pr.finish();
                }
            }
        }.start();
    }

    /** Was the same (package, type) event just recorded? The manifest and the
     *  runtime receiver both fire for one broadcast — keep a single event. */
    private static boolean duplicate(Context ctx, String pkg, int type) {
        long now = System.currentTimeMillis();
        return Db.get(ctx).hasEvent(pkg, type, now - DEDUP_MS, now + DEDUP_MS);
    }

    private static void handleAdded(Context ctx, String pkg, boolean replacing) {
        if (replacing) return; // will be followed by PACKAGE_REPLACED
        Db db = Db.get(ctx);
        if (!db.baselineDone()) return; // events before first snapshot are noise
        if (duplicate(ctx, pkg, EventRow.TYPE_INSTALLED)) return;

        String app = PkgInfo.labelOf(ctx, pkg);
        String ver = PkgInfo.versionOf(ctx, pkg);
        byte[] icon = PkgInfo.iconPng(ctx, pkg);
        String inst = PkgInfo.installerOf(ctx, pkg);
        db.upsertSnapshot(pkg, app, ver, icon, inst);

        EventRow e = new EventRow();
        e.type = EventRow.TYPE_INSTALLED;
        e.pkg = pkg;
        e.app = app;
        e.newVer = ver;
        e.icon = icon;
        e.installer = inst;
        e.id = db.insertEvent(e.type, e.pkg, e.app, e.oldVer, e.newVer, e.icon, e.installer);
        Notifier.notifyEvent(ctx, e);
        MonitorBus.notifyChanged(); // refresh the open list right away
        WidgetProvider.notifyData(ctx); // …and the home-screen widget
    }

    private static void handleRemoved(Context ctx, String pkg, boolean replacing) {
        if (replacing) return; // part of an update
        Db db = Db.get(ctx);
        if (!db.baselineDone()) return;
        if (duplicate(ctx, pkg, EventRow.TYPE_REMOVED)) return;

        Db.SnapRow s = db.getSnapshot(pkg);
        String app = s != null ? s.app : pkg;
        String ver = s != null ? s.ver : null;
        byte[] icon = s != null ? s.icon : null;
        String inst = s != null ? s.installer : null; // app is gone — from the snapshot
        db.deleteSnapshot(pkg);

        EventRow e = new EventRow();
        e.type = EventRow.TYPE_REMOVED;
        e.pkg = pkg;
        e.app = app;
        e.oldVer = ver; // last known version
        e.icon = icon;
        e.installer = inst;
        e.id = db.insertEvent(e.type, e.pkg, e.app, e.oldVer, e.newVer, e.icon, e.installer);
        Notifier.notifyEvent(ctx, e);
        MonitorBus.notifyChanged(); // refresh the open list right away
        WidgetProvider.notifyData(ctx); // …and the home-screen widget
    }

    private static void handleReplaced(Context ctx, String pkg) {
        Db db = Db.get(ctx);
        if (!db.baselineDone()) return;
        if (duplicate(ctx, pkg, EventRow.TYPE_UPDATED)) return;

        Db.SnapRow s = db.getSnapshot(pkg);
        // old from the snapshot, new from the system — "old → new"
        String old = s != null ? s.ver : null;
        String app = PkgInfo.labelOf(ctx, pkg);
        String nv = PkgInfo.versionOf(ctx, pkg);
        byte[] icon = PkgInfo.iconPng(ctx, pkg);
        String inst = PkgInfo.installerOf(ctx, pkg);
        db.upsertSnapshot(pkg, app, nv, icon, inst);

        EventRow e = new EventRow();
        e.type = EventRow.TYPE_UPDATED;
        e.pkg = pkg;
        e.app = app;
        e.oldVer = old;
        e.newVer = nv;
        e.icon = icon;
        e.installer = inst;
        e.id = db.insertEvent(e.type, e.pkg, e.app, e.oldVer, e.newVer, e.icon, e.installer);
        Notifier.notifyEvent(ctx, e);
        MonitorBus.notifyChanged(); // refresh the open list right away
        WidgetProvider.notifyData(ctx); // …and the home-screen widget
    }
}
