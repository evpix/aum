package ru.evpix.aum;

/** In-memory live diagnostics, shown in the settings screen. All values are
 *  per-process: they reset when the system recycles the process, which is
 *  exactly what makes them useful — they show the current live state. */
final class Diag {

    /** MonitorService is alive. */
    static volatile boolean serviceRunning;
    /** Its runtime package receiver is registered (and with which flags). */
    static volatile boolean receiverRegistered;
    static volatile String receiverFlags = "";
    /** Last completed light poll (PackageManager diff), 0 = never. */
    static volatile long lastPollAt;
    /** Last received package broadcast: action + time, 0 = none yet. */
    static volatile long lastBroadcastAt;
    static volatile String lastBroadcast = "";
    /** Last silently-caught internal error (shown in the settings screen,
     *  so a failure is never invisible again). */
    static volatile String lastError = "";

    private Diag() {}
}
