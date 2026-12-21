package android.os;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Desktop Android runtime leaf: StrictMode policy holder.
 * OkHttp's Android platform calls noteSlowCall(); policies are stored
 * per-thread but never enforced on desktop (no VM violations to report).
 */
public final class StrictMode {

    private static final ThreadLocal<ThreadPolicy> THREAD_POLICY = new ThreadLocal<>();
    private static final AtomicReference<VmPolicy> VM_POLICY = new AtomicReference<>(VmPolicy.LAX);

    private StrictMode() {}

    public static void noteSlowCall(String tag) {
        // No-op on desktop.
    }

    public static ThreadPolicy getThreadPolicy() {
        ThreadPolicy policy = THREAD_POLICY.get();
        return policy != null ? policy : ThreadPolicy.LAX;
    }

    public static void setThreadPolicy(ThreadPolicy policy) {
        THREAD_POLICY.set(policy != null ? policy : ThreadPolicy.LAX);
    }

    public static VmPolicy getVmPolicy() {
        return VM_POLICY.get();
    }

    public static void setVmPolicy(VmPolicy policy) {
        VM_POLICY.set(policy != null ? policy : VmPolicy.LAX);
    }

    public static ThreadPolicy allowThreadDiskReads() {
        ThreadPolicy policy = getThreadPolicy();
        THREAD_POLICY.set(policy);
        return policy;
    }

    public static ThreadPolicy allowThreadDiskWrites() {
        ThreadPolicy policy = getThreadPolicy();
        THREAD_POLICY.set(policy);
        return policy;
    }

    public static class ThreadPolicy {
        public static final ThreadPolicy LAX = new ThreadPolicy(0);

        private final int mask;

        private ThreadPolicy(int mask) {
            this.mask = mask;
        }

        public static final class Builder {
            private int mask;

            public Builder() {}
            public Builder(ThreadPolicy policy) {
                if (policy != null) mask = policy.mask;
            }

            public Builder detectAll() { return this; }
            public Builder detectDiskReads() { return this; }
            public Builder detectDiskWrites() { return this; }
            public Builder detectNetwork() { return this; }
            public Builder detectCustomSlowCalls() { return this; }
            public Builder penaltyLog() { return this; }
            public Builder penaltyDeath() { return this; }
            public Builder permitAll() { mask = 0; return this; }
            public ThreadPolicy build() { return new ThreadPolicy(mask); }
        }
    }

    public static class VmPolicy {
        public static final VmPolicy LAX = new VmPolicy(0);

        private final int mask;

        private VmPolicy(int mask) {
            this.mask = mask;
        }

        public static final class Builder {
            private int mask;

            public Builder() {}
            public Builder(VmPolicy policy) {
                if (policy != null) mask = policy.mask;
            }

            public Builder detectAll() { return this; }
            public Builder detectLeakedClosableObjects() { return this; }
            public Builder penaltyLog() { return this; }
            public Builder penaltyDeath() { return this; }
            public VmPolicy build() { return new VmPolicy(mask); }
        }
    }

    public interface OnThreadViolationListener {
        void onThreadViolation(ThreadPolicy threadPolicy);
    }

    public interface DeathCallback {
        void onDeathInvoked(Throwable cause);
    }
}
