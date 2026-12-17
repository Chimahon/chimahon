package android.net;

/** Desktop Android runtime leaf: network capability flags. */
public final class NetworkCapabilities {
    public static final int TRANSPORT_CELLULAR = 0;
    public static final int TRANSPORT_WIFI = 1;
    public static final int TRANSPORT_BLUETOOTH = 2;
    public static final int TRANSPORT_ETHERNET = 3;
    public static final int TRANSPORT_VPN = 4;
    public static final int TRANSPORT_WIFI_AWARE = 5;
    public static final int TRANSPORT_LOWPAN = 6;

    public static final int NET_CAPABILITY_NOT_METERED = 11;
    public static final int NET_CAPABILITY_INTERNET = 12;
    public static final int NET_CAPABILITY_NOT_RESTRICTED = 13;
    public static final int NET_CAPABILITY_TRUSTED = 14;
    public static final int NET_CAPABILITY_NOT_VPN = 15;
    public static final int NET_CAPABILITY_VALIDATED = 16;

    public boolean hasCapability(int capability) {
        return capability == NET_CAPABILITY_INTERNET
                || capability == NET_CAPABILITY_VALIDATED
                || capability == NET_CAPABILITY_NOT_METERED
                || capability == NET_CAPABILITY_NOT_RESTRICTED
                || capability == NET_CAPABILITY_TRUSTED
                || capability == NET_CAPABILITY_NOT_VPN;
    }

    public boolean hasTransport(int transportType) {
        return transportType == TRANSPORT_WIFI || transportType == TRANSPORT_ETHERNET;
    }
}
