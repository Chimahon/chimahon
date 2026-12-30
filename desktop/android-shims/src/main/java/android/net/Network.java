package android.net;

/** Desktop Android runtime leaf: opaque network handle. */
public class Network {
    private final int netId;

    public Network(int netId) {
        this.netId = netId;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Network && ((Network) o).netId == netId;
    }

    @Override
    public int hashCode() {
        return netId;
    }
}
