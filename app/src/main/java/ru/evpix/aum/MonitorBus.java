package ru.evpix.aum;

import android.os.Handler;
import android.os.Looper;

/**
 * Tiny in-process bus: when an event is recorded while the list is open,
 * MainActivity refreshes immediately instead of waiting for the next onResume.
 */
public final class MonitorBus {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Runnable listener;

    private MonitorBus() {}

    public static void setListener(Runnable r) {
        listener = r;
    }

    /** Call from any thread after new events were written to the DB. */
    public static void notifyChanged() {
        Runnable l = listener;
        if (l != null) MAIN.post(l);
    }
}
