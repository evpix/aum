package ru.evpix.aum;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.MenuItem;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toolbar;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Settings screen: permission reminders (usage access, notifications,
 * battery optimization — each shown as a warning until granted), per-event-type
 * notification toggles, the background check interval and a live diagnostics
 * block (service, receiver, last poll, last broadcast).
 */
public class SettingsActivity extends Activity {

    private TextView statusUsage, statusNotif, statusBattery, valueInterval;
    private TextView statusService, statusReceiver, statusPoll, statusBroadcast, statusAndroid, statusError;
    private Handler diagHandler;
    private static final SimpleDateFormat TIME =
            new SimpleDateFormat("HH:mm:ss", Locale.getDefault());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        Bars.apply(this); // edge-to-edge (targetSdk 35+): bars handled

        Toolbar toolbar = findViewById(R.id.toolbar);
        setActionBar(toolbar);
        //noinspection ConstantConditions
        getActionBar().setDisplayHomeAsUpEnabled(true);
        toolbar.setTitleTextColor(getColor(R.color.text_primary));

        statusUsage = findViewById(R.id.status_usage);
        statusNotif = findViewById(R.id.status_notif);
        statusBattery = findViewById(R.id.status_battery);
        valueInterval = findViewById(R.id.value_interval);

        statusService = findViewById(R.id.status_service);
        statusReceiver = findViewById(R.id.status_receiver);
        statusPoll = findViewById(R.id.status_poll);
        statusBroadcast = findViewById(R.id.status_broadcast);
        statusAndroid = findViewById(R.id.status_android);
        statusError = findViewById(R.id.status_error);

        // ---- permission rows ----
        findViewById(R.id.row_usage).setOnClickListener(v ->
                UsageAccess.request(SettingsActivity.this));
        findViewById(R.id.row_notif).setOnClickListener(v -> requestNotifPermission());
        findViewById(R.id.row_battery).setOnClickListener(v ->
                BatteryOpt.request(SettingsActivity.this));

        // ---- notification toggles ----
        bindSwitch(R.id.sw_installed, EventRow.TYPE_INSTALLED);
        bindSwitch(R.id.sw_updated, EventRow.TYPE_UPDATED);
        bindSwitch(R.id.sw_removed, EventRow.TYPE_REMOVED);

        // ---- check interval ----
        findViewById(R.id.row_interval).setOnClickListener(v -> pickInterval());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatuses();
        refreshDiag();
        // live values — keep them current while the screen is open
        diagHandler = new Handler(Looper.getMainLooper());
        diagHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (diagHandler == null) return;
                refreshDiag();
                diagHandler.postDelayed(this, 2_000L);
            }
        }, 2_000L);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (diagHandler != null) {
            diagHandler.removeCallbacksAndMessages(null);
            diagHandler = null;
        }
    }

    /** The live state of the monitoring layers — if events ever stop
     *  arriving, this block shows exactly which layer is dead. */
    private void refreshDiag() {
        statusService.setText(Diag.serviceRunning
                ? R.string.diag_service_on : R.string.diag_service_off);

        statusReceiver.setText(Diag.receiverRegistered
                ? getString(R.string.diag_receiver_on, Diag.receiverFlags)
                : getText(R.string.diag_receiver_off));

        statusPoll.setText(Diag.lastPollAt > 0
                ? TIME.format(new Date(Diag.lastPollAt))
                : getText(R.string.diag_never));

        statusBroadcast.setText(Diag.lastBroadcastAt > 0
                ? Diag.lastBroadcast.replace("android.intent.action.", "") + ", "
                        + TIME.format(new Date(Diag.lastBroadcastAt))
                : getText(R.string.diag_broadcast_never));

        statusAndroid.setText(Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");

        statusError.setText(Diag.lastError.isEmpty()
                ? getText(R.string.diag_none) : Diag.lastError);
    }

    private void bindSwitch(int id, int type) {
        Switch sw = findViewById(id);
        sw.setChecked(Prefs.notifyType(this, type));
        sw.setOnCheckedChangeListener((b, on) -> Prefs.setNotifyType(this, type, on));
    }

    private void refreshStatuses() {
        boolean usage = UsageAccess.granted(this);
        findViewById(R.id.dot_usage).setBackgroundResource(
                usage ? R.drawable.dot_ok : R.drawable.dot_warn);
        statusUsage.setText(usage ? R.string.perm_usage_on : R.string.perm_usage_off);

        boolean notif = notifGranted();
        findViewById(R.id.dot_notif).setBackgroundResource(
                notif ? R.drawable.dot_ok : R.drawable.dot_warn);
        statusNotif.setText(notif ? R.string.perm_notif_on : R.string.perm_notif_off);

        boolean batt = BatteryOpt.isIgnoring(this);
        findViewById(R.id.dot_battery).setBackgroundResource(
                batt ? R.drawable.dot_ok : R.drawable.dot_warn);
        statusBattery.setText(batt ? R.string.perm_battery_on : R.string.perm_battery_off);

        valueInterval.setText(intervalLabel(Prefs.intervalMin(this)));
    }

    private boolean notifGranted() {
        return Build.VERSION.SDK_INT < 33
                || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void requestNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !notifGranted()) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else {
            // already granted (or old Android) — open the channel settings
            try {
                startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            } catch (Throwable t) {
                // ignore
            }
        }
    }

    private String intervalLabel(int min) {
        switch (min) {
            case 30: return getString(R.string.interval_30);
            case 60: return getString(R.string.interval_60);
            default: return getString(R.string.interval_15);
        }
    }

    private void pickInterval() {
        final int[] values = {15, 30, 60};
        String[] labels = {intervalLabel(15), intervalLabel(30), intervalLabel(60)};
        int cur = Prefs.intervalMin(this);
        int sel = cur == 30 ? 1 : cur == 60 ? 2 : 0;
        new AlertDialog.Builder(this)
                .setTitle(R.string.interval_title)
                .setSingleChoiceItems(labels, sel, (d, which) -> {
                    Prefs.setIntervalMin(SettingsActivity.this, values[which]);
                    ReconcileJob.schedule(SettingsActivity.this); // reschedule
                    WatchdogReceiver.schedule(SettingsActivity.this); // reschedule
                    valueInterval.setText(intervalLabel(values[which]));
                    d.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    @Override
    public boolean onMenuItemSelected(int featureId, MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onMenuItemSelected(featureId, item);
    }
}
