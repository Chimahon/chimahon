package android.net.wifi;

/** Desktop Android runtime leaf: WifiInfo carrier. */
public class WifiInfo {
    public String getSSID() { return "<unknown ssid>"; }
    public String getBSSID() { return "02:00:00:00:00:00"; }
    public int getNetworkId() { return -1; }
    public int getRssi() { return -50; }
    public int getLinkSpeed() { return 100; }
}
