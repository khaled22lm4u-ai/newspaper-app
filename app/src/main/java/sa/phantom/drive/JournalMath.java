package sa.phantom.drive;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Totals and CSV export for the local trip journal (pure Java, tested). */
public final class JournalMath {
    private JournalMath() {}

    public static final class Totals {
        public int trips;
        public double km;
        public long movingMs;
        public double avgKmh() { return movingMs < 60_000 ? Double.NaN : km / (movingMs / 3_600_000.0); }
    }

    /** Totals for trips that started at or after {@code since} (wall ms). */
    public static Totals totals(List<TripSegmenter.Trip> trips, long since) {
        Totals t = new Totals();
        for (TripSegmenter.Trip x : trips) {
            if (x.start < since) continue;
            t.trips++;
            t.km += x.km;
            t.movingMs += x.movingMs;
        }
        return t;
    }

    /** Start of the current week (Saturday 00:00, Saudi week) in the given zone. */
    public static long weekStart(long now, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        while (c.get(Calendar.DAY_OF_WEEK) != Calendar.SATURDAY) c.add(Calendar.DAY_OF_MONTH, -1);
        return c.getTimeInMillis();
    }

    public static long monthStart(long now, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(now);
        c.set(Calendar.DAY_OF_MONTH, 1);
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** CSV (UTF-8 with BOM so Excel shows Arabic correctly). No coordinates are exported. */
    public static String csv(List<TripSegmenter.Trip> trips, TimeZone tz) {
        SimpleDateFormat d = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT), t = new SimpleDateFormat("HH:mm", Locale.ROOT);
        d.setTimeZone(tz); t.setTimeZone(tz);
        StringBuilder b = new StringBuilder("﻿التاريخ,البداية,النهاية,المدة (دقيقة),المسافة (كم),متوسط السرعة (كم/س),جزئي\n");
        for (TripSegmenter.Trip x : trips) {
            double avg = x.movingMs < 60_000 ? 0 : x.km / (x.movingMs / 3_600_000.0);
            b.append(d.format(new Date(x.start))).append(',')
             .append(t.format(new Date(x.start))).append(',')
             .append(t.format(new Date(x.end))).append(',')
             .append(Math.round((x.end - x.start) / 60_000.0)).append(',')
             .append(String.format(Locale.ROOT, "%.2f", x.km)).append(',')
             .append(Math.round(avg)).append(',')
             .append(x.partial ? "نعم" : "لا").append('\n');
        }
        return b.toString();
    }
}
