package ru.evpix.aum;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Local storage: the event history and a snapshot of the currently installed
 * packages (label + version + icon + installer), used to compute "old -> new"
 * versions, to tell where each app was installed from and to reconstruct
 * events missed while the process was dead.
 *
 * All methods are synchronized: they are called from broadcast receivers and
 * from the UI thread's worker threads.
 */
public class Db extends SQLiteOpenHelper {

    /** Keep at most this many events, oldest are trimmed automatically. */
    private static final int MAX_EVENTS = 2000;

    private static Db sInst;

    public static synchronized Db get(Context c) {
        if (sInst == null) sInst = new Db(c.getApplicationContext());
        return sInst;
    }

    private Db(Context c) {
        super(c, "history.db", null, 2);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE events(_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + " ts INTEGER NOT NULL, pkg TEXT NOT NULL, app TEXT NOT NULL,"
                + " type INTEGER NOT NULL, over TEXT, nver TEXT, icon BLOB,"
                + " installer TEXT)");
        db.execSQL("CREATE TABLE snapshot(pkg TEXT PRIMARY KEY, app TEXT NOT NULL,"
                + " ver TEXT NOT NULL, icon BLOB, installer TEXT)");
        db.execSQL("CREATE TABLE meta(k TEXT PRIMARY KEY, v TEXT)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int o, int n) {
        // v2: the installer package ("installed from") on events and snapshot.
        if (o < 2) {
            try {
                db.execSQL("ALTER TABLE events ADD COLUMN installer TEXT");
            } catch (Throwable t) { /* column already there */ }
            try {
                db.execSQL("ALTER TABLE snapshot ADD COLUMN installer TEXT");
            } catch (Throwable t) { /* column already there */ }
        }
    }

    // ---- meta ----

    public synchronized boolean baselineDone() {
        try {
            return "1".equals(metaGet("baseline_done"));
        } catch (Throwable t) {
            Diag.lastError = "baselineDone: " + t;
            // If the check itself fails, take the diff path — re-running the
            // baseline would rebuild the snapshot and swallow missed changes.
            return true;
        }
    }

    public synchronized void setBaselineDone() {
        metaPut("baseline_done", "1");
    }

    /** Retroactive history from PackageInfo times already generated? */
    public synchronized boolean retroDone() {
        try {
            return "1".equals(metaGet("retro_done"));
        } catch (Throwable t) {
            Diag.lastError = "retroDone: " + t;
            return true; // never re-run the retro history on a failed check
        }
    }

    public synchronized void setRetroDone() {
        metaPut("retro_done", "1");
    }

    /** One-time installer backfill for snapshot rows of an upgraded DB ran? */
    public synchronized boolean installerBackfillDone() {
        return "1".equals(metaGet("installer_backfill_done"));
    }

    public synchronized void setInstallerBackfillDone() {
        metaPut("installer_backfill_done", "1");
    }

    /** Timestamp of the last successful reconciliation — start of the gap
     *  window that UsageStats are queried in when refining missed events. */
    public synchronized long getLastSeen() {
        String v = metaGet("last_seen");
        if (v == null) return 0L;
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    public synchronized void setLastSeen(long ts) {
        metaPut("last_seen", String.valueOf(ts));
    }

    private String metaGet(String k) {
        Cursor c = null;
        try {
            c = getReadableDatabase().query("meta", null, "k=?", new String[]{k}, null, null, null);
            if (c == null || !c.moveToFirst()) return null;
            // Read by NAME: "v" is the second column (k=0, v=1). The original
            // hardcoded c.getString(2) was out of bounds on the two-column
            // meta table — every read after the first write threw, was caught
            // silently and killed all live event recording.
            int i = c.getColumnIndex("v");
            return i >= 0 ? c.getString(i) : null;
        } finally {
            if (c != null) c.close();
        }
    }

    private void metaPut(String k, String v) {
        ContentValues cv = new ContentValues();
        cv.put("k", k);
        cv.put("v", v);
        getWritableDatabase().insertWithOnConflict("meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    // ---- snapshot of installed packages ----

    public static class SnapRow {
        public String pkg, app, ver;
        public byte[] icon;
        /** raw installer package of this app, null if unknown */
        public String installer;

        SnapRow(String p, String a, String v, byte[] i, String inst) {
            pkg = p; app = a; ver = v; icon = i; installer = inst;
        }
    }

    public synchronized void upsertSnapshot(String pkg, String app, String ver,
                                           byte[] icon, String installer) {
        ContentValues cv = new ContentValues();
        cv.put("pkg", pkg);
        cv.put("app", app);
        cv.put("ver", ver);
        cv.put("icon", icon);
        cv.put("installer", installer);
        getWritableDatabase().insertWithOnConflict("snapshot", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized void deleteSnapshot(String pkg) {
        getWritableDatabase().delete("snapshot", "pkg=?", new String[]{pkg});
    }

    public synchronized SnapRow getSnapshot(String pkg) {
        Cursor c = null;
        try {
            c = getReadableDatabase().query("snapshot", null, "pkg=?", new String[]{pkg}, null, null, null);
            if (c != null && c.moveToFirst()) {
                return new SnapRow(pkg, c.getString(1), c.getString(2),
                        c.getBlob(3), c.getString(4));
            }
            return null;
        } finally {
            if (c != null) c.close();
        }
    }

    public synchronized Map<String, SnapRow> getSnapshot() {
        Map<String, SnapRow> m = new HashMap<String, SnapRow>();
        Cursor c = null;
        try {
            c = getReadableDatabase().query("snapshot", null, null, null, null, null, null);
            if (c != null) while (c.moveToNext()) {
                SnapRow r = new SnapRow(c.getString(0), c.getString(1), c.getString(2),
                        c.getBlob(3), c.getString(4));
                m.put(r.pkg, r);
            }
            return m;
        } finally {
            if (c != null) c.close();
        }
    }

    // ---- event history ----

    public synchronized List<EventRow> queryEvents(int typeFilter) {
        return query(typeFilter >= 0 ? " WHERE e.type=" + typeFilter : "", "");
    }

    /** The newest rows for the home-screen widget. */
    public synchronized List<EventRow> queryRecent(int limit) {
        return query("", " LIMIT " + limit);
    }

    /** Shared reader of both the in-app list and the widget: retroactive
     *  rows keep no icon/installer of their own — they are joined in from
     *  the snapshot while the package is still installed. */
    private List<EventRow> query(String where, String limit) {
        List<EventRow> out = new ArrayList<EventRow>();
        Cursor c = null;
        try {
            String q = "SELECT e._id, e.ts, e.pkg, e.app, e.type, e.over, e.nver,"
                    + " COALESCE(e.icon, s.icon), COALESCE(e.installer, s.installer)"
                    + " FROM events e"
                    + " LEFT JOIN snapshot s ON s.pkg = e.pkg"
                    + where
                    + " ORDER BY e.ts DESC, e._id DESC"
                    + limit;
            c = getReadableDatabase().rawQuery(q, null);
            if (c != null) while (c.moveToNext()) {
                EventRow r = new EventRow();
                r.id = c.getLong(0);
                r.ts = c.getLong(1);
                r.pkg = c.getString(2);
                r.app = c.getString(3);
                r.type = c.getInt(4);
                r.oldVer = c.getString(5);
                r.newVer = c.getString(6);
                r.icon = c.getBlob(7);
                r.installer = c.getString(8);
                out.add(r);
            }
            return out;
        } finally {
            if (c != null) c.close();
        }
    }

    /** Total events, for the widget header. */
    public synchronized int countEvents() {
        Cursor c = null;
        try {
            c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM events", null);
            return c != null && c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            if (c != null) c.close();
        }
    }

    public synchronized long insertEvent(int type, String pkg, String app,
                                         String oldVer, String newVer, byte[] icon,
                                         String installer) {
        return insertEventAt(type, System.currentTimeMillis(), pkg, app,
                oldVer, newVer, icon, installer);
    }

    /** Insert with an explicit timestamp (retroactive history from
     *  PackageInfo.firstInstallTime / lastUpdateTime). */
    public synchronized long insertEventAt(int type, long ts, String pkg, String app,
                                           String oldVer, String newVer, byte[] icon,
                                           String installer) {
        ContentValues cv = new ContentValues();
        cv.put("ts", ts);
        cv.put("pkg", pkg);
        cv.put("app", app);
        cv.put("type", type);
        cv.put("over", oldVer);
        cv.put("nver", newVer);
        cv.put("icon", icon);
        cv.put("installer", installer);
        long id = getWritableDatabase().insert("events", null, cv);
        if (id > 0) trim();
        return id;
    }

    /** Keep the table bounded: newest MAX_EVENTS rows stay. */
    private void trim() {
        getWritableDatabase().execSQL("DELETE FROM events WHERE _id NOT IN ("
                + "SELECT _id FROM events ORDER BY ts DESC, _id DESC LIMIT " + MAX_EVENTS + ")");
    }

    /** Does an event of this type for this package already exist in the
     *  [tsLo, tsHi] window? Used to deduplicate the retroactive history
     *  against live events recorded by an earlier app version. */
    public synchronized boolean hasEvent(String pkg, int type, long tsLo, long tsHi) {
        Cursor c = null;
        try {
            c = getReadableDatabase().rawQuery(
                    "SELECT 1 FROM events WHERE pkg=? AND type=? AND ts BETWEEN ? AND ? LIMIT 1",
                    new String[]{pkg, String.valueOf(type),
                            String.valueOf(tsLo), String.valueOf(tsHi)});
            return c != null && c.moveToFirst();
        } finally {
            if (c != null) c.close();
        }
    }

    public synchronized int clearEvents() {
        return getWritableDatabase().delete("events", null, null);
    }
}
