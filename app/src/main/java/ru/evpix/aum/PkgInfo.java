package ru.evpix.aum;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;

import java.io.ByteArrayOutputStream;

/** Helpers to read package label / version / icon. */
final class PkgInfo {

    private PkgInfo() {}

    /** Human readable version string ("1.2.3"), falls back to the internal code. */
    static String versionOf(PackageInfo pi) {
        if (pi.versionName != null) return pi.versionName;
        return String.valueOf(android.os.Build.VERSION.SDK_INT >= 28
                ? pi.getLongVersionCode() : pi.versionCode);
    }

    static String versionOf(Context ctx, String pkg) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(pkg, 0);
            return versionOf(pi);
        } catch (Exception e) {
            return null;
        }
    }

    static String labelOf(Context ctx, String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            CharSequence l = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            return l != null ? l.toString() : pkg;
        } catch (Exception e) {
            return pkg;
        }
    }

    /**
     * Raw installer package of an app — "where it was installed from":
     * com.android.vending (Google Play), a file manager that opened an APK,
     * com.android.shell (adb install)… or null when unknown.
     *
     * API 30+: InstallSourceInfo, preferring the initiating package (the app
     * that started the install — the store or the file manager), falling back
     * to the installing one. Below 30: the legacy getInstallerPackageName.
     */
    static String installerOf(Context ctx, String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.content.pm.InstallSourceInfo isi = pm.getInstallSourceInfo(pkg);
                if (isi == null) return null;
                String s = isi.getInitiatingPackageName();
                if (s == null) s = isi.getInstallingPackageName();
                return s;
            }
            @SuppressWarnings("deprecation")
            String s = pm.getInstallerPackageName(pkg);
            return s;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Human label of an installer package: known stores get their names
     * (Google Play, AppGallery, Galaxy Store…), any other installer (a file
     * manager, a browser sharing an APK…) gets its own app label, unknown
     * ones fall back to the raw package name.
     */
    static String installerLabel(Context ctx, String installer) {
        if (installer == null || installer.isEmpty())
            return ctx.getString(R.string.installer_unknown);
        if ("com.android.vending".equals(installer))
            return ctx.getString(R.string.src_google_play);
        if ("com.google.android.packageinstaller".equals(installer)
                || "com.android.packageinstaller".equals(installer))
            return ctx.getString(R.string.src_apk);
        if ("com.android.shell".equals(installer))
            return ctx.getString(R.string.src_adb);
        if ("com.amazon.venezia".equals(installer))
            return ctx.getString(R.string.src_amazon);
        if ("com.huawei.appmarket".equals(installer))
            return ctx.getString(R.string.src_appgallery);
        if ("com.sec.android.app.samsungapps".equals(installer))
            return ctx.getString(R.string.src_galaxy_store);
        if ("com.xiaomi.mipicks".equals(installer))
            return ctx.getString(R.string.src_getapps);
        // not a known store: the installer is another app — a file manager
        // that opened the APK, a nearby share… show its own label
        return labelOf(ctx, installer);
    }

    /** Render the app icon into a PNG blob (64dp), or null if unavailable. */
    static byte[] iconPng(Context ctx, String pkg) {
        try {
            Drawable d = ctx.getPackageManager().getApplicationIcon(pkg);
            if (d == null) return null;
            float dp = ctx.getResources().getDisplayMetrics().density;
            int px = Math.round(64 * dp);
            Bitmap bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(bmp);
            d.setBounds(0, 0, px, px);
            d.draw(cv);
            ByteArrayOutputStream bos = new ByteArrayOutputStream(8 * 1024);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, bos);
            bmp.recycle();
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    /** iconPng from an already loaded PackageInfo (avoids extra lookups on baseline). */
    static byte[] iconPng(Context ctx, PackageInfo pi) {
        return iconPng(ctx, pi.packageName);
    }

    static Bitmap decode(byte[] blob) {
        if (blob == null) return null;
        try {
            return android.graphics.BitmapFactory.decodeByteArray(blob, 0, blob.length);
        } catch (Throwable t) {
            return null;
        }
    }
}
