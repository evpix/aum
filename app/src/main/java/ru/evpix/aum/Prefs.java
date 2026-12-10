package ru.evpix.aum;

import android.content.Context;
import android.content.SharedPreferences;

/** App settings, stored in plain SharedPreferences (no dependencies). */
public final class Prefs {

    private Prefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    // ---- per-event-type notifications ----

    public static boolean notifyType(Context c, int type) {
        switch (type) {
            case EventRow.TYPE_UPDATED: return sp(c).getBoolean("notify_updated", true);
            case EventRow.TYPE_REMOVED: return sp(c).getBoolean("notify_removed", true);
            default: return sp(c).getBoolean("notify_installed", true);
        }
    }

    public static void setNotifyType(Context c, int type, boolean on) {
        String k = type == EventRow.TYPE_UPDATED ? "notify_updated"
                : type == EventRow.TYPE_REMOVED ? "notify_removed" : "notify_installed";
        sp(c).edit().putBoolean(k, on).apply();
    }

    // ---- background check interval ----

    public static int intervalMin(Context c) {
        int v = sp(c).getInt("interval_min", 15);
        return v == 15 || v == 30 || v == 60 ? v : 15;
    }

    public static void setIntervalMin(Context c, int v) {
        sp(c).edit().putInt("interval_min", v).apply();
    }

    // ---- onboarding flags ----

    /** The system battery-optimization dialog was already shown once. */
    public static boolean batteryAsked(Context c) {
        return sp(c).getBoolean("battery_asked", false);
    }

    public static void setBatteryAsked(Context c, boolean v) {
        sp(c).edit().putBoolean("battery_asked", v).apply();
    }
}
