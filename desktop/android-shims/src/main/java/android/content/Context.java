package android.content;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import android.content.res.Resources;
import android.net.Uri;

/**
 * Desktop Android runtime leaf. Provides the Context surface real Chimahon code
 * uses (files/cache dirs, preferences, resources, package name).
 */
public class Context {
    private final File filesDir;
    private final File cacheDir;
    private final File externalFilesDir;
    private final Resources resources = new Resources();
    private final Map<String, SharedPreferences> prefs = new HashMap<>();

    public Context() {
        this(resolveInternalBase());
    }

    /**
     * Internal files (DBs, prefs, cache, extension bundles) live in the same
     * Chimahon root as normal user files: {@code <root>/.chimahon-desktop}
     * next to {@code <root>/Chimahon} (downloads/local/backups). Created
     * fresh there from the first launch — there is no migration from older
     * locations and no existing installs to preserve. The onboarding storage
     * folder defaults into this root. {@code chimahon.dataDir} remains as a
     * dev/test override only.
     */
    private static File resolveInternalBase() {
        String override = System.getProperty("chimahon.dataDir");
        if (override != null && !override.isBlank()) {
            return new File(override);
        }
        return new File(android.os.Environment.getExternalStorageDirectory(), ".chimahon-desktop");
    }

    public Context(File baseDir) {
        this.filesDir = new File(baseDir, "files");
        this.cacheDir = new File(baseDir, "cache");
        this.externalFilesDir = new File(baseDir, "external");
        this.filesDir.mkdirs();
        this.cacheDir.mkdirs();
        this.externalFilesDir.mkdirs();
    }

    public Context getApplicationContext() { return this; }
    public void registerComponentCallbacks(ComponentCallbacks2 callback) { }
    public void unregisterComponentCallbacks(ComponentCallbacks2 callback) { }
    public File getFilesDir() { return filesDir; }
    public File getCacheDir() { return cacheDir; }
    public File getExternalFilesDir(String type) {
        if (type == null) return externalFilesDir;
        File dir = new File(externalFilesDir, type);
        dir.mkdirs();
        return dir;
    }
    /**
     * Desktop has a single storage location under the Chimahon root. AndroidX
     * {@code ContextCompat.getExternalFilesDirs} (used by DiskUtil/StorageInfo)
     * calls this API 19+ method directly, so keep the exact framework
     * signature even though there is only one entry.
     */
    public File[] getExternalFilesDirs(String type) {
        return new File[] { getExternalFilesDir(type) };
    }
    public File getExternalCacheDir() { return cacheDir; }
    public android.os.Looper getMainLooper() { return android.os.Looper.getMainLooper(); }
    public File getDir(String name, int mode) {
        File dir = new File(filesDir, name);
        dir.mkdirs();
        return dir;
    }
    public Resources getResources() { return resources; }
    public String getPackageName() { return "app.chimahon.desktop"; }
    public String getString(int resId) {
        return Resources.lookup(resId);
    }
    public CharSequence getText(int resId) {
        return getString(resId);
    }
    public String getString(int resId, Object... args) {
        String s = Resources.lookup(resId);
        if (s.isEmpty() || args == null || args.length == 0) return s;
        try { return String.format(s, args); } catch (Throwable t) { return s; }
    }
    public int getColor(int resId) {
        return resources.getColor(resId);
    }

    public synchronized SharedPreferences getSharedPreferences(String name, int mode) {
        return prefs.computeIfAbsent(
            name,
            n -> new desktopand.FileSharedPreferences(new File(filesDir, n + ".prefs"))
        );
    }

    public static final String NOTIFICATION_SERVICE = "notification";
    public static final String ACTIVITY_SERVICE = "activity";
    public static final String CONNECTIVITY_SERVICE = "connectivity";
    public static final String WIFI_SERVICE = "wifi";
    public static final String APP_OPS_SERVICE = "appops";
    public static final String POWER_SERVICE = "power";
    public static final String CLIPBOARD_SERVICE = "clipboard";
    public static final String WINDOW_SERVICE = "window";
    public static final String DISPLAY_SERVICE = "display";
    public static final String AUDIO_SERVICE = "audio";
    public static final String INPUT_METHOD_SERVICE = "input_method";
    public static final String JOB_SCHEDULER_SERVICE = "jobscheduler";
    public static final String MEDIA_PROJECTION_SERVICE = "media_projection";
    public static final String DOWNLOAD_SERVICE = "download";
    public static final String LOCALE_SERVICE = "locale";
    public static final String BIOMETRIC_SERVICE = "biometric";
    public static final int MODE_PRIVATE = 0;
    public static final int CONTEXT_INCLUDE_CODE = 0x00000001;
    public static final int CONTEXT_IGNORE_SECURITY = 0x00000002;
    private final android.app.ActivityManager mActivityManager = new android.app.ActivityManager();
    private final android.net.ConnectivityManager mConnectivityManager = new android.net.ConnectivityManager();
    private final android.net.wifi.WifiManager mWifiManager = new android.net.wifi.WifiManager();
    private final android.app.AppOpsManager mAppOpsManager = new android.app.AppOpsManager();
    private final android.os.PowerManager mPowerManager = new android.os.PowerManager();
    private final ClipboardManager mClipboardManager = new ClipboardManager();
    private final android.view.WindowManager mWindowManager = new android.view.WindowManager.DesktopWindowManager();
    private final android.hardware.display.DisplayManager mDisplayManager = new android.hardware.display.DisplayManager();
    private final android.media.AudioManager mAudioManager = new android.media.AudioManager();
    private final android.view.inputmethod.InputMethodManager mInputMethodManager = new android.view.inputmethod.InputMethodManager();
    private final android.app.job.JobScheduler mJobScheduler = new android.app.job.JobScheduler();
    private final android.media.projection.MediaProjectionManager mMediaProjectionManager = new android.media.projection.MediaProjectionManager();
    private final android.app.LocaleManager mLocaleManager = new android.app.LocaleManager();
    private final android.hardware.biometrics.BiometricManager mBiometricManager = new android.hardware.biometrics.BiometricManager();
    public Object getSystemService(String name) {
        if (NOTIFICATION_SERVICE.equals(name)) return android.app.NotificationManagerHolder.get();
        if (ACTIVITY_SERVICE.equals(name)) return mActivityManager;
        if (CONNECTIVITY_SERVICE.equals(name)) return mConnectivityManager;
        if (WIFI_SERVICE.equals(name)) return mWifiManager;
        if (APP_OPS_SERVICE.equals(name)) return mAppOpsManager;
        if (POWER_SERVICE.equals(name)) return mPowerManager;
        if (CLIPBOARD_SERVICE.equals(name)) return mClipboardManager;
        if (WINDOW_SERVICE.equals(name)) return mWindowManager;
        if (DISPLAY_SERVICE.equals(name)) return mDisplayManager;
        if (AUDIO_SERVICE.equals(name)) return mAudioManager;
        if (INPUT_METHOD_SERVICE.equals(name)) return mInputMethodManager;
        if (JOB_SCHEDULER_SERVICE.equals(name)) return mJobScheduler;
        if (MEDIA_PROJECTION_SERVICE.equals(name)) return mMediaProjectionManager;
        if (LOCALE_SERVICE.equals(name)) return mLocaleManager;
        if (BIOMETRIC_SERVICE.equals(name)) return mBiometricManager;
        return null;
    }
    @SuppressWarnings("unchecked")
    public <T> T getSystemService(Class<T> serviceClass) {
        if (serviceClass == android.app.ActivityManager.class) return (T) mActivityManager;
        if (serviceClass == android.app.NotificationManager.class) return (T) android.app.NotificationManagerHolder.get();
        if (serviceClass == android.net.ConnectivityManager.class) return (T) mConnectivityManager;
        if (serviceClass == android.net.wifi.WifiManager.class) return (T) mWifiManager;
        if (serviceClass == android.app.AppOpsManager.class) return (T) mAppOpsManager;
        if (serviceClass == android.os.PowerManager.class) return (T) mPowerManager;
        if (serviceClass == ClipboardManager.class) return (T) mClipboardManager;
        if (serviceClass == android.view.WindowManager.class) return (T) mWindowManager;
        if (serviceClass == android.hardware.display.DisplayManager.class) return (T) mDisplayManager;
        if (serviceClass == android.media.AudioManager.class) return (T) mAudioManager;
        if (serviceClass == android.view.inputmethod.InputMethodManager.class) return (T) mInputMethodManager;
        if (serviceClass == android.app.job.JobScheduler.class) return (T) mJobScheduler;
        if (serviceClass == android.media.projection.MediaProjectionManager.class) return (T) mMediaProjectionManager;
        if (serviceClass == android.app.LocaleManager.class) return (T) mLocaleManager;
        if (serviceClass == android.hardware.biometrics.BiometricManager.class) return (T) mBiometricManager;
        return null;
    }

    /** Main executor on desktop = the AWT event dispatch thread. */
    public java.util.concurrent.Executor getMainExecutor() {
        return javax.swing.SwingUtilities::invokeLater;
    }

    public java.util.concurrent.Executor getExecutor() {
        return java.util.concurrent.Executors.newCachedThreadPool();
    }

    public static final int RECEIVER_EXPORTED = 0x00000002;
    public static final int RECEIVER_NOT_EXPORTED = 0x00000004;

    public Context createConfigurationContext(android.content.res.Configuration overrideConfiguration) {
        // Must be a distinct instance: AppCompat's ContextThemeWrapper calls
        // createConfigurationContext(...).getResources() and would recurse on itself.
        return new ContextWrapper(this, overrideConfiguration);
    }
    public Context createDisplayContext(android.view.Display display) {
        return this;
    }
    public android.content.res.Resources.Theme getTheme() {
        return resources.getTheme();
    }
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter) { return registerReceiverInternal(receiver, filter); }
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter, int flags) { return registerReceiverInternal(receiver, filter); }
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter,
                                   String broadcastPermission, android.os.Handler scheduler, int flags) { return registerReceiverInternal(receiver, filter); }
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter,
                                   String broadcastPermission, android.os.Handler scheduler) { return registerReceiverInternal(receiver, filter); }
    public void unregisterReceiver(BroadcastReceiver receiver) {
        synchronized (RECEIVERS) {
            RECEIVERS.removeIf(pair -> pair[0] == receiver);
        }
    }
    public void sendBroadcast(Intent intent) { dispatchBroadcast(intent); }
    public void sendBroadcast(Intent intent, String receiverPermission) { dispatchBroadcast(intent); }
    public void sendOrderedBroadcast(Intent intent, String receiverPermission) { dispatchBroadcast(intent); }

    private static final java.util.List<Object[]> RECEIVERS = new java.util.ArrayList<>();

    private Intent registerReceiverInternal(BroadcastReceiver receiver, IntentFilter filter) {
        if (receiver != null && filter != null) {
            synchronized (RECEIVERS) {
                RECEIVERS.add(new Object[] { receiver, filter });
            }
        }
        return null;
    }

    private void dispatchBroadcast(Intent intent) {
        if (intent == null) return;
        java.util.List<Object[]> snapshot;
        synchronized (RECEIVERS) {
            snapshot = new java.util.ArrayList<>(RECEIVERS);
        }
        for (Object[] pair : snapshot) {
            IntentFilter filter = (IntentFilter) pair[1];
            if (filter.matchAction(intent.getAction())) {
                ((BroadcastReceiver) pair[0]).onReceive(this, intent);
            }
        }
    }
    /** Host-registered handler for activity starts (desktop navigation). */
    public static volatile java.util.function.Consumer<Intent> activityStartHandler;

    public void startActivity(Intent intent) {
        java.util.function.Consumer<Intent> handler = activityStartHandler;
        if (handler != null && intent != null) {
            handler.accept(intent);
        }
    }
    public void startActivityForResult(Intent intent, int code) { }
    public ContentResolver getContentResolver() { return new ContentResolver(); }
    public android.content.pm.PackageManager getPackageManager() { return new android.content.pm.PackageManager(); }
    public android.content.pm.ApplicationInfo getApplicationInfo() {
        android.content.pm.ApplicationInfo info = new android.content.pm.ApplicationInfo();
        info.packageName = getPackageName();
        info.name = "Chimahon Desktop";
        info.dataDir = filesDir.getParentFile() != null ? filesDir.getParentFile().getAbsolutePath() : filesDir.getAbsolutePath();
        info.sourceDir = info.dataDir;
        info.publicSourceDir = info.dataDir;
        return info;
    }
    public android.content.res.AssetManager getAssets() { return getResources().getAssets(); }
    public ClassLoader getClassLoader() { return getClass().getClassLoader(); }
    public Context createPackageContext(String packageName, int flags) throws android.content.pm.PackageManager.NameNotFoundException {
        return this;
    }
    public Context createWindowContext(int type, android.os.Bundle options) { return this; }
    public void grantUriPermission(String toPackage, Uri uri, int modeFlags) { }
    public android.content.res.TypedArray obtainStyledAttributes(int[] attrs) {
        return getResources().obtainStyledAttributes((android.util.AttributeSet) null, attrs);
    }
    public android.content.res.TypedArray obtainStyledAttributes(int resid, int[] attrs) {
        return getResources().obtainStyledAttributes(resid, attrs);
    }
    public android.content.res.TypedArray obtainStyledAttributes(android.util.AttributeSet set, int[] attrs) {
        return getResources().obtainStyledAttributes(set, attrs);
    }
    public android.content.res.TypedArray obtainStyledAttributes(android.util.AttributeSet set, int[] attrs, int defStyleAttr, int defStyleRes) {
        return getResources().obtainStyledAttributes(set, attrs, defStyleAttr, defStyleRes);
    }
    public ComponentName startService(Intent service) { return service != null ? service.getComponent() : null; }
    public ComponentName startForegroundService(Intent service) { return startService(service); }
    public boolean stopService(Intent service) { return false; }
    public boolean bindService(Intent service, ServiceConnection conn, int flags) { return false; }
    public void unbindService(ServiceConnection conn) { }
    public android.content.res.Configuration getResourcesConfiguration() { return resources.getConfiguration(); }
    public android.graphics.drawable.Drawable getDrawable(int resId) {
        return getResources().getDrawable(resId);
    }
    public android.graphics.drawable.Drawable getDrawable(int resId, android.content.res.Resources.Theme theme) {
        return getResources().getDrawable(resId, theme);
    }
    public void setTheme(int resId) { }
    public int checkSelfPermission(String permission) { return 0; }
    public int checkPermission(String permission, int pid, int uid) { return 0; }
    public String getOpPackageName() { return getPackageName(); }
    public boolean isRestricted() { return false; }
    public ContentResolver resolver() { return getContentResolver(); }
    public Uri parseUri(String s) { return Uri.parse(s); }
}

