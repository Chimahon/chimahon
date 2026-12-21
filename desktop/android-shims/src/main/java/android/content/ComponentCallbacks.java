package android.content;

import android.content.res.Configuration;

/** Desktop Android runtime leaf: ComponentCallbacks interface (supertype of Fragment). */
public interface ComponentCallbacks {
    void onConfigurationChanged(Configuration newConfig);
    void onLowMemory();
}
