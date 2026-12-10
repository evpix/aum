package ru.evpix.aum;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

/**
 * Usage access ("Данные об использовании") — the special permission that lets
 * us read usage data. Checked through AppOpsManager, granted by the user in
 * the system screen ACTION_USAGE_ACCESS_SETTINGS.
 */
public final class UsageAccess {

    private UsageAccess() {}

    /** Special access granted? (PACKAGE_USAGE_STATS is an AppOps permission.) */
    public static boolean granted(Context c) {
        try {
            AppOpsManager aom = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            if (aom == null) return false;
            int mode = aom.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), c.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Opens the system "Usage access" screen for the user to grant it. */
    public static void request(Context c) {
        try {
            c.startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            // very rare: no such settings screen on this ROM
        }
    }
}
