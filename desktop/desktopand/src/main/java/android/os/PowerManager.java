package android.os;

/** Desktop Android runtime leaf: PowerManager (no mobile battery optimization restrictions). */
public class PowerManager {
    public static final int PARTIAL_WAKE_LOCK = 0x00000001;
    public static final int SCREEN_DIM_WAKE_LOCK = 0x00000006;
    public static final int SCREEN_BRIGHT_WAKE_LOCK = 0x0000000a;
    public static final int FULL_WAKE_LOCK = 0x0000001a;
    public static final int ACQUIRE_CAUSES_WAKEUP = 0x10000000;
    public static final int ON_AFTER_RELEASE = 0x20000000;

    public boolean isIgnoringBatteryOptimizations(String packageName) {
        return true;
    }

    public boolean isInteractive() {
        return true;
    }

    public boolean isScreenOn() {
        return true;
    }

    public boolean isPowerSaveMode() {
        return false;
    }

    public WakeLock newWakeLock(int levelAndFlags, String tag) {
        return new WakeLock(tag);
    }

    public final class WakeLock {
        private final String tag;
        private boolean held;
        private boolean referenceCounted = true;
        private int count;

        WakeLock(String tag) {
            this.tag = tag;
        }

        public void setReferenceCounted(boolean value) {
            this.referenceCounted = value;
        }

        public synchronized void acquire() {
            count++;
            held = true;
        }

        public synchronized void acquire(long timeout) {
            acquire();
        }

        public synchronized void release() {
            if (referenceCounted) {
                if (count > 0) count--;
                if (count == 0) held = false;
            } else {
                count = 0;
                held = false;
            }
        }

        public synchronized void release(int flags) {
            release();
        }

        public synchronized boolean isHeld() {
            return held;
        }
    }
}
