package ru.evpix.aum;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.RemoteViews;

/**
 * Home-screen widget with the latest events. The list is a RemoteViews
 * ListView fed by {@link WidgetService}: it shows as many events as fit the
 * current widget size and scrolls through the rest. Resizable in both
 * directions (res/xml/widget_info.xml); on resize the launcher just redraws
 * the list — no rebind needed, but the header is refreshed anyway.
 *
 * {@link #notifyData} is called from every path that records a new event (the
 * broadcast handlers, both reconciles, the retro history writers) and after
 * the history is cleared, so the widget refreshes the moment an install,
 * update or removal lands in the DB.
 */
public class WidgetProvider extends AppWidgetProvider {

    /**
     * Refresh every widget: the header event count and the list content.
     * Safe to call when there are no widgets and from any thread.
     */
    static void notifyData(Context ctx) {
        try {
            AppWidgetManager awm = AppWidgetManager.getInstance(ctx);
            int[] ids = awm.getAppWidgetIds(new ComponentName(ctx, WidgetProvider.class));
            if (ids == null || ids.length == 0) return;
            updateAll(ctx, awm, ids);
            awm.notifyAppWidgetViewDataChanged(ids, R.id.widget_list);
        } catch (Throwable t) {
            Diag.lastError = "widget: " + t; // visible in the settings screen
        }
    }

    /** One RemoteViews per widget id — the adapter intent carries the id. */
    private static void updateAll(Context ctx, AppWidgetManager awm, int[] ids) {
        int n = Db.get(ctx).countEvents();
        for (int id : ids) {
            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_aum);
            rv.setTextViewText(R.id.widget_count, n > 0
                    ? ctx.getResources().getQuantityString(R.plurals.event_count, n, n)
                    : "");

            // the header and any row open the app (rows merge a fill-in
            // intent into the template PendingIntent set on the ListView)
            rv.setOnClickPendingIntent(R.id.widget_header, PendingIntent.getActivity(ctx, 0,
                    new Intent(ctx, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            rv.setPendingIntentTemplate(R.id.widget_list, PendingIntent.getActivity(ctx, 1,
                    new Intent(ctx, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

            // the collection adapter: one factory per widget id
            Intent svc = new Intent(ctx, WidgetService.class);
            svc.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
            svc.setData(Uri.parse("aum-widget://" + id)); // distinct intents per widget
            rv.setRemoteAdapter(R.id.widget_list, svc);
            rv.setEmptyView(R.id.widget_list, R.id.widget_empty);

            awm.updateAppWidget(id, rv);
        }
    }

    @Override
    public void onUpdate(Context ctx, AppWidgetManager awm, int[] appWidgetIds) {
        updateAll(ctx, awm, appWidgetIds);
    }

    /** Resized — re-render the header; the ListView itself simply redraws
     *  with as many rows as the new size fits. */
    @Override
    public void onAppWidgetOptionsChanged(Context ctx, AppWidgetManager awm,
                                          int appWidgetId, android.os.Bundle newOptions) {
        updateAll(ctx, awm, new int[]{appWidgetId});
    }
}
