package android.app;

import android.content.Context;
import java.io.File;

/**
 * Desktop Android runtime leaf: the Application surface Chimahon code touches
 * (application context, process name, lifecycle callback registration).
 * Production replacement: generated from the real AOSP signature list.
 */
public class Application extends Context implements android.content.ComponentCallbacks2 {

    public Application() {
        super();
    }

    public Application(File baseDir) {
        super(baseDir);
    }

    public void onCreate() { }

    public void onTerminate() { }

    public void onLowMemory() { }

    public void onTrimMemory(int level) { }

    public void onConfigurationChanged(android.content.res.Configuration newConfig) { }

    public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks callback) { }

    public void unregisterActivityLifecycleCallbacks(ActivityLifecycleCallbacks callback) { }

    public void registerComponentCallbacks(ComponentCallbacks callback) { }

    public void unregisterComponentCallbacks(ComponentCallbacks callback) { }

    /** API 28+ accessor used by Chimahon startup. */
    public String getProcessName() {
        return getPackageName();
    }

    public interface ActivityLifecycleCallbacks {
        default void onActivityCreated(Activity activity, android.os.Bundle savedInstanceState) { }
        default void onActivityStarted(Activity activity) { }
        default void onActivityResumed(Activity activity) { }
        default void onActivityPaused(Activity activity) { }
        default void onActivityStopped(Activity activity) { }
        default void onActivitySaveInstanceState(Activity activity, android.os.Bundle outState) { }
        default void onActivityDestroyed(Activity activity) { }
    }

    public interface ComponentCallbacks {
        default void onConfigurationChanged(android.content.res.Configuration newConfig) { }
        default void onLowMemory() { }
    }
}
