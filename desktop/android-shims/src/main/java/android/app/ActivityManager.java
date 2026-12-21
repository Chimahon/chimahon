package android.app;

/** Desktop Android runtime leaf: memory queries for DeviceUtil.isLowRamDevice. */
public class ActivityManager {

    public static class MemoryInfo {
        public long totalMem;
        public long availMem;
        public long threshold;
        public boolean lowMemory;
    }

    public static class RunningAppProcessInfo {
        public int pid;
        public String processName;
    }

    public static class RunningServiceInfo {
        public android.content.ComponentName service;
        public int pid;
        public String process;
        public boolean foreground;
    }

    public java.util.List<RunningServiceInfo> getRunningServices(int maxNum) {
        return java.util.Collections.emptyList();
    }

    public void getMemoryInfo(MemoryInfo out) {
        if (out == null) return;
        long total = 0L;
        try {
            java.lang.management.OperatingSystemMXBean os =
                    java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
                total = sun.getTotalMemorySize();
            }
        } catch (Throwable ignored) {
        }
        if (total <= 0L) total = Runtime.getRuntime().maxMemory();
        out.totalMem = total;
        out.availMem = Runtime.getRuntime().freeMemory();
        out.lowMemory = false;
    }

    public boolean isLowRamDevice() {
        MemoryInfo info = new MemoryInfo();
        getMemoryInfo(info);
        return info.totalMem < 3L * 1024L * 1024L * 1024L;
    }

    public java.util.List<RunningAppProcessInfo> getRunningAppProcesses() {
        return java.util.Collections.emptyList();
    }

    public int getLauncherLargeIconSize() {
        return 192;
    }

    /** Heap size class in MB (Coil memory sizing); derived from the JVM heap cap. */
    public int getMemoryClass() {
        long heapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L);
        long memoryClass = Math.max(64L, Math.min(1024L, heapMb / 4L));
        return (int) memoryClass;
    }
}
