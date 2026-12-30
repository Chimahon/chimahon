package android.os;

/** Desktop Android runtime leaf: Process identifiers and priority stubs. */
public class Process {
    public static final int THREAD_PRIORITY_DEFAULT = 0;
    public static final int THREAD_PRIORITY_BACKGROUND = 10;
    public static final int THREAD_PRIORITY_LOWEST = 19;

    public static int myPid() {
        return (int) ProcessHandle.current().pid();
    }

    public static int myUid() {
        return 1000;
    }

    public static int myTid() {
        @SuppressWarnings("deprecation") long id = Thread.currentThread().getId(); return (int) id;
    }

    public static void setThreadPriority(int priority) { }
    public static void setThreadPriority(int tid, int priority) { }
}
