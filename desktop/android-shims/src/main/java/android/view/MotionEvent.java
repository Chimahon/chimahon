package android.view;

/** Desktop shim for android.view.MotionEvent (single-pointer mouse model). */
public class MotionEvent {
    public static final int ACTION_DOWN = 0;
    public static final int ACTION_UP = 1;
    public static final int ACTION_MOVE = 2;
    public static final int ACTION_CANCEL = 3;
    public static final int ACTION_OUTSIDE = 4;
    public static final int ACTION_POINTER_DOWN = 5;
    public static final int ACTION_POINTER_UP = 6;
    public static final int ACTION_SCROLL = 8;
    public static final int AXIS_X = 0;
    public static final int AXIS_Y = 1;
    public static final int AXIS_VSCROLL = 9;
    public static final int AXIS_HSCROLL = 10;

    private final long downTime;
    private final long eventTime;
    private int action;
    private float x;
    private float y;
    private float vScroll;
    private float hScroll;

    public MotionEvent(long downTime, long eventTime, int action, float x, float y) {
        this(downTime, eventTime, action, x, y, x, y);
    }

    public MotionEvent(long downTime, long eventTime, int action, float x, float y, float rawX, float rawY) {
        this.downTime = downTime;
        this.eventTime = eventTime;
        this.action = action;
        this.x = x;
        this.y = y;
        this.rawX = rawX;
        this.rawY = rawY;
    }

    public static MotionEvent obtain(long downTime, long eventTime, int action, float x, float y, int metaState) {
        MotionEvent ev = new MotionEvent(downTime, eventTime, action, x, y, x, y);
        ev.metaState = metaState;
        return ev;
    }

    public static MotionEvent obtain(MotionEvent toCopy) {
        MotionEvent ev = new MotionEvent(
                toCopy.downTime, toCopy.eventTime, toCopy.action,
                toCopy.x, toCopy.y, toCopy.rawX, toCopy.rawY);
        ev.source = toCopy.source;
        ev.metaState = toCopy.metaState;
        ev.vScroll = toCopy.vScroll;
        ev.hScroll = toCopy.hScroll;
        return ev;
    }

    public static MotionEvent obtainScroll(long eventTime, float x, float y, float vScroll, float hScroll) {
        MotionEvent ev = new MotionEvent(eventTime, eventTime, ACTION_SCROLL, x, y, x, y);
        ev.vScroll = vScroll;
        ev.hScroll = hScroll;
        return ev;
    }

    public int getAction() { return action & 0xFF; }
    public void setAction(int action) { this.action = action; }
    public int getActionMasked() { return action & 0xFF; }
    public int getActionIndex() { return 0; }
    public int getPointerCount() { return 1; }
    public int getPointerId(int pointerIndex) { return 0; }
    public int findPointerIndex(int pointerId) { return pointerId == 0 ? 0 : -1; }
    public float getX() { return x; }
    public float getX(int pointerIndex) { return x; }
    public float getY() { return y; }
    public float getY(int pointerIndex) { return y; }
    public long getDownTime() { return downTime; }
    public long getEventTime() { return eventTime; }
    public int getButtonState() { return 0; }

    public void recycle() {
    }

    public float getRawX() { return rawX; }
    public float getRawY() { return rawY; }
    private final float rawX;
    private final float rawY;
    private int source = 0x1002;
    private int metaState;

    public void setLocation(float x, float y) { this.x = x; this.y = y; }

    public float getAxisValue(int axis) {
        switch (axis) {
            case AXIS_X: return x;
            case AXIS_Y: return y;
            case AXIS_VSCROLL: return vScroll;
            case AXIS_HSCROLL: return hScroll;
            default: return 0f;
        }
    }

    public int getSource() { return source; }
    public void setSource(int source) { this.source = source; }
    public float getXOffset() { return 0f; }
    public float getYOffset() { return 0f; }
    public float getRawX(int pointerIndex) { return getRawX(); }
    public float getRawY(int pointerIndex) { return getRawY(); }
    public int getMetaState() { return metaState; }
    public int getToolType(int pointerIndex) { return 1; }
    public int getPointerCountInternal() { return 1; }
    public boolean isFromSource(int source) { return (this.source & source) == source; }
}
