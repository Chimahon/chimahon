package android.os;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

/** Desktop Android runtime leaf: Debug metrics backed by JVM ThreadMXBean. */
public class Debug {
    public static long threadCpuTimeNanos() {
        try {
            ThreadMXBean mx = ManagementFactory.getThreadMXBean();
            if (mx.isCurrentThreadCpuTimeSupported()) {
                return mx.getCurrentThreadCpuTime();
            }
        } catch (Throwable ignored) {
        }
        return System.nanoTime();
    }

    public static boolean isDebuggerConnected() { return false; }
}
