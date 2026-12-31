package android.text.format;

import android.content.Context;
import java.util.Locale;

/** Desktop Android runtime leaf: DateFormat backed by java.text.DateFormat. */
public class DateFormat {
    public static java.text.DateFormat getTimeFormat(Context context) {
        return java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, Locale.getDefault());
    }

    public static java.text.DateFormat getDateFormat(Context context) {
        return java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT, Locale.getDefault());
    }

    public static java.text.DateFormat getMediumDateFormat(Context context) {
        return java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, Locale.getDefault());
    }

    public static boolean is24HourFormat(Context context) {
        return true;
    }
}
