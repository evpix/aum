package ru.evpix.aum;

import android.app.Notification;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Always-on foreground service. While it runs, the process stays alive, and a
 * runtime (context-registered) receiver inside it gets every package
 * broadcast — PACKAGE_ADDED / REPLACED / REMOVED (+ FULLY_REMOVED on Android
 * 14+) — the instant the system sends it. START_STICKY — the system restarts
 * it after a kill.
 *
 * The runtime receiver is registered with RECEIVER_EXPORTED on Android 13+,
 * exactly as the official documentation requires for a receiver listening
 * for broadcasts sent by the system ("use the RECEIVER_EXPORTED flag"). A
 * receiver flagged RECEIVER_NOT_EXPORTED receives only "some" system
 * broadcasts, and on many OEM ROMs (MIUI/HyperOS, One UI…) PACKAGE_* are
 * among those it never receives — that was the bug behind missed live
 * events. PACKAGE_* are protected broadcasts (only the system may send
 * them), so an exported receiver cannot be spoofed by other apps.
 *
 * Broadcast dispatch aside, the service also runs a light poll — a
 * PackageManager diff against the stored snapshot every 3 seconds while the
 * event list is open and every 30 seconds in the background — so installs,
 * updates and removals are caught even on ROMs that defer every broadcast
 * to the app. The poll is the path that cannot be blocked.
 *
 * The foregroundServiceType is "dataSync|specialUse": dataSync covers
 * Android 10–13, specialUse (no Android 15 time limit) covers Android 14+.
 */
public class MonitorService extends Service {

    private static final int NOTIF_ID = 1;

    /** Background poll of the installed set (screen off, app closed). */
    private static final long POLL_BG_MS = 30_000L;
    /** Poll while the user is looking at the event list. */
    private static final long POLL_UI_MS = 3_000L;

    private BroadcastReceiver pkgReceiver;
    private Handler handler;
    private Runnable pollRunnable;
    private static volatile long pollRate = POLL_BG_MS;
    private final AtomicBoolean polling = new AtomicBoolean(false);

    @Override
    public void onCreate() {
        super.onCreate();
        Diag.serviceRunning = true;
        // the receiver first: it stays even if the foreground-start
        // negotiation hiccups
        registerPkgReceiver();
        startInForeground();
        startPolling();
    }

    private void startInForeground() {
        Notification n = Notifier.buildMonitorNotification(this);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable t1) {
            // The preferred type was not accepted (OEM quirk) — try the
            // remaining variants before giving up.
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
                } else {
                    startForeground(NOTIF_ID, n);
                }
            } catch (Throwable t2) {
                try {
                    startForeground(NOTIF_ID, n); // any manifest type
                } catch (Throwable t3) {
                    // startForegroundService demands a successful
                    // startForeground within its timeout — must not stay
                    stopSelf();
                }
            }
        }
    }

    private void registerPkgReceiver() {
        pkgReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                // no goAsync needed: the process is held by the service;
                // dispatch() spawns its own worker thread anyway
                PackageEventReceiver.dispatch(ctx, intent, null);
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_REPLACED);
        f.addDataScheme("package");
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                // Documentation: a receiver listening for broadcasts sent by
                // the system must be RECEIVER_EXPORTED. NOT_EXPORTED would
                // lose PACKAGE_* on OEM ROMs.
                registerReceiver(pkgReceiver, f, Context.RECEIVER_EXPORTED);
                Diag.receiverFlags = "RECEIVER_EXPORTED";
            } else {
                registerReceiver(pkgReceiver, f);
                Diag.receiverFlags = "registered";
            }
            Diag.receiverRegistered = true;
        } catch (Throwable t) {
            Diag.receiverRegistered = false;
            pkgReceiver = null; // keep the service running regardless
        }
    }

    // ---- light poll: the path that no ROM can block ----

    private void startPolling() {
        handler = new Handler(Looper.getMainLooper());
        pollRunnable = new Runnable() {
            @Override
            public void run() {
                pollTick();
                if (handler != null) handler.postDelayed(this, pollRate);
            }
        };
        handler.postDelayed(pollRunnable, pollRate);
    }

    private void pollTick() {
        if (!polling.compareAndSet(false, true)) return;
        new Thread() {
            @Override
            public void run() {
                try {
                    Reconciler.quickReconcile(MonitorService.this);
                } catch (Throwable t) {
                    Diag.lastError = "poll: " + t; // visible in settings
                } finally {
                    Diag.lastPollAt = System.currentTimeMillis();
                    polling.set(false);
                }
            }
        }.start();
    }

    /** The event list is open — react within seconds instead of 30 s.
     *  Static and safe to call when the service is not running. */
    public static void setUiVisible(boolean visible) {
        pollRate = visible ? POLL_UI_MS : POLL_BG_MS;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY; // restart me if the system kills the process
    }

    @Override
    public void onDestroy() {
        Diag.serviceRunning = false;
        Diag.receiverRegistered = false;
        if (handler != null && pollRunnable != null) {
            handler.removeCallbacks(pollRunnable);
        }
        if (pkgReceiver != null) {
            try {
                unregisterReceiver(pkgReceiver);
            } catch (Throwable t) {
                // ignore — was not registered
            }
            pkgReceiver = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        // stopWithTask="false" — the service keeps running after a swipe, but
        // aggressive ROMs kill the process anyway: make sure the watchdog
        // alarm is armed to restart us and reconcile the gap meanwhile.
        WatchdogReceiver.schedule(this);
    }

    /** Safe to call from any context — foreground or background. */
    public static void start(Context ctx) {
        try {
            ctx.startForegroundService(new Intent(ctx, MonitorService.class));
        } catch (Throwable t) {
            // e.g. ForegroundServiceStartNotAllowedException when the app is
            // in the background — receivers, the poll, the alarm and the
            // JobScheduler still track
        }
    }
}
