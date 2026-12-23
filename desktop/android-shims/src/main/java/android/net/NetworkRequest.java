package android.net;

import java.util.HashSet;
import java.util.Set;

/** Desktop Android runtime leaf: NetworkRequest + Builder. */
public class NetworkRequest {
    private final Set<Integer> capabilities;
    private final Set<Integer> transports;

    private NetworkRequest(Set<Integer> capabilities, Set<Integer> transports) {
        this.capabilities = capabilities;
        this.transports = transports;
    }

    public boolean hasCapability(int capability) { return capabilities.contains(capability); }
    public boolean hasTransport(int transportType) { return transports.contains(transportType); }
    public NetworkSpecifier getNetworkSpecifier() { return null; }

    public static class Builder {
        private final Set<Integer> capabilities = new HashSet<>();
        private final Set<Integer> transports = new HashSet<>();

        public Builder() { }

        public Builder addCapability(int capability) {
            capabilities.add(capability);
            return this;
        }

        public Builder removeCapability(int capability) {
            capabilities.remove(capability);
            return this;
        }

        public Builder addTransportType(int transportType) {
            transports.add(transportType);
            return this;
        }

        public NetworkRequest build() {
            return new NetworkRequest(new HashSet<>(capabilities), new HashSet<>(transports));
        }
    }
}
