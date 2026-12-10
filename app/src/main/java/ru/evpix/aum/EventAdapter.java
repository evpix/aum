package ru.evpix.aum;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.graphics.Outline;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Cards for the event list; newest event is always at the top. */
class EventAdapter extends BaseAdapter {

    private final Context ctx;
    private final LayoutInflater inflater;
    private final List<EventRow> data = new ArrayList<EventRow>();
    /** rounded icon cache keyed by event id */
    private final LruCache<Long, Drawable> iconCache = new LruCache<Long, Drawable>(64) {
        @Override
        protected int sizeOf(Long key, Drawable v) {
            return 1; // count entries, not bytes — icons are small 64dp bitmaps
        }
    };

    EventAdapter(Context ctx) {
        this.ctx = ctx;
        inflater = LayoutInflater.from(ctx);
    }

    void setData(List<EventRow> rows) {
        data.clear();
        if (rows != null) data.addAll(rows);
        iconCache.evictAll();
        notifyDataSetChanged();
    }

    List<EventRow> getData() {
        return data;
    }

    @Override
    public int getCount() {
        return data.size();
    }

    @Override
    public Object getItem(int pos) {
        return data.get(pos);
    }

    @Override
    public long getItemId(int pos) {
        return data.get(pos).id;
    }

    @Override
    public View getView(int pos, View convert, ViewGroup parent) {
        Holder h;
        if (convert == null) {
            convert = inflater.inflate(R.layout.item_event, parent, false);
            h = new Holder();
            h.icon = convert.findViewById(R.id.icon);
            h.name = convert.findViewById(R.id.name);
            h.time = convert.findViewById(R.id.time);
            h.chip = convert.findViewById(R.id.chip);
            h.versions = convert.findViewById(R.id.versions);
            h.src = convert.findViewById(R.id.src);
            h.pkg = convert.findViewById(R.id.pkg);
            convert.setTag(h);
            // rounded corners for the app icon (framework-only: clip to outline)
            final float radius = 12 * ctx.getResources().getDisplayMetrics().density;
            h.icon.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            h.icon.setClipToOutline(true);
        } else {
            h = (Holder) convert.getTag();
        }

        EventRow e = data.get(pos);

        h.name.setText(e.app);
        h.time.setText(TimeUtil.fmt(ctx, e.ts));
        h.src.setText(ctx.getString(R.string.installer_from,
                PkgInfo.installerLabel(ctx, e.installer)));
        h.pkg.setText(e.pkg);

        switch (e.type) {
            case EventRow.TYPE_UPDATED:
                h.chip.setText(R.string.type_updated);
                h.chip.setBackgroundResource(R.drawable.chip_updated);
                h.versions.setText(e.oldVer != null && e.newVer != null
                        ? e.oldVer + " → " + e.newVer
                        : e.newVer != null ? e.newVer : "");
                break;
            case EventRow.TYPE_REMOVED:
                h.chip.setText(R.string.type_removed);
                h.chip.setBackgroundResource(R.drawable.chip_removed);
                h.versions.setText(e.oldVer != null
                        ? ctx.getString(R.string.last_version, e.oldVer) : "");
                break;
            default:
                h.chip.setText(R.string.type_installed);
                h.chip.setBackgroundResource(R.drawable.chip_installed);
                h.versions.setText(e.newVer != null
                        ? ctx.getString(R.string.version_prefix, e.newVer) : "");
                break;
        }

        Drawable d = iconCache.get(e.id);
        if (d == null) {
            Bitmap bmp = PkgInfo.decode(e.icon);
            if (bmp != null) {
                d = new android.graphics.drawable.BitmapDrawable(ctx.getResources(), bmp);
                iconCache.put(e.id, d);
            }
        }
        if (d != null) {
            h.icon.setImageDrawable(d);
            h.icon.setColorFilter(null); // drop the placeholder tint
        } else {
            h.icon.setImageResource(R.drawable.ic_empty);
            h.icon.setColorFilter(ctx.getColor(R.color.text_secondary));
        }
        return convert;
    }

    private static class Holder {
        ImageView icon;
        TextView name, time, chip, versions, src, pkg;
    }
}
