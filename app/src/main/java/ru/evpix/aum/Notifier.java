package ru.evpix.aum;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.os.Build;

/** Posts one system notification per recorded event. */
public final class Notifier {

    public static final String CHANNEL_EVENTS = "events";
    public static final String CHANNEL_MONITOR = "monitoring";

    private Notifier() {}

    public static void ensureChannels(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_EVENTS,
                c.getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription(c.getString(R.string.channel_desc));
        nm.createNotificationChannel(ch);

        // The persistent notification of the monitoring foreground service.
        // IMPORTANCE_MIN: Android requires a foreground service to show a
        // notification, but at minimal importance it never appears in the
        // status bar, makes no sound and no heads-up — only a collapsed
        // entry in the silent section of the drawer. This is the closest to
        // "removed" the platform allows while keeping the service alive.
        NotificationChannel mon = new NotificationChannel(CHANNEL_MONITOR,
                c.getString(R.string.channel_monitor_name),
                NotificationManager.IMPORTANCE_MIN);
        mon.setDescription(c.getString(R.string.channel_monitor_desc));
        mon.setShowBadge(false);
        nm.createNotificationChannel(mon);
    }

    /** Persistent notification shown by MonitorService while tracking runs. */
    public static Notification buildMonitorNotification(Context c) {
        return new Notification.Builder(c, CHANNEL_MONITOR)
                .setSmallIcon(R.drawable.ic_stat_update)
                .setContentTitle(c.getString(R.string.notif_monitor_title))
                .setContentText(c.getString(R.string.notif_monitor_text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setColor(c.getColor(R.color.accent))
                .setContentIntent(PendingIntent.getActivity(c, 0,
                        new Intent(c, MainActivity.class),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .build();
    }

    public static void notifyEvent(Context c, EventRow e) {
        // per-type toggles from the settings screen
        if (!Prefs.notifyType(c, e.type)) return;

        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 33
                && c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return; // events are still stored, just without a notification
        }

        String title;
        switch (e.type) {
            case EventRow.TYPE_UPDATED:
                title = c.getString(R.string.notif_title_updated, e.app);
                break;
            case EventRow.TYPE_REMOVED:
                title = c.getString(R.string.notif_title_removed, e.app);
                break;
            default:
                title = c.getString(R.string.notif_title_installed, e.app);
                break;
        }

        String text = textFor(c, e);

        Notification.Builder b = new Notification.Builder(c, CHANNEL_EVENTS)
                .setSmallIcon(R.drawable.ic_stat_update)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setColor(c.getColor(R.color.accent))
                .setContentIntent(PendingIntent.getActivity(c, 0,
                        new Intent(c, MainActivity.class),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        Bitmap icon = PkgInfo.decode(e.icon);
        if (icon != null) b.setLargeIcon(Icon.createWithBitmap(icon));
        nm.notify((int) e.id, b.build());
    }

    private static String textFor(Context c, EventRow e) {
        switch (e.type) {
            case EventRow.TYPE_UPDATED:
                if (e.oldVer != null && e.newVer != null)
                    return c.getString(R.string.notif_text_updated, e.oldVer, e.newVer);
                if (e.newVer != null) return c.getString(R.string.notif_text_installed, e.newVer);
                return e.pkg;
            case EventRow.TYPE_REMOVED:
                if (e.oldVer != null)
                    return c.getString(R.string.notif_text_removed, e.oldVer);
                return e.pkg;
            default:
                if (e.newVer != null) return c.getString(R.string.notif_text_installed, e.newVer);
                return e.pkg;
        }
    }
}
