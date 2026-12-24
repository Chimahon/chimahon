package android.view;

import java.util.ArrayList;
import java.util.List;

/** Desktop Android runtime leaf: ViewTreeObserver. */
public final class ViewTreeObserver {
    public interface OnPreDrawListener {
        boolean onPreDraw();
    }

    public interface OnGlobalLayoutListener {
        void onGlobalLayout();
    }

    public interface OnDrawListener {
        void onDraw();
    }

    private final List<OnPreDrawListener> preDrawListeners = new ArrayList<>();
    private final List<OnGlobalLayoutListener> globalLayoutListeners = new ArrayList<>();

    public boolean isAlive() { return true; }

    public void addOnPreDrawListener(OnPreDrawListener listener) {
        if (listener != null && !preDrawListeners.contains(listener)) preDrawListeners.add(listener);
    }

    public void removeOnPreDrawListener(OnPreDrawListener listener) {
        preDrawListeners.remove(listener);
    }

    public void addOnGlobalLayoutListener(OnGlobalLayoutListener listener) {
        if (listener != null && !globalLayoutListeners.contains(listener)) globalLayoutListeners.add(listener);
    }

    public void removeOnGlobalLayoutListener(OnGlobalLayoutListener listener) {
        globalLayoutListeners.remove(listener);
    }

    public void addOnDrawListener(OnDrawListener listener) { }

    public void removeOnDrawListener(OnDrawListener listener) { }

    public void registerFrameCommitCallback(Runnable callback) {
        if (callback != null) {
            javax.swing.SwingUtilities.invokeLater(callback);
        }
    }

    public boolean unregisterFrameCommitCallback(Runnable callback) { return false; }
}
