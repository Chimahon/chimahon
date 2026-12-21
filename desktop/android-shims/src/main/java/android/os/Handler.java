package android.os;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;

/**
 * Desktop Android runtime leaf: Handler on the Swing event thread. Posts run on
 * the AWT event thread (the desktop main thread), delayed posts via a scheduler.
 */
public class Handler {

    public interface Callback {
        boolean handleMessage(Message msg);
    }

    private static final ScheduledExecutorService SCHEDULER =
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "desktop-handler");
            t.setDaemon(true);
            return t;
        });

    private final Looper looper;
    private final Callback callback;
    private final java.util.Map<Integer, java.util.List<ScheduledFuture<?>>> pendingMessages =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Runnable, java.util.List<PendingTask>> pendingCallbacks =
            new java.util.IdentityHashMap<>();

    private static final class PendingTask {
        volatile boolean cancelled;
        ScheduledFuture<?> future;
    }

    public Handler() {
        this(Looper.myLooper() != null ? Looper.myLooper() : Looper.getMainLooper(), null);
    }

    public Handler(Looper looper) {
        this(looper, null);
    }

    public Handler(Callback callback) {
        this(null, callback);
    }

    public Handler(Looper looper, Callback callback) {
        this.looper = looper != null ? looper : Looper.getMainLooper();
        this.callback = callback;
    }

    public static Handler createAsync(Looper looper) {
        return new Handler(looper);
    }

    public static Handler createAsync(Looper looper, Callback callback) {
        return new Handler(looper, callback);
    }

    public void handleMessage(Message msg) {
    }

    public void removeMessages(int what) {
        java.util.List<ScheduledFuture<?>> futures = pendingMessages.remove(what);
        if (futures != null) {
            synchronized (futures) {
                for (ScheduledFuture<?> future : futures) future.cancel(false);
            }
        }
    }

    public boolean hasMessages(int what) {
        java.util.List<ScheduledFuture<?>> futures = pendingMessages.get(what);
        if (futures == null) return false;
        synchronized (futures) {
            futures.removeIf(f -> f.isDone() || f.isCancelled());
            return !futures.isEmpty();
        }
    }

    public Looper getLooper() {
        return looper;
    }

    public boolean post(Runnable r) {
        if (r == null) return false;
        SwingUtilities.invokeLater(r);
        return true;
    }

    public boolean postDelayed(Runnable r, long delayMillis) {
        if (r == null) return false;
        PendingTask task = new PendingTask();
        synchronized (pendingCallbacks) {
            pendingCallbacks.computeIfAbsent(r, k -> new java.util.ArrayList<>()).add(task);
        }
        task.future = SCHEDULER.schedule(
            () -> SwingUtilities.invokeLater(() -> {
                synchronized (pendingCallbacks) {
                    java.util.List<PendingTask> list = pendingCallbacks.get(r);
                    if (list != null) {
                        list.remove(task);
                        if (list.isEmpty()) pendingCallbacks.remove(r);
                    }
                }
                if (!task.cancelled) r.run();
            }),
            Math.max(0, delayMillis),
            TimeUnit.MILLISECONDS
        );
        return true;
    }

    public boolean postAtFrontOfQueue(Runnable r) {
        return post(r);
    }

    public void removeCallbacks(Runnable r) {
        if (r == null) return;
        java.util.List<PendingTask> list;
        synchronized (pendingCallbacks) {
            list = pendingCallbacks.remove(r);
        }
        if (list != null) {
            for (PendingTask task : list) {
                task.cancelled = true;
                if (task.future != null) task.future.cancel(false);
            }
        }
    }

    public void removeCallbacksAndMessages(Object token) {
        if (token != null) return;
        java.util.List<PendingTask> all = new java.util.ArrayList<>();
        synchronized (pendingCallbacks) {
            for (java.util.List<PendingTask> l : pendingCallbacks.values()) all.addAll(l);
            pendingCallbacks.clear();
        }
        for (PendingTask task : all) {
            task.cancelled = true;
            if (task.future != null) task.future.cancel(false);
        }
        for (Integer key : new java.util.ArrayList<>(pendingMessages.keySet())) {
            removeMessages(key);
        }
    }

    public Message obtainMessage() {
        return Message.obtain(this);
    }

    public Message obtainMessage(int what) {
        return Message.obtain(this, what);
    }

    public Message obtainMessage(int what, Object obj) {
        return Message.obtain(this, what, obj);
    }

    public boolean sendMessage(Message msg) {
        msg.target = this;
        return post(() -> dispatchMessage(msg));
    }

    public boolean sendEmptyMessage(int what) {
        Message m = Message.obtain(this, what);
        return sendMessage(m);
    }

    public boolean sendEmptyMessageDelayed(int what, long delayMillis) {
        Message m = Message.obtain(this, what);
        return sendMessageDelayed(m, delayMillis);
    }

    public boolean sendMessageDelayed(Message msg, long delayMillis) {
        msg.target = this;
        ScheduledFuture<?> future = SCHEDULER.schedule(
            () -> {
                dequeueMessage(msg.what);
                SwingUtilities.invokeLater(() -> dispatchMessage(msg));
            },
            Math.max(0, delayMillis),
            TimeUnit.MILLISECONDS
        );
        pendingMessages.computeIfAbsent(msg.what, k -> new java.util.ArrayList<>()).add(future);
        return true;
    }

    private void dequeueMessage(int what) {
        java.util.List<ScheduledFuture<?>> futures = pendingMessages.get(what);
        if (futures != null) {
            synchronized (futures) {
                futures.removeIf(ScheduledFuture::isDone);
            }
        }
    }

    public void dispatchMessage(Message msg) {
        if (msg.callback != null) {
            msg.callback.run();
        } else if (callback != null) {
            callback.handleMessage(msg);
        } else {
            handleMessage(msg);
        }
    }
}
