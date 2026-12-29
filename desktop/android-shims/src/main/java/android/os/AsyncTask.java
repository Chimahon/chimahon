package android.os;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.SwingUtilities;

/** Desktop Android runtime leaf: AsyncTask backed by worker threads + UI-thread callbacks. */
public abstract class AsyncTask<Params, Progress, Result> {
    private static final AtomicInteger THREAD_ID = new AtomicInteger(1);
    private static final int POOL_SIZE = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors()));

    public static final Executor THREAD_POOL_EXECUTOR = Executors.newFixedThreadPool(POOL_SIZE, r -> {
        Thread t = new Thread(r, "AsyncTask-" + THREAD_ID.getAndIncrement());
        t.setDaemon(true);
        return t;
    });

    public static final Executor SERIAL_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "AsyncTask-Serial");
        t.setDaemon(true);
        return t;
    });

    private volatile boolean cancelled;

    protected abstract Result doInBackground(Params... params);

    protected void onPreExecute() {
    }

    protected void onPostExecute(Result result) {
    }

    protected void onProgressUpdate(Progress... values) {
    }

    protected void onCancelled(Result result) {
    }

    protected void onCancelled() {
    }

    public final AsyncTask<Params, Progress, Result> execute(Params... params) {
        return executeOnExecutor(SERIAL_EXECUTOR, params);
    }

    public final AsyncTask<Params, Progress, Result> executeOnExecutor(Executor exec, Params... params) {
        onPreExecute();
        Executor target = exec != null ? exec : THREAD_POOL_EXECUTOR;
        target.execute(() -> {
            Result result = cancelled ? null : doInBackground(params);
            SwingUtilities.invokeLater(() -> {
                if (cancelled) {
                    onCancelled(result);
                    onCancelled();
                } else {
                    onPostExecute(result);
                }
            });
        });
        return this;
    }

    protected final void publishProgress(Progress... values) {
        SwingUtilities.invokeLater(() -> onProgressUpdate(values));
    }

    public final boolean cancel(boolean mayInterruptIfRunning) {
        cancelled = true;
        return true;
    }

    public final boolean isCancelled() {
        return cancelled;
    }
}
