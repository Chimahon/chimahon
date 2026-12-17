package android.net;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/** Desktop Android runtime leaf: ConnectivityManager backed by active desktop networking. */
public class ConnectivityManager {
    public static final int TYPE_MOBILE = 0;
    public static final int TYPE_WIFI = 1;
    public static final int TYPE_ETHERNET = 9;

    public static class NetworkCallback {
        public void onAvailable(Network network) { }
        public void onLost(Network network) { }
        public void onCapabilitiesChanged(Network network, NetworkCapabilities networkCapabilities) { }
    }

    private static final Network ACTIVE_NETWORK = new Network(1);
    private static final NetworkCapabilities ACTIVE_CAPS = new NetworkCapabilities();
    private static final NetworkInfo ACTIVE_INFO = new NetworkInfo(TYPE_WIFI, true);
    private final Set<NetworkCallback> callbacks = new CopyOnWriteArraySet<>();

    public Network getActiveNetwork() {
        return ACTIVE_NETWORK;
    }

    public NetworkInfo getActiveNetworkInfo() {
        return ACTIVE_INFO;
    }

    public NetworkCapabilities getNetworkCapabilities(Network network) {
        return network != null ? ACTIVE_CAPS : null;
    }

    public boolean isActiveNetworkMetered() {
        return false;
    }

    public void registerDefaultNetworkCallback(NetworkCallback networkCallback) {
        if (networkCallback != null) {
            callbacks.add(networkCallback);
            networkCallback.onAvailable(ACTIVE_NETWORK);
            networkCallback.onCapabilitiesChanged(ACTIVE_NETWORK, ACTIVE_CAPS);
        }
    }

    public void unregisterNetworkCallback(NetworkCallback networkCallback) {
        if (networkCallback != null) {
            callbacks.remove(networkCallback);
        }
    }
}
