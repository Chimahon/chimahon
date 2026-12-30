package android.provider;

/** Desktop Android runtime leaf: settings intent actions. */
public class Settings {
    public static final String ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION =
        "android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION";
    public static final String ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION =
        "android.settings.MANAGE_ALL_FILES_ACCESS_PERMISSION";
    public static final String ACTION_APPLICATION_DETAILS_SETTINGS =
        "android.settings.APPLICATION_DETAILS_SETTINGS";
    public static final String ACTION_SETTINGS = "android.settings.SETTINGS";
    public static final String ACTION_WIFI_SETTINGS = "android.settings.WIFI_SETTINGS";
    public static final String ACTION_WIRELESS_SETTINGS = "android.settings.WIRELESS_SETTINGS";
    public static final String ACTION_MANAGE_OVERLAY_PERMISSION = "android.settings.action.MANAGE_OVERLAY_PERMISSION";
    public static final String ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS = "android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS";
    public static final String ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS = "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS";
    public static final String ACTION_MANAGE_UNKNOWN_APP_SOURCES = "android.settings.MANAGE_UNKNOWN_APP_SOURCES";
    public static final String ACTION_APP_NOTIFICATION_SETTINGS = "android.settings.APP_NOTIFICATION_SETTINGS";
    public static final String EXTRA_APP_PACKAGE = "android.provider.extra.APP_PACKAGE";

    public static boolean canDrawOverlays(android.content.Context context) {
        return false;
    }

    public static final class System {
        public static final android.net.Uri DEFAULT_NOTIFICATION_URI = android.net.Uri.parse("content://settings/system/notification_sound");
        public static final String SCREEN_BRIGHTNESS = "screen_brightness";
        public static final String SCREEN_BRIGHTNESS_MODE = "screen_brightness_mode";
        public static final int SCREEN_BRIGHTNESS_MODE_AUTOMATIC = 1;

        public static float getFloat(android.content.ContentResolver cr, String name) throws SettingNotFoundException {
            throw new SettingNotFoundException(name);
        }
        public static float getFloat(android.content.ContentResolver cr, String name, float def) { return def; }
        public static int getInt(android.content.ContentResolver cr, String name, int def) { return def; }
        public static String getString(android.content.ContentResolver cr, String name) { return null; }
    }

    public static class SettingNotFoundException extends Exception {
        public SettingNotFoundException(String msg) { super(msg); }
    }

    public static final class Secure {
        public static String getString(android.content.ContentResolver resolver, String name) { return null; }
        public static int getInt(android.content.ContentResolver resolver, String name, int def) { return def; }
    }

    /** Desktop runtime leaf: reads fall back to the caller-provided defaults. */
    public static final class Global {
        public static final String ANIMATOR_DURATION_SCALE = "animator_duration_scale";
        public static float getFloat(android.content.ContentResolver resolver, String name, float def) { return def; }
        public static int getInt(android.content.ContentResolver resolver, String name, int def) { return def; }
        public static String getString(android.content.ContentResolver resolver, String name) { return null; }
    }
}
