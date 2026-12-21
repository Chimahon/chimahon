package android.provider;

import android.content.Context;
import android.net.Uri;

/** Desktop Android runtime leaf: SAF document helpers (no SAF on desktop). */
public final class DocumentsContract {
    private DocumentsContract() { }

    public static final class Document {
        public static final String COLUMN_DOCUMENT_ID = "document_id";
        public static final String COLUMN_MIME_TYPE = "mime_type";
        public static final String COLUMN_DISPLAY_NAME = "_display_name";
        public static final String COLUMN_LAST_MODIFIED = "last_modified";
        public static final String COLUMN_FLAGS = "flags";
        public static final String COLUMN_SIZE = "_size";
        public static final String MIME_TYPE_DIR = "vnd.android.document/directory";
    }

    public static boolean isDocumentUri(Context context, Uri uri) {
        return false;
    }

    public static boolean isTreeUri(Uri uri) {
        return false;
    }

    public static String getDocumentId(Uri uri) {
        return null;
    }

    public static String getTreeDocumentId(Uri uri) {
        return null;
    }

    public static Uri buildDocumentUri(String authority, String documentId) {
        return Uri.parse("content://" + authority + "/document/" + documentId);
    }

    public static Uri buildTreeDocumentUri(String authority, String documentId) {
        return Uri.parse("content://" + authority + "/tree/" + documentId);
    }
}
