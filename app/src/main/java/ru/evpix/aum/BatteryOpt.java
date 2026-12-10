package ru.evpix.aum;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.Settings;

/**
 * Battery optimization: with it active the system (especially MIUI, EMUI and
 * other aggressive OEM ROMs) may kill the app and defer package broadcasts —
 * the user is asked to exempt the monitor so background tracking runs non-stop.
 */
public final class BatteryOpt {

    private BatteryOpt() {}

    /** Is this app exempted from battery optimizations? */
    public static boolean isIgnoring(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
        } catch (Throwable t) {
            return true; // do not nag if the check itself failed
        }
    }

    /** Shows the system dialog "Allow app to ignore battery optimizations?" */
    public static void request(Activity a) {
        try {
            a.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + a.getPackageName())));
        } catch (Throwable t) {
            // ROM without the direct dialog — open the exemption list instead
            try {
                a.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable t2) {
                // nothing more we can do; the settings screen keeps the reminder
            }
        }
    }
}
