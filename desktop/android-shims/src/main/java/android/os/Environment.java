package android.os;

import java.io.File;

/** Desktop Android runtime leaf: external storage locations for a PC. */
public class Environment {

    public static final String DIRECTORY_DOWNLOADS = "Download";
    public static final String DIRECTORY_DOCUMENTS = "Documents";
    public static final String DIRECTORY_PICTURES = "Pictures";
    public static final String DIRECTORY_MOVIES = "Movies";
    public static final String DIRECTORY_MUSIC = "Music";
    public static final String MEDIA_MOUNTED = "mounted";
    public static final String MEDIA_MOUNTED_READ_ONLY = "mounted_ro";

    /** Desktop runs without scoped storage; all-files access is always granted. */
    public static boolean isExternalStorageManager() {
        return true;
    }

    public static boolean isExternalStorageLegacy() {
        return true;
    }

    /**
     * Single Chimahon root holding both internal files
     * ({@code <root>/.chimahon-desktop}) and normal user files
     * ({@code <root>/Chimahon}, via FolderProvider appending the app name).
     * Defaults to {@code ~/Chimahon}; {@code chimahon.root} overrides it.
     */
    public static File getRootDirectory() {
        String override = System.getProperty("chimahon.root");
        if (override != null && !override.isBlank()) {
            return new File(override);
        }
        return new File(System.getProperty("user.home"), "Chimahon");
    }

    public static File getExternalStorageDirectory() {
        File root = getRootDirectory();
        root.mkdirs();
        return root;
    }

    public static File getExternalStoragePublicDirectory(String type) {
        File dir = new File(getExternalStorageDirectory(), type == null ? "" : type);
        dir.mkdirs();
        return dir;
    }

    public static String getExternalStorageState() {
        return MEDIA_MOUNTED;
    }

    public static String getExternalStorageState(File file) {
        return MEDIA_MOUNTED;
    }

    public static File getDataDirectory() {
        return new File(getRootDirectory(), ".chimahon-desktop");
    }

    public static File getDownloadCacheDirectory() {
        return new File(System.getProperty("java.io.tmpdir"), "chimahon-downloads");
    }
}
