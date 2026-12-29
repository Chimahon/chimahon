package android.view;

/** Desktop Android runtime leaf: view configuration constants. */
public class ViewConfiguration {

    private static final ViewConfiguration INSTANCE = new ViewConfiguration();

    public static ViewConfiguration get(android.content.Context context) {
        return INSTANCE;
    }

    public int getScaledTouchSlop() { return 8; }
    public int getScaledMinimumFlingVelocity() { return 50; }
    public int getScaledMaximumFlingVelocity() { return 8000; }
    public int getScaledDoubleTapSlop() { return 100; }
    public int getScaledDoubleTapTimeout() { return 300; }
    public int getScaledLongPressTimeout() { return 500; }
    public int getScaledFlingDistance() { return 50; }
    public int getDoubleTapMinTime() { return 40; }
    public int getScaledHoverSlop() { return 4; }
    public static int getLongPressTimeout() { return 500; }
    public int getTapTimeout() { return 100; }
    public static int getDoubleTapTimeout() { return 300; }
    public static int getTapTimeoutStatic() { return 100; }
    public int getKeyRepeatTimeout() { return 500; }
    public int getKeyRepeatDelay() { return 50; }
    public long getDefaultActionModeHideDuration() { return 2000; }
    public boolean hasPermanentMenuKey() { return false; }
    public int getScaledPagingTouchSlop() { return getScaledTouchSlop() * 2; }
    public int getScaledEdgeSlop() { return 8; }
    public int getScaledScrollBarSize() { return 8; }
    public int getPressedStateDuration() { return 64; }
    public int getJumpTapTimeout() { return 500; }

    // Android exposes these as static.
    public static int getScrollDefaultDelay() { return 300; }
    public static int getScrollBarFadeDuration() { return 250; }
    public static int getScrollBarSize() { return 8; }
    public static int getFadingEdgeLength() { return 12; }
    public static int getWindowTouchSlop() { return 8; }
    public int getScaledWindowTouchSlop() { return 8; }
    public static int getMaximumDrawingCacheSize() { return 0; }
}
