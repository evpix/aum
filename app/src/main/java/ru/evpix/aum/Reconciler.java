package ru.evpix.aum;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Rebuilds the truth after gaps: package broadcasts are not delivered while
 * the process is dead, so the installed set is compared with the stored
 * snapshot and "missed" events are recorded.
 *
 * Additionally, on the first run the full install/update history is
 * reconstructed from PackageInfo.firstInstallTime / lastUpdateTime — so the
 * list is populated immediately, not only with future events.
 */
public final class Reconciler {

    private static final String SKIP_PKG = "android"; // the OS itself, noise

    /** Serializes ALL snapshot-diff work — reconciles, the light poll and
     *  the live broadcast handlers — so two concurrent writers can neither
     *  interleave (double retro rows) nor race the snapshot updates. */
    static final Object LOCK = new Object();

    /** Live changes are recorded by the broadcast handlers within this
     *  window; the poll skips what they have just recorded. */
    private static final long DEDUP_MS = 60_000L;

    private Reconciler() {}

    /**
     * One-time backfill after the DB upgrade to v2: the installer of the
     * currently installed packages is written into the snapshot rows, so the
     * events recorded by the previous version (installer column NULL, filled
     * from the snapshot by COALESCE) show "installed from" too. Runs once;
     * removed apps keep "unknown" — there is nothing to ask the system for.
     */
    static void backfillInstallers(Context ctx) {
        synchronized (LOCK) {
            Db db = Db.get(ctx);
            if (db.installerBackfillDone()) return;
            List<PackageInfo> cur;
            try {
                cur = ctx.getPackageManager().getInstalledPackages(0);
            } catch (Throwable t) {
                return; // retried on the next process start
            }
            Map<String, Db.SnapRow> snap = db.getSnapshot();
            boolean changed = false;
            for (PackageInfo pi : cur) {
                Db.SnapRow s = snap.get(pi.packageName);
                if (s == null) continue; // not tracked
                String inst = PkgInfo.installerOf(ctx, pi.packageName);
                if (inst != null && !inst.equals(s.installer)) {
                    db.upsertSnapshot(s.pkg, s.app, s.ver, s.icon, inst);
                    changed = true;
                }
            }
            db.setInstallerBackfillDone();
            if (changed) WidgetProvider.notifyData(ctx);
        }
    }

    /** Runs on a background thread. */
    static void reconcile(final Context ctx, final boolean withNotifications) {
        synchronized (LOCK) {
            final Db db = Db.get(ctx);
            if (!db.baselineDone()) {
                baseline(ctx, db);
                db.setLastSeen(System.currentTimeMillis());
                WidgetProvider.notifyData(ctx); // first-run history → widget
                return;
            }

            // Upgrade from an earlier version: snapshot exists, retro history not.
            if (!db.retroDone()) {
                retroHistory(ctx, db);
            }

            List<PackageInfo> cur;
            try {
                cur = ctx.getPackageManager().getInstalledPackages(0);
            } catch (Throwable t) {
                return;
            }
            long now = System.currentTimeMillis();
            long gapStart = Math.max(db.getLastSeen(), now - 30L * 24 * 60 * 60 * 1000);
            List<EventRow> missed = diffInstalled(ctx, db, cur);

            if (!missed.isEmpty() && UsageAccess.granted(ctx)) {
                refineWithUsageData(ctx, missed, gapStart, now);
            }

            for (EventRow e : missed) {
                long ts = e.ts > 0 ? e.ts : now; // refined from usage data, if available
                e.id = db.insertEventAt(e.type, ts, e.pkg, e.app, e.oldVer, e.newVer,
                        e.icon, e.installer);
                if (withNotifications) Notifier.notifyEvent(ctx, e);
            }
            if (!missed.isEmpty()) {
                MonitorBus.notifyChanged();
                WidgetProvider.notifyData(ctx); // home-screen widget
            }
            db.setLastSeen(now);
        }
    }

    /**
     * The polling path of MonitorService: a light snapshot diff without the
     * usage-stats refinement — every few seconds while the list is open,
     * every 30 seconds in the background. Catches installs, updates and
     * removals even on ROMs that defer every broadcast to the app: reading
     * PackageManager cannot be blocked. Runs on a background thread.
     */
    static void quickReconcile(Context ctx) {
        synchronized (LOCK) {
            Db db = Db.get(ctx);
            if (!db.baselineDone()) return;
            List<PackageInfo> cur;
            try {
                cur = ctx.getPackageManager().getInstalledPackages(0);
            } catch (Throwable t) {
                return;
            }
            long now = System.currentTimeMillis();
            List<EventRow> missed = diffInstalled(ctx, db, cur);
            boolean changed = false;
            for (EventRow e : missed) {
                // a live broadcast handler may have just recorded the same
                // change — keep a single event
                if (db.hasEvent(e.pkg, e.type, now - DEDUP_MS, now + DEDUP_MS)) continue;
                e.id = db.insertEventAt(e.type, now, e.pkg, e.app, e.oldVer, e.newVer,
                        e.icon, e.installer);
                Notifier.notifyEvent(ctx, e);
                changed = true;
            }
            if (changed) {
                MonitorBus.notifyChanged();
                WidgetProvider.notifyData(ctx); // home-screen widget
            }
        }
    }

    /**
     * Diffs the installed set against the stored snapshot, updates the
     * snapshot and returns the corresponding events (ts is left unset — the
     * caller decides: "now", or a refined time from the usage data).
     */
    private static List<EventRow> diffInstalled(Context ctx, Db db, List<PackageInfo> cur) {
        Map<String, Db.SnapRow> snap = db.getSnapshot();
        List<EventRow> missed = new ArrayList<EventRow>();

        for (PackageInfo pi : cur) {
            Db.SnapRow s = snap.remove(pi.packageName);
            String ver = PkgInfo.versionOf(pi);
            if (ver == null || SKIP_PKG.equals(pi.packageName)) continue;
            if (s == null) {
                String app = PkgInfo.labelOf(ctx, pi.packageName);
                byte[] icon = PkgInfo.iconPng(ctx, pi);
                String inst = PkgInfo.installerOf(ctx, pi.packageName);
                db.upsertSnapshot(pi.packageName, app, ver, icon, inst);
                missed.add(mk(EventRow.TYPE_INSTALLED, pi.packageName, app, null, ver, icon, inst));
            } else if (!ver.equals(s.ver)) {
                String app = PkgInfo.labelOf(ctx, pi.packageName);
                byte[] icon = PkgInfo.iconPng(ctx, pi);
                String inst = PkgInfo.installerOf(ctx, pi.packageName);
                db.upsertSnapshot(pi.packageName, app, ver, icon, inst);
                missed.add(mk(EventRow.TYPE_UPDATED, pi.packageName, app, s.ver, ver, icon, inst));
            }
        }
        // Everything left in the snapshot is gone now — the installer is no
        // longer queryable, so it is taken from the snapshot row.
        for (Db.SnapRow s : snap.values()) {
            if (SKIP_PKG.equals(s.pkg)) continue;
            db.deleteSnapshot(s.pkg);
            missed.add(mk(EventRow.TYPE_REMOVED, s.pkg, s.app, s.ver, null, s.icon, s.installer));
        }
        return missed;
    }

    /**
     * Reads the "Данные об использовании" (usage data) via UsageStatsManager.
     * A package cannot be used
     * before it is installed, so the first usage event in the gap window
     * gives a much better estimate of when a missed install/update happened
     * than "just now".
     */
    private static void refineWithUsageData(Context ctx, List<EventRow> missed,
                                            long gapStart, long now) {
        try {
            UsageStatsManager usm = (UsageStatsManager)
                    ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return;
            UsageEvents evts = usm.queryEvents(gapStart, now);
            if (evts == null) return;
            UsageEvents.Event e = new UsageEvents.Event();
            List<String> seen = new ArrayList<String>();
            List<Long> firstUse = new ArrayList<Long>();
            while (evts.getNextEvent(e)) {
                // ACTIVITY_RESUMED (== MOVE_TO_FOREGROUND): the user opened the app
                if (e.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED
                        && e.getTimeStamp() > 0 && !TextUtils.isEmpty(e.getPackageName())) {
                    int idx = seen.indexOf(e.getPackageName());
                    if (idx < 0) {
                        seen.add(e.getPackageName());
                        firstUse.add(e.getTimeStamp());
                    } else if (e.getTimeStamp() < firstUse.get(idx)) {
                        firstUse.set(idx, e.getTimeStamp());
                    }
                }
            }
            for (EventRow r : missed) {
                // Only meaningful for installs: an app cannot be used before it
                // is installed, so its first use is a close upper bound of the
                // install time. Updates/removals have no such bound.
                if (r.type == EventRow.TYPE_INSTALLED) {
                    int idx = seen.indexOf(r.pkg);
                    if (idx >= 0) {
                        long f = firstUse.get(idx);
                        if (r.ts <= 0 || r.ts > f) r.ts = f;
                        r.fromUsageData = true;
                    }
                }
            }
        } catch (Throwable t) {
            // usage data unavailable — keep the reconciliation timestamps
        }
    }

    private static EventRow mk(int type, String pkg, String app, String ov, String nv,
                               byte[] icon, String installer) {
        EventRow e = new EventRow();
        e.type = type;
        e.pkg = pkg;
        e.app = app;
        e.oldVer = ov;
        e.newVer = nv;
        e.icon = icon;
        e.installer = installer;
        return e;
    }

    /**
     * First run: snapshot everything that is already installed and rebuild the
     * full install/update history from PackageInfo times, silently (no
     * notifications, no noise).
     */
    private static void baseline(Context ctx, Db db) {
        List<PackageInfo> cur;
        try {
            cur = ctx.getPackageManager().getInstalledPackages(0);
        } catch (Throwable t) {
            return;
        }
        for (PackageInfo pi : cur) {
            String ver = PkgInfo.versionOf(pi);
            if (ver == null || SKIP_PKG.equals(pi.packageName)) continue;
            db.upsertSnapshot(pi.packageName, PkgInfo.labelOf(ctx, pi.packageName), ver,
                    PkgInfo.iconPng(ctx, pi), PkgInfo.installerOf(ctx, pi.packageName));
        }
        db.setBaselineDone();
        retroHistory(ctx, db);
    }

    /** Retroactive install/update history from the system package data. */
    private static void retroHistory(Context ctx, Db db) {
        List<PackageInfo> cur;
        try {
            cur = ctx.getPackageManager().getInstalledPackages(0);
        } catch (Throwable t) {
            return;
        }
        // ±2 minutes: a live event recorded earlier (by this version or by the
        // previous one) is the same change — do not duplicate it
        final long win = 2 * 60_000L;
        for (PackageInfo pi : cur) {
            if (SKIP_PKG.equals(pi.packageName)) continue;
            String app = PkgInfo.labelOf(ctx, pi.packageName);
            String ver = PkgInfo.versionOf(pi);
            String inst = PkgInfo.installerOf(ctx, pi.packageName);
            if (pi.firstInstallTime > 0
                    && !db.hasEvent(pi.packageName, EventRow.TYPE_INSTALLED,
                            pi.firstInstallTime - win, pi.firstInstallTime + win)) {
                db.insertEventAt(EventRow.TYPE_INSTALLED, pi.firstInstallTime,
                        pi.packageName, app, null, ver, null, inst);
            }
            if (pi.lastUpdateTime > pi.firstInstallTime + 60_000L
                    && !db.hasEvent(pi.packageName, EventRow.TYPE_UPDATED,
                            pi.lastUpdateTime - win, pi.lastUpdateTime + win)) {
                db.insertEventAt(EventRow.TYPE_UPDATED, pi.lastUpdateTime,
                        pi.packageName, app, null, ver, null, inst);
            }
        }
        db.setRetroDone();
    }
}
