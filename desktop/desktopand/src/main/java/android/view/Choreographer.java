package android.view;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Desktop Android runtime leaf: Choreographer frame callback scheduler (60Hz). */
public final class Choreographer {
    public interface FrameCallback {
        void doFrame(long frameTimeNanos);
    }

    private static final Choreographer INSTANCE = new Choreographer();
    private static final ScheduledExecutorService EXECUTOR = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "desktop-choreographer");
        t.setDaemon(true);
        return t;
    });
    private final Map<FrameCallback, ScheduledFuture<?>> pending = new ConcurrentHashMap<>();

    private Choreographer() { }

    public static Choreographer getInstance() { return INSTANCE; }

    public void postFrameCallback(FrameCallback callback) {
        if (callback == null) return;
        ScheduledFuture<?> future = EXECUTOR.schedule(() -> {
            pending.remove(callback);
            javax.swing.SwingUtilities.invokeLater(() -> callback.doFrame(System.nanoTime()));
        }, 16, TimeUnit.MILLISECONDS);
        ScheduledFuture<?> prev = pending.put(callback, future);
        if (prev != null) prev.cancel(false);
    }

    public void postFrameCallbackDelayed(FrameCallback callback, long delayMillis) {
        if (callback == null) return;
        ScheduledFuture<?> future = EXECUTOR.schedule(() -> {
            pending.remove(callback);
            javax.swing.SwingUtilities.invokeLater(() -> callback.doFrame(System.nanoTime()));
        }, Math.max(0L, delayMillis), TimeUnit.MILLISECONDS);
        ScheduledFuture<?> prev = pending.put(callback, future);
        if (prev != null) prev.cancel(false);
    }

    public void removeFrameCallback(FrameCallback callback) {
        if (callback == null) return;
        ScheduledFuture<?> f = pending.remove(callback);
        if (f != null) f.cancel(false);
    }
}
