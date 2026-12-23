package android.graphics.drawable;

import android.graphics.ColorFilter;

/** Desktop Android runtime leaf: drawable base with bounds storage. */
public abstract class Drawable {

    public interface Callback {
        void invalidateDrawable(Drawable who);
        void scheduleDrawable(Drawable who, Runnable what, long when);
        void unscheduleDrawable(Drawable who, Runnable what);
    }

    protected int boundLeft;
    protected int boundTop;
    protected int boundRight;
    protected int boundBottom;
    private ColorFilter colorFilter;
    private Callback callback;

    public void setBounds(int left, int top, int right, int bottom) {
        boundLeft = left;
        boundTop = top;
        boundRight = right;
        boundBottom = bottom;
    }

    public android.graphics.Rect getBounds() {
        return new android.graphics.Rect(boundLeft, boundTop, boundRight, boundBottom);
    }

    public void setAlpha(int alpha) { }
    public void setColorFilter(ColorFilter colorFilter) { this.colorFilter = colorFilter; }
    public ColorFilter getColorFilter() { return colorFilter; }
    public void setTint(int tintColor) { }
    public void setTintList(android.content.res.ColorStateList tint) { }
    public void setTintMode(android.graphics.PorterDuff.Mode tintMode) { }
    public boolean setVisible(boolean visible, boolean restart) { return false; }
    public int getIntrinsicWidth() { return 0; }
    public int getIntrinsicHeight() { return 0; }
    public int getOpacity() { return -1; }
    public boolean isStateful() { return false; }
    public boolean setState(int[] stateSet) { return false; }
    public int[] getState() { return new int[0]; }
    public void setCallback(Callback cb) { this.callback = cb; }
    public Callback getCallback() { return callback; }
    public Drawable mutate() { return this; }

    @Override public int hashCode() { return System.identityHashCode(this); }
    @Override public boolean equals(Object other) { return this == other; }

    public void invalidateSelf() { }
    public void draw(android.graphics.Canvas canvas) { }

    public static Drawable createFromPath(String pathName) { return null; }
}
