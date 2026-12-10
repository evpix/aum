package ru.evpix.aum;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** "Today, 14:32" / "Yesterday, 09:05" / "5 Dec, 21:17" / "05.12.2024, 21:17". */
final class TimeUtil {

    private TimeUtil() {}

    static String fmt(Context c, long ts) {
        Calendar now = Calendar.getInstance();
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(ts);

        String time = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(ts));

        if (sameDay(now, then)) return c.getString(R.string.today) + ", " + time;
        now.add(Calendar.DAY_OF_YEAR, -1);
        if (sameDay(now, then)) return c.getString(R.string.yesterday) + ", " + time;

        if (then.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)) {
            return new SimpleDateFormat("d MMM", Locale.getDefault()).format(new Date(ts)) + ", " + time;
        }
        return new SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
                .format(new Date(ts)) + ", " + time;
    }

    private static boolean sameDay(Calendar a, Calendar b) {
        return a.get(Calendar.ERA) == b.get(Calendar.ERA)
                && a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    /** ISO timestamp for the CSV export. */
    static String iso(long ts) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(ts));
    }
}
