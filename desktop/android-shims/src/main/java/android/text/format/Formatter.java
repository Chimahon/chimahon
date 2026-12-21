package android.text.format;

import android.content.Context;
import java.util.Locale;

/** Desktop Android runtime leaf: human-readable byte size Formatter. */
public final class Formatter {
    public static String formatFileSize(Context context, long sizeBytes) {
        return formatBytes(sizeBytes, false);
    }

    public static String formatShortFileSize(Context context, long sizeBytes) {
        return formatBytes(sizeBytes, true);
    }

    private static String formatBytes(long sizeBytes, boolean shorter) {
        boolean neg = sizeBytes < 0;
        double value = neg ? -(double) sizeBytes : (double) sizeBytes;
        String[] units = { "B", "kB", "MB", "GB", "TB", "PB" };
        int idx = 0;
        while (value >= 1000.0 && idx < units.length - 1) {
            value /= 1000.0;
            idx++;
        }
        String fmt;
        if (idx == 0) {
            fmt = String.format(Locale.getDefault(), "%.0f %s", value, units[idx]);
        } else if (shorter || value >= 100.0) {
            fmt = String.format(Locale.getDefault(), "%.1f %s", value, units[idx]);
        } else {
            fmt = String.format(Locale.getDefault(), "%.2f %s", value, units[idx]);
        }
        return neg ? "-" + fmt : fmt;
    }
}
