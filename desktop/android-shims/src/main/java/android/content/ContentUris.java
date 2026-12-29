package android.content;

import android.net.Uri;

/** Desktop Android runtime leaf: ContentUris helpers. */
public class ContentUris {
    public static Uri withAppendedId(Uri contentUri, long id) {
        if (contentUri == null) return Uri.EMPTY;
        String base = contentUri.toString();
        if (base.endsWith("/")) return Uri.parse(base + id);
        return Uri.parse(base + "/" + id);
    }

    public static long parseId(Uri contentUri) {
        if (contentUri == null) return -1L;
        String last = contentUri.getLastPathSegment();
        return last == null ? -1L : Long.parseLong(last);
    }
}
