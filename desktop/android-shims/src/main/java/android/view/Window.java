package android.view;

import android.graphics.drawable.Drawable;

/** Desktop Android runtime leaf: Window surface used by reader/player/dialog code. */
public class Window {
    private final WindowManager.LayoutParams attributes = new WindowManager.LayoutParams();
    private final View decorView = new View();
    private int statusBarColor;
    private int navigationBarColor;
    private Drawable backgroundDrawable;

    public WindowManager.LayoutParams getAttributes() { return attributes; }

    public void setAttributes(WindowManager.LayoutParams a) {
        if (a != null) {
            attributes.flags = a.flags;
            attributes.gravity = a.gravity;
            attributes.x = a.x;
            attributes.y = a.y;
            attributes.width = a.width;
            attributes.height = a.height;
            attributes.screenBrightness = a.screenBrightness;
            attributes.layoutInDisplayCutoutMode = a.layoutInDisplayCutoutMode;
            attributes.dimAmount = a.dimAmount;
        }
    }

    public View getDecorView() { return decorView; }

    public interface Callback {
        boolean dispatchKeyEvent(android.view.KeyEvent event);
        boolean dispatchKeyShortcutEvent(android.view.KeyEvent event);
        boolean dispatchTouchEvent(android.view.MotionEvent event);
        boolean dispatchTrackballEvent(android.view.MotionEvent event);
        boolean dispatchGenericMotionEvent(android.view.MotionEvent event);
        void onWindowFocusChanged(boolean hasFocus);
        void onAttachedToWindow();
        void onDetachedFromWindow();
    }

    private Callback callback;

    public Callback getCallback() { return callback; }
    public void setCallback(Callback callback) { this.callback = callback; }

    public void addFlags(int flags) {
        attributes.flags |= flags;
    }

    public void clearFlags(int flags) {
        attributes.flags &= ~flags;
    }

    public void setFlags(int flags, int mask) {
        attributes.flags = (attributes.flags & ~mask) | (flags & mask);
    }

    public void setStatusBarColor(int color) { this.statusBarColor = color; }
    public int getStatusBarColor() { return statusBarColor; }
    public void setNavigationBarColor(int color) { this.navigationBarColor = color; }
    public int getNavigationBarColor() { return navigationBarColor; }
    public void setBackgroundDrawable(Drawable drawable) { this.backgroundDrawable = drawable; }
    public void setBackgroundDrawableResource(int resId) { }
    public Drawable getBackgroundDrawable() { return backgroundDrawable; }
    public void setDimAmount(float amount) { attributes.dimAmount = amount; }
    public void setLayout(int width, int height) {
        attributes.width = width;
        attributes.height = height;
    }
    public void setNavigationBarContrastEnforced(boolean enforce) { }
    public void setStatusBarContrastEnforced(boolean enforce) { }
}
