package ru.evpix.aum;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.ListView;
import android.widget.Toast;
import android.widget.Toolbar;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int REQ_NOTIF = 1;
    private static final int REQ_EXPORT = 2;

    private EventAdapter adapter;
    private Toolbar toolbar;
    private AlertDialog usageDialog;
    private android.widget.LinearLayout banner;
    private int filter = -1; // -1 = all events

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        Bars.apply(this); // edge-to-edge (targetSdk 35+): bars handled

        toolbar = findViewById(R.id.toolbar);
        setActionBar(toolbar);
        toolbar.setTitleTextColor(getColor(R.color.text_primary));
        toolbar.setSubtitleTextColor(getColor(R.color.text_secondary));

        ListView list = findViewById(R.id.list);
        list.setEmptyView(findViewById(R.id.empty));

        banner = findViewById(R.id.banner_problem);
        banner.setOnClickListener(v -> fixProblem());

        adapter = new EventAdapter(this);
        list.setAdapter(adapter);

        // Long-press opens the system App Info page for still-installed apps.
        list.setOnItemLongClickListener((parent, view, pos, id) -> {
            EventRow e = (EventRow) parent.getItemAtPosition(pos);
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", e.pkg, null)));
            } catch (Throwable t) {
                Toast.makeText(this, R.string.app_info_unavailable, Toast.LENGTH_SHORT).show();
            }
            return true;
        });

        // The menu is attached through the standard action-bar callbacks —
        // with a Toolbar set as the action bar, toolbar.inflateMenu() alone
        // does not show the overflow menu.
        MonitorService.start(this); // constant background tracking

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_main, menu);
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
        permissionFlow();
        refreshBanner();
        // the user is watching the list — the poll reacts within seconds
        MonitorService.setUiVisible(true);
        // and fill any gap at once: the process may have been alive all
        // along (no App.onCreate reconcile) while the service and the
        // broadcasts were dead — a diff right on open catches everything
        new Thread() {
            @Override
            public void run() {
                try {
                    Reconciler.quickReconcile(MainActivity.this);
                } catch (Throwable t) {
                    Diag.lastError = "resume diff: " + t;
                }
            }
        }.start();
        // refresh the open list the moment a new event is recorded
        MonitorBus.setListener(this::reload);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshBanner();
    }

    /**
     * A visible warning while the two things that kill background tracking on
     * aggressive OEM ROMs (MIUI, EMUI…) are missing: the battery-optimization
     * exemption and (Android 13+) the notification permission. One banner at
     * a time, the more critical first; tap to open the corresponding fix.
     */
    private void refreshBanner() {
        if (!BatteryOpt.isIgnoring(this)) {
            showBanner(R.string.banner_battery_title, R.string.banner_battery_text);
        } else if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            showBanner(R.string.banner_notif_title, R.string.banner_notif_text);
        } else {
            banner.setVisibility(android.view.View.GONE);
        }
    }

    private void showBanner(int title, int text) {
        ((android.widget.TextView) banner.findViewById(R.id.banner_title)).setText(title);
        ((android.widget.TextView) banner.findViewById(R.id.banner_text)).setText(text);
        banner.setVisibility(android.view.View.VISIBLE);
    }

    private void fixProblem() {
        if (!BatteryOpt.isIgnoring(this)) {
            BatteryOpt.request(this);
        } else {
            // notifications: open the system app notification settings —
            // re-requesting the permission is silently ignored after a denial
            try {
                startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            } catch (Throwable t) {
                // ignore
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        MonitorBus.setListener(null);
        MonitorService.setUiVisible(false); // back to the 30 s poll
    }

    /**
     * Until "usage access" is granted, its request dialog pops up on every
     * app start. Once granted, the battery-optimization exemption is requested
     * once (afterwards the reminder lives in the settings screen).
     */
    private void permissionFlow() {
        if (!UsageAccess.granted(this)) {
            showUsageDialog();
            return;
        }
        if (!BatteryOpt.isIgnoring(this) && !Prefs.batteryAsked(this)) {
            Prefs.setBatteryAsked(this, true);
            BatteryOpt.request(this);
        }
    }

    private void showUsageDialog() {
        if (usageDialog != null && usageDialog.isShowing()) return;
        usageDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.usage_dialog_title)
                .setMessage(R.string.usage_dialog_message)
                .setPositiveButton(R.string.usage_dialog_grant,
                        (d, w) -> UsageAccess.request(MainActivity.this))
                .setNegativeButton(R.string.usage_dialog_later, null)
                .setCancelable(false)
                .show();
    }

    private void reload() {
        final int f = filter;
        new Thread() {
            @Override
            public void run() {
                final List<EventRow> rows = Db.get(MainActivity.this).queryEvents(f);
                runOnUiThread(() -> {
                    adapter.setData(rows);
                    if (rows.isEmpty()) {
                        toolbar.setSubtitle(null);
                    } else {
                        toolbar.setSubtitle(getResources()
                                .getQuantityString(R.plurals.event_count, rows.size(), rows.size()));
                    }
                });
            }
        }.start();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case R.id.filter_all:
            case R.id.filter_installed:
            case R.id.filter_updated:
            case R.id.filter_removed:
                item.setChecked(true);
                filter = item.getItemId() == R.id.filter_all ? -1
                        : item.getItemId() == R.id.filter_installed ? EventRow.TYPE_INSTALLED
                        : item.getItemId() == R.id.filter_updated ? EventRow.TYPE_UPDATED
                        : EventRow.TYPE_REMOVED;
                reload();
                return true;

            case R.id.export: {
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("text/csv");
                i.putExtra(Intent.EXTRA_TITLE, exportFileName());
                try {
                    startActivityForResult(i, REQ_EXPORT);
                } catch (Throwable t) {
                    Toast.makeText(this, R.string.export_failed, Toast.LENGTH_SHORT).show();
                }
                return true;
            }

            case R.id.clear:
                new AlertDialog.Builder(this)
                        .setTitle(R.string.clear_title)
                        .setMessage(R.string.clear_message)
                        .setPositiveButton(R.string.clear_ok, (d, w) -> {
                            new Thread() {
                                @Override
                                public void run() {
                                    Db.get(MainActivity.this).clearEvents();
                                    WidgetProvider.notifyData(MainActivity.this); // widget → "no events"
                                    runOnUiThread(MainActivity.this::reload);
                                }
                            }.start();
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
                return true;

            case R.id.settings:
                startActivity(new Intent(this, SettingsActivity.class));
                return true;

            case R.id.about:
                new AlertDialog.Builder(this)
                        .setTitle(R.string.app_name)
                        .setMessage(getString(R.string.about_text,
                                getString(R.string.app_version)))
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
                return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_EXPORT) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        new Thread() {
            @Override
            public void run() {
                // A fresh read from the DB, not the adapter's live list: that
                // list can be rebuilt by a background refresh while we walk it
                // (ConcurrentModificationException), and the export promises
                // the full history, filter or no filter on screen.
                byte[] csv = buildCsv(Db.get(MainActivity.this).queryEvents(-1));
                final boolean ok = writeCsv(uri, csv);
                // The picked location may be unwritable (some third-party
                // pickers hand out URIs their provider then refuses to write,
                // leaving an empty file + "Export failed") — in that case the
                // same CSV still lands in the system Downloads collection.
                final String where = ok ? null : saveFallback(csv);
                runOnUiThread(() -> {
                    if (ok) {
                        Toast.makeText(MainActivity.this, R.string.export_done,
                                Toast.LENGTH_SHORT).show();
                    } else if (where != null) {
                        Toast.makeText(MainActivity.this,
                                getString(R.string.export_saved_to, where),
                                Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(MainActivity.this, R.string.export_failed,
                                Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }.start();
    }

    private static String exportFileName() {
        return "android-update-monitor_"
                + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + ".csv";
    }

    /** CSV bytes: BOM + header + one ";""-separated line per event. */
    private byte[] buildCsv(List<EventRow> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF'); // BOM so Excel understands UTF-8
        sb.append("timestamp;event;app;package;old_version;new_version\n");
        for (EventRow e : rows) {
            sb.append(TimeUtil.iso(e.ts)).append(';')
                    .append(typeName(e.type)).append(';')
                    .append(csvEscape(e.app)).append(';')
                    .append(e.pkg).append(';')
                    .append(e.oldVer == null ? "" : e.oldVer).append(';')
                    .append(e.newVer == null ? "" : e.newVer).append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Write to the location picked in the system dialog, in two attempts:
     * a plain stream, then — if the provider refused it — a raw file
     * descriptor; some providers support one and not the other. The whole
     * CSV is ready before the first write, so a failed attempt never
     * leaves a half-written file behind.
     */
    private boolean writeCsv(Uri uri, byte[] data) {
        try {
            OutputStream os = getContentResolver().openOutputStream(uri, "w");
            if (os != null) {
                os.write(data);
                os.flush();
                os.close();
                return true;
            }
        } catch (Throwable t) {
            Diag.lastError = "export: " + t;
        }
        try {
            ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "w");
            if (pfd != null) {
                FileOutputStream fos = new FileOutputStream(pfd.getFileDescriptor());
                fos.write(data);
                fos.flush();
                fos.close();
                pfd.close();
                return true;
            }
        } catch (Throwable t) {
            Diag.lastError = "export fd: " + t;
        }
        return false;
    }

    /**
     * The picked location is not writable at all: save into the system
     * "Downloads" collection (Android 10+, no permission needed) or, on
     * older versions, into the app's own external directory. Returns the
     * place the file landed in for the toast; null on total failure.
     */
    private String saveFallback(byte[] data) {
        String name = exportFileName();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "text/csv");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS);
                cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return null;
                try {
                    OutputStream os = getContentResolver().openOutputStream(uri);
                    if (os == null) throw new IOException("no stream");
                    os.write(data);
                    os.flush();
                    os.close();
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    getContentResolver().update(uri, done, null, null);
                    return getString(R.string.export_dir_downloads);
                } catch (Throwable t) {
                    Diag.lastError = "export fallback: " + t;
                    try {
                        getContentResolver().delete(uri, null, null);
                    } catch (Throwable ignored) { /* half-written file */ }
                    return null;
                }
            }
            File dir = getExternalFilesDir(null);
            if (dir == null) dir = getFilesDir();
            File f = new File(dir, name);
            FileOutputStream fos = new FileOutputStream(f);
            fos.write(data);
            fos.flush();
            fos.close();
            return f.getAbsolutePath();
        } catch (Throwable t) {
            Diag.lastError = "export fallback: " + t;
            return null;
        }
    }

    private String typeName(int type) {
        switch (type) {
            case EventRow.TYPE_UPDATED: return getString(R.string.type_updated);
            case EventRow.TYPE_REMOVED: return getString(R.string.type_removed);
            default: return getString(R.string.type_installed);
        }
    }

    private static String csvEscape(String s) {
        if (s == null) return "";
        String r = s.replace("\"", "\"\"");
        if (r.contains(";") || r.contains("\"")) r = '"' + r + '"';
        return r;
    }
}
