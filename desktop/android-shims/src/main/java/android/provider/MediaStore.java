package android.provider;

import android.net.Uri;

/** Desktop Android runtime leaf: MediaStore constants and URIs. */
public final class MediaStore {
    public static final String VOLUME_EXTERNAL = "external";
    public static final String VOLUME_EXTERNAL_PRIMARY = "external_primary";
    public static final String VOLUME_INTERNAL = "internal";

    public static int getPickImagesMaxLimit() {
        return 100;
    }

    public interface MediaColumns {
        String _ID = "_id";
        String DISPLAY_NAME = "_display_name";
        String SIZE = "_size";
        String DATA = "_data";
        String MIME_TYPE = "mime_type";
        String RELATIVE_PATH = "relative_path";
        String IS_PENDING = "is_pending";
        String DATE_ADDED = "date_added";
        String DATE_MODIFIED = "date_modified";
    }

    public static final class Files {
        public interface FileColumns extends MediaColumns {
            String MEDIA_TYPE = "media_type";
            int MEDIA_TYPE_NONE = 0;
            int MEDIA_TYPE_IMAGE = 1;
        }

        public static Uri getContentUri(String volumeName) {
            return Uri.parse("content://media/" + volumeName + "/file");
        }
    }

    public static final class Images {
        public interface ImageColumns extends MediaColumns {
            String BUCKET_DISPLAY_NAME = "bucket_display_name";
        }

        public static final class Media implements ImageColumns {
            public static final Uri EXTERNAL_CONTENT_URI = Uri.parse("content://media/external/images/media");
            public static final Uri INTERNAL_CONTENT_URI = Uri.parse("content://media/internal/images/media");

            public static Uri getContentUri(String volumeName) {
                return Uri.parse("content://media/" + volumeName + "/images/media");
            }
        }
    }
}
