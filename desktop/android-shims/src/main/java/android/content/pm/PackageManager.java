package android.content.pm;

/** Minimal PackageManager. */
public class PackageManager {
    public static final int GET_META_DATA = 128;
    public static final int GET_SIGNATURES = 64;
    public static final int GET_SIGNING_CERTIFICATES = 0x08000000;
    public static final int GET_PERMISSIONS = 0x00001000;
    public static final int GET_CONFIGURATIONS = 0x00004000;
    public static final int MATCH_DEFAULT_ONLY = 0x00010000;
    public static final int PERMISSION_GRANTED = 0;
    public static final int PERMISSION_DENIED = -1;
    public static final String FEATURE_PICTURE_IN_PICTURE = "android.software.picture_in_picture";
    public static final String FEATURE_CAMERA_ANY = "android.hardware.camera.any";
    public static final String FEATURE_WEBVIEW = "android.software.webview";

    private final PackageInstaller packageInstaller = new PackageInstaller();

    private static boolean isSupportedDesktopPickerIntent(android.content.Intent intent) {
        if (intent == null) return false;
        String action = intent.getAction();
        return android.content.Intent.ACTION_OPEN_DOCUMENT_TREE.equals(action)
                || android.content.Intent.ACTION_OPEN_DOCUMENT.equals(action)
                || android.content.Intent.ACTION_CREATE_DOCUMENT.equals(action)
                || android.content.Intent.ACTION_GET_CONTENT.equals(action);
    }

    private static ResolveInfo desktopPickerResolveInfo() {
        ResolveInfo ri = new ResolveInfo();
        ri.activityInfo = new ActivityInfo();
        ri.activityInfo.packageName = "app.chimahon.desktop";
        ri.activityInfo.name = "desktop.util.NativeFileDialogs";
        return ri;
    }

    public java.util.List<ResolveInfo> queryIntentActivities(android.content.Intent intent, int flags) {
        if (isSupportedDesktopPickerIntent(intent)) return java.util.List.of(desktopPickerResolveInfo());
        return java.util.List.of();
    }
    public java.util.List<ResolveInfo> queryIntentActivities(android.content.Intent intent, ResolveInfoFlags flags) {
        return queryIntentActivities(intent, 0);
    }
    public ResolveInfo resolveActivity(android.content.Intent intent, int flags) {
        if (isSupportedDesktopPickerIntent(intent)) return desktopPickerResolveInfo();
        return null;
    }
    public ResolveInfo resolveActivity(android.content.Intent intent, ResolveInfoFlags flags) {
        return resolveActivity(intent, 0);
    }
    public ProviderInfo resolveContentProvider(String authority, int flags) { return null; }
    public PackageInstaller getPackageInstaller() { return packageInstaller; }
    public boolean hasSystemFeature(String featureName) { return FEATURE_WEBVIEW.equals(featureName) && desktopand.webkit.NativeWebViewBridge.isInstalled(); }
    public boolean canRequestPackageInstalls() { return true; }
    public android.content.Intent getLaunchIntentForPackage(String packageName) { return null; }
    public String getInstallerPackageName(String packageName) { return null; }
    public String[] getPackagesForUid(int uid) { return new String[] { "app.chimahon.desktop" }; }
    public boolean isPackageInstalled(String packageName) { return false; }

    public java.util.List<ApplicationInfo> getInstalledApplications(int flags) { return java.util.List.of(); }
    public java.util.List<ApplicationInfo> getInstalledApplications(ApplicationInfoFlags flags) { return java.util.List.of(); }
    public java.util.List<PackageInfo> getInstalledPackages(int flags) { return java.util.List.of(); }
    public java.util.List<PackageInfo> getInstalledPackages(PackageInfoFlags flags) { return java.util.List.of(); }
    public ApplicationInfo getApplicationInfo(String pkg, int flags) throws NameNotFoundException { throw new NameNotFoundException(); }
    public ApplicationInfo getApplicationInfo(String pkg, ApplicationInfoFlags flags) throws NameNotFoundException { throw new NameNotFoundException(); }
    public PackageInfo getPackageInfo(String pkg, int flags) throws NameNotFoundException { throw new NameNotFoundException(); }
    public PackageInfo getPackageInfo(String pkg, PackageInfoFlags flags) throws NameNotFoundException { throw new NameNotFoundException(); }
    public PackageInfo getPackageArchiveInfo(String archiveFilePath, int flags) { return null; }
    public PackageInfo getPackageArchiveInfo(String archiveFilePath, PackageInfoFlags flags) { return null; }
    public android.content.res.Resources getResourcesForApplication(ApplicationInfo info) {
        if (info == null) return new android.content.res.Resources();
        String path = desktopand.ResourceTable.getRegisteredPackageIcon(info.packageName);
        if (path == null && info.sourceDir != null) {
            java.io.File candidate = new java.io.File(info.sourceDir, "icon.png");
            if (candidate.isFile()) path = candidate.getAbsolutePath();
        }
        return path != null ? new ExtensionResources(path) : new android.content.res.Resources();
    }
    public android.content.res.Resources getResourcesForApplication(String pkg) throws NameNotFoundException {
        String path = desktopand.ResourceTable.getRegisteredPackageIcon(pkg);
        return path != null ? new ExtensionResources(path) : new android.content.res.Resources();
    }
    public CharSequence getApplicationLabel(ApplicationInfo info) {
        return info != null && info.name != null ? info.name : "";
    }

    private static final class ExtensionResources extends android.content.res.Resources {
        private final java.io.File iconFile;

        ExtensionResources(String iconPath) {
            this.iconFile = iconPath != null ? new java.io.File(iconPath) : null;
        }

        @Override
        public android.graphics.drawable.Drawable getDrawable(int id) {
            return getDrawableForDensity(id, 0, null);
        }

        @Override
        public android.graphics.drawable.Drawable getDrawable(int id, Theme theme) {
            return getDrawableForDensity(id, 0, theme);
        }

        @Override
        public android.graphics.drawable.Drawable getDrawableForDensity(int id, int density, Theme theme) {
            if (iconFile != null && iconFile.isFile()) {
                android.graphics.drawable.Drawable d = desktopand.ResourceTable.decodeDrawable(iconFile);
                if (d != null) return d;
            }
            return super.getDrawableForDensity(id, density, theme);
        }
    }

    public static class NameNotFoundException extends Exception { }

    /** API 33+ typed flags. */
    public static final class ResolveInfoFlags {
        private final long value;

        private ResolveInfoFlags(long value) { this.value = value; }

        public static ResolveInfoFlags of(long value) { return new ResolveInfoFlags(value); }

        public long getValue() { return value; }
    }

    /** API 33+ typed flags. */
    public static final class PackageInfoFlags {
        private final long value;

        private PackageInfoFlags(long value) { this.value = value; }

        public static PackageInfoFlags of(long value) { return new PackageInfoFlags(value); }

        public long getValue() { return value; }
    }

    /** API 33+ typed flags. */
    public static final class ApplicationInfoFlags {
        private final long value;

        private ApplicationInfoFlags(long value) { this.value = value; }

        public static ApplicationInfoFlags of(long value) { return new ApplicationInfoFlags(value); }

        public long getValue() { return value; }
    }
}
