package android.view;

import android.content.Context;
import android.util.AttributeSet;
import java.util.ArrayList;
import java.util.List;

/** Desktop Android runtime leaf: SurfaceView base class with real SurfaceHolder callback dispatch. */
public class SurfaceView extends View {
    private final List<SurfaceHolder.Callback> callbacks = new ArrayList<>();
    private final Surface surface = new Surface();
    private boolean surfaceActive = false;

    private final SurfaceHolder holder = new SurfaceHolder() {
        @Override
        public void addCallback(Callback callback) {
            if (callback == null) return;
            synchronized (callbacks) {
                if (!callbacks.contains(callback)) {
                    callbacks.add(callback);
                }
            }
        }

        @Override
        public void removeCallback(Callback callback) {
            if (callback == null) return;
            synchronized (callbacks) {
                callbacks.remove(callback);
            }
        }

        @Override public Surface getSurface() { return surface; }
        @Override public boolean isCreating() { return false; }
        @Override public void setKeepScreenOn(boolean screenOn) { SurfaceView.this.setKeepScreenOn(screenOn); }
    };

    public SurfaceView(Context context) { super(context); }
    public SurfaceView(Context context, AttributeSet attrs) { super(context, attrs); }
    public SurfaceView(Context context, AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }

    public SurfaceHolder getHolder() { return holder; }
    public void setZOrderOnTop(boolean onTop) { }
    public void setZOrderMediaOverlay(boolean isMediaOverlay) { }

    /** Attaches a native window handle (HWND / X11 ID) and fires surfaceCreated. */
    public void dispatchSurfaceCreated(long nativeHandle) {
        surface.setNativeHandle(nativeHandle);
        if (surfaceActive) return;
        surfaceActive = true;
        for (SurfaceHolder.Callback cb : snapshotCallbacks()) {
            cb.surfaceCreated(holder);
        }
    }

    /** Fires surfaceChanged with the current surface dimensions. */
    public void dispatchSurfaceChanged(int format, int width, int height) {
        if (!surfaceActive) return;
        for (SurfaceHolder.Callback cb : snapshotCallbacks()) {
            cb.surfaceChanged(holder, format, width, height);
        }
    }

    /** Fires surfaceDestroyed and clears the native handle. */
    public void dispatchSurfaceDestroyed() {
        if (!surfaceActive) {
            surface.release();
            return;
        }
        surfaceActive = false;
        for (SurfaceHolder.Callback cb : snapshotCallbacks()) {
            cb.surfaceDestroyed(holder);
        }
        surface.release();
    }

    private List<SurfaceHolder.Callback> snapshotCallbacks() {
        synchronized (callbacks) {
            return new ArrayList<>(callbacks);
        }
    }
}
