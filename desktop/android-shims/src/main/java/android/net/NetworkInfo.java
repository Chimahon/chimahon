package android.net;

/** Desktop Android runtime leaf: active network info. */
public class NetworkInfo {
    private final int type;
    private final boolean connected;

    public NetworkInfo(int type, boolean connected) {
        this.type = type;
        this.connected = connected;
    }

    public boolean isConnected() {
        return connected;
    }

    public boolean isConnectedOrConnecting() {
        return connected;
    }

    public boolean isAvailable() {
        return connected;
    }

    public int getType() {
        return type;
    }
}
