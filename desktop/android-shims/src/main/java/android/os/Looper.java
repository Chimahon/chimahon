package android.os;

/** Desktop Android runtime leaf: Looper recognizing Swing EDT as the main UI thread. */
public final class Looper {
    private static final Looper MAIN = new Looper(true);
    private static final ThreadLocal<Looper> CURRENT = new ThreadLocal<>();

    private final Thread thread;
    private final boolean main;

    private Looper(boolean main) {
        this.main = main;
        this.thread = Thread.currentThread();
    }

    public static void prepare() {
        if (CURRENT.get() == null) CURRENT.set(new Looper(false));
    }

    public static Looper myLooper() {
        if (javax.swing.SwingUtilities.isEventDispatchThread()) return MAIN;
        return CURRENT.get();
    }

    public static Looper getMainLooper() { return MAIN; }

    public static void loop() { }

    public Thread getThread() {
        if (main && javax.swing.SwingUtilities.isEventDispatchThread()) {
            return Thread.currentThread();
        }
        return thread;
    }

    public boolean isCurrentThread() {
        if (main && javax.swing.SwingUtilities.isEventDispatchThread()) {
            return true;
        }
        return Thread.currentThread() == thread;
    }

    public void quit() { }

    public void quitSafely() { }
}
