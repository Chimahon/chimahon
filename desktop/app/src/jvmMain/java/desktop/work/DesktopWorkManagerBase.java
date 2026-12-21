package desktop.work;

import androidx.work.WorkManager;

/** Bridges WorkManager's Kotlin-internal constructor for DesktopWorkManager. */
public abstract class DesktopWorkManagerBase extends WorkManager {
    protected DesktopWorkManagerBase() {
        super();
    }
}
