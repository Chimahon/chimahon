package android.text.format;

/** Desktop Android runtime leaf: DateUtils elapsed & relative time formatting. */
public class DateUtils {
    public static final long SECOND_IN_MILLIS = 1000L;
    public static final long MINUTE_IN_MILLIS = SECOND_IN_MILLIS * 60L;
    public static final long HOUR_IN_MILLIS = MINUTE_IN_MILLIS * 60L;
    public static final long DAY_IN_MILLIS = HOUR_IN_MILLIS * 24L;
    public static final long WEEK_IN_MILLIS = DAY_IN_MILLIS * 7L;
    public static final long YEAR_IN_MILLIS = WEEK_IN_MILLIS * 52L;

    public static final int FORMAT_ABBREV_RELATIVE = 0x00040000;
    public static final int FORMAT_NUMERIC_DATE = 0x00020000;

    public static String formatElapsedTime(long elapsedSeconds) {
        long s = Math.max(0L, elapsedSeconds);
        long hours = s / 3600L;
        long minutes = (s % 3600L) / 60L;
        long seconds = s % 60L;
        if (hours > 0) {
            return String.format("%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format("%02d:%02d", minutes, seconds);
    }

    public static CharSequence getRelativeTimeSpanString(long time, long now, long minResolution) {
        return getRelativeTimeSpanString(time, now, minResolution, 0);
    }

    public static CharSequence getRelativeTimeSpanString(long time, long now, long minResolution, int flags) {
        long diff = now - time;
        boolean past = diff >= 0;
        long abs = Math.abs(diff);
        if (abs < Math.max(MINUTE_IN_MILLIS, minResolution)) {
            if (minResolution >= DAY_IN_MILLIS) return "Today";
            return "Just now";
        }
        long count;
        String unit;
        if (abs < HOUR_IN_MILLIS) {
            count = abs / MINUTE_IN_MILLIS;
            unit = count == 1 ? "minute" : "minutes";
        } else if (abs < DAY_IN_MILLIS) {
            count = abs / HOUR_IN_MILLIS;
            unit = count == 1 ? "hour" : "hours";
        } else if (abs < WEEK_IN_MILLIS) {
            count = abs / DAY_IN_MILLIS;
            if (count == 1) return past ? "Yesterday" : "Tomorrow";
            unit = "days";
        } else {
            count = abs / WEEK_IN_MILLIS;
            unit = count == 1 ? "week" : "weeks";
        }
        return past ? (count + " " + unit + " ago") : ("in " + count + " " + unit);
    }
}
