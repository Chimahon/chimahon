package android.media;

import android.content.Context;
import android.net.Uri;
import java.io.File;

/** Desktop Android runtime leaf: MediaScannerConnection (immediately invokes callback). */
public class MediaScannerConnection {
    public interface OnScanCompletedListener {
        void onScanCompleted(String path, Uri uri);
    }

    public static void scanFile(Context context, String[] paths, String[] mimeTypes, OnScanCompletedListener callback) {
        if (callback != null && paths != null) {
            for (String p : paths) {
                Uri uri = p != null ? Uri.fromFile(new File(p)) : null;
                callback.onScanCompleted(p, uri);
            }
        }
    }
}
