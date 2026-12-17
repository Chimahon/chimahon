package android.net.wifi;

/** Desktop Android runtime leaf: desktop connections are treated as unmetered. */
public class WifiManager {
    public static final int WIFI_STATE_ENABLED = 3;
    public static final int WIFI_MODE_FULL = 1;
    public static final int WIFI_MODE_FULL_HIGH_PERF = 3;
    public static final int WIFI_MODE_FULL_LOW_LATENCY = 4;

    private final WifiInfo connectionInfo = new WifiInfo();

    public boolean isWifiEnabled() {
        return true;
    }

    public int getWifiState() {
        return WIFI_STATE_ENABLED;
    }

    public WifiInfo getConnectionInfo() {
        return connectionInfo;
    }

    public WifiLock createWifiLock(int lockType, String tag) {
        return new WifiLock();
    }

    public WifiLock createWifiLock(String tag) {
        return new WifiLock();
    }

    public class WifiLock {
        private boolean held;

        public void acquire() { held = true; }
        public void release() { held = false; }
        public boolean isHeld() { return held; }
        public void setReferenceCounted(boolean refCounted) { }
    }
}
