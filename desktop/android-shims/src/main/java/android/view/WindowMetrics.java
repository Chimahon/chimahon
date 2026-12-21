package android.view;

import android.graphics.Rect;

/** Desktop Android runtime leaf: window metrics backed by display bounds. */
public final class WindowMetrics {
    private final Rect bounds;
    private final WindowInsets insets;

    public WindowMetrics(Rect bounds, WindowInsets insets) {
        this.bounds = bounds != null ? new Rect(bounds) : new Rect(0, 0, 1280, 800);
        this.insets = insets != null ? insets : new WindowInsets();
    }

    public Rect getBounds() { return new Rect(bounds); }
    public WindowInsets getWindowInsets() { return insets; }
}
