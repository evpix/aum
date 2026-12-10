package ru.evpix.aum;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import java.util.ArrayList;
import java.util.List;

/**
 * Feeds the widget ListView (see WidgetProvider) with the newest events —
 * the same rows as the in-app list: app icon, name, time, the event type,
 * the version change and the install source. Loads a bounded window
 * (RECENT_LIMIT): the widget shows as many rows as fit its size and
 * scrolls through the rest.
 */
public class WidgetService extends RemoteViewsService {

    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        return new Factory(getApplicationContext());
    }

    private static final class Factory implements RemoteViewsService.RemoteViewsFactory {

        /** Bounded list for the widget: plenty for scrolling, cheap to load. */
        private static final int RECENT_LIMIT = 30;

        private final Context ctx;
        private final List<EventRow> rows = new ArrayList<EventRow>();

        Factory(Context ctx) {
            this.ctx = ctx;
        }

        @Override
        public void onCreate() {
            onDataSetChanged();
        }

        @Override
        public void onDataSetChanged() {
            rows.clear();
            rows.addAll(Db.get(ctx).queryRecent(RECENT_LIMIT));
        }

        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public RemoteViews getViewAt(int pos) {
            if (pos < 0 || pos >= rows.size()) return null;
            EventRow e = rows.get(pos);
            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.item_widget_event);

            rv.setTextViewText(R.id.w_app, e.app);
            rv.setTextViewText(R.id.w_time, TimeUtil.fmt(ctx, e.ts));
            rv.setTextViewText(R.id.w_src, ctx.getString(R.string.installer_from,
                    PkgInfo.installerLabel(ctx, e.installer)));

            int color;
            String ver; // the version change, same format as the in-app list
            switch (e.type) {
                case EventRow.TYPE_UPDATED:
                    rv.setTextViewText(R.id.w_type, ctx.getString(R.string.type_updated));
                    color = ctx.getColor(R.color.chip_updated);
                    ver = e.oldVer != null && e.newVer != null
                            ? e.oldVer + " → " + e.newVer
                            : e.newVer != null ? e.newVer : "";
                    break;
                case EventRow.TYPE_REMOVED:
                    rv.setTextViewText(R.id.w_type, ctx.getString(R.string.type_removed));
                    color = ctx.getColor(R.color.chip_removed);
                    ver = e.oldVer != null
                            ? ctx.getString(R.string.last_version, e.oldVer) : "";
                    break;
                default:
                    rv.setTextViewText(R.id.w_type, ctx.getString(R.string.type_installed));
                    color = ctx.getColor(R.color.chip_installed);
                    ver = e.newVer != null
                            ? ctx.getString(R.string.version_prefix, e.newVer) : "";
                    break;
            }
            rv.setTextViewText(R.id.w_ver, ver);
            rv.setTextColor(R.id.w_type, color);
            // tint the white oval dot with the type color (setInt on the
            // ImageView — View.setBackgroundColor would drop the oval shape)
            rv.setInt(R.id.w_dot, "setColorFilter", color);

            Bitmap bmp = PkgInfo.decode(e.icon);
            if (bmp != null) rv.setImageViewBitmap(R.id.w_icon, bmp);
            else rv.setImageViewResource(R.id.w_icon, R.drawable.ic_empty);

            // tapping a row opens the app: merged into the template
            // PendingIntent set on the ListView in WidgetProvider
            rv.setOnClickFillInIntent(R.id.w_row, new Intent());

            return rv;
        }

        @Override
        public long getItemId(int pos) {
            return pos >= 0 && pos < rows.size() ? rows.get(pos).id : pos;
        }

        @Override
        public int getViewTypeCount() {
            return 1;
        }

        @Override
        public boolean hasStableIds() {
            return true;
        }

        @Override
        public RemoteViews getLoadingView() {
            return null; // the default loading behaviour is fine
        }

        @Override
        public void onDestroy() {
            rows.clear();
        }
    }
}
