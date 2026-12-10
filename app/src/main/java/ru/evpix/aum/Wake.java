package ru.evpix.aum;

import android.content.Context;
import android.os.PowerManager;

/**
 * Short partial wake locks around background work. When the system spawns
 * the process only to deliver a broadcast, the CPU may fall back asleep
 * mid-processing — the lock keeps it awake for a bounded time instead.
 */
final class Wake {

    private Wake() {}

    /** Acquire a partial wake lock for up to 30 s; may return null. */
    static PowerManager.WakeLock hold(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm == null) return null;
            PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aum:work");
            wl.setReferenceCounted(false);
            wl.acquire(30_000L);
            return wl;
        } catch (Throwable t) {
            return null;
        }
    }

    static void drop(PowerManager.WakeLock wl) {
        if (wl == null) return;
        try {
            wl.release();
        } catch (Throwable t) {
            // ignore — already released
        }
    }
}
