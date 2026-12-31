package android.content;

/** Desktop Android runtime leaf: context wrapper delegating to a base context. */
public class ContextWrapper extends Context {

    private Context base;
    private android.content.res.Resources configurationResources;

    public ContextWrapper(Context base) {
        this.base = base;
    }

    ContextWrapper(Context base, android.content.res.Configuration configuration) {
        this.base = base;
        configurationResources = new android.content.res.Resources(configuration);
    }

    protected ContextWrapper() { }

    protected void attachBaseContext(Context base) {
        this.base = base;
    }

    public Context getBaseContext() {
        return base;
    }

    @Override
    public Context getApplicationContext() {
        return base != null ? base.getApplicationContext() : this;
    }

    @Override
    public Context createConfigurationContext(android.content.res.Configuration overrideConfiguration) {
        // Wrap the base context rather than this wrapper: AppCompat's
        // ContextThemeWrapper overrides getResources() and delegates through
        // this wrapper, so wrapping `this` would recurse forever.
        return new ContextWrapper(base != null ? base : this, overrideConfiguration);
    }

    @Override
    public android.content.res.Resources getResources() {
        if (configurationResources != null) return configurationResources;
        return base != null ? base.getResources() : super.getResources();
    }

    @Override
    public android.content.res.Resources.Theme getTheme() {
        return base != null ? base.getTheme() : super.getTheme();
    }

    @Override
    public String getPackageName() {
        return base != null ? base.getPackageName() : super.getPackageName();
    }

    @Override
    public java.io.File getFilesDir() {
        return base != null ? base.getFilesDir() : super.getFilesDir();
    }

    @Override
    public java.io.File getCacheDir() {
        return base != null ? base.getCacheDir() : super.getCacheDir();
    }

    @Override
    public java.io.File getExternalFilesDir(String type) {
        return base != null ? base.getExternalFilesDir(type) : super.getExternalFilesDir(type);
    }

    @Override
    public java.io.File[] getExternalFilesDirs(String type) {
        return base != null ? base.getExternalFilesDirs(type) : super.getExternalFilesDirs(type);
    }

    @Override
    public java.io.File getExternalCacheDir() {
        return base != null ? base.getExternalCacheDir() : super.getExternalCacheDir();
    }

    @Override
    public Object getSystemService(String name) {
        return base != null ? base.getSystemService(name) : super.getSystemService(name);
    }

    @Override
    public <T> T getSystemService(Class<T> serviceClass) {
        return base != null ? base.getSystemService(serviceClass) : super.getSystemService(serviceClass);
    }

    @Override
    public android.content.SharedPreferences getSharedPreferences(String name, int mode) {
        return base != null ? base.getSharedPreferences(name, mode) : super.getSharedPreferences(name, mode);
    }

    @Override
    public void startActivity(Intent intent) {
        if (base != null) {
            base.startActivity(intent);
        } else {
            super.startActivity(intent);
        }
    }

    @Override
    public android.content.pm.ApplicationInfo getApplicationInfo() {
        return base != null ? base.getApplicationInfo() : super.getApplicationInfo();
    }

    @Override
    public android.content.res.AssetManager getAssets() {
        return base != null ? base.getAssets() : super.getAssets();
    }
}
