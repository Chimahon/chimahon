package android.view;

import android.content.Context;
import android.os.Handler;
import android.os.Message;

/**
 * Desktop shim for android.view.GestureDetector (single-pointer, mouse-first).
 * Drives the listener callbacks from MotionEvents fed by the View shim's
 * Swing mouse translation. Long-press via a delayed Handler message.
 */
public class GestureDetector {
    public interface OnGestureListener {
        boolean onDown(MotionEvent e);
        void onShowPress(MotionEvent e);
        boolean onSingleTapUp(MotionEvent e);
        boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY);
        void onLongPress(MotionEvent e);
        boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY);
    }

    public interface OnDoubleTapListener {
        boolean onSingleTapConfirmed(MotionEvent e);
        boolean onDoubleTap(MotionEvent e);
        boolean onDoubleTapEvent(MotionEvent e);
    }

    public static class SimpleOnGestureListener implements OnGestureListener, OnDoubleTapListener {
        @Override public boolean onDown(MotionEvent e) { return false; }
        @Override public void onShowPress(MotionEvent e) { }
        @Override public boolean onSingleTapUp(MotionEvent e) { return false; }
        @Override public boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY) { return false; }
        @Override public void onLongPress(MotionEvent e) { }
        @Override public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) { return false; }
        @Override public boolean onSingleTapConfirmed(MotionEvent e) { return false; }
        @Override public boolean onDoubleTap(MotionEvent e) { return false; }
        @Override public boolean onDoubleTapEvent(MotionEvent e) { return false; }
    }

    private static final int MSG_LONG_PRESS = 1;
    private static final int MSG_TAP_CONFIRMED = 2;
    private static final int LONG_PRESS_TIMEOUT = ViewConfiguration.getLongPressTimeout();
    private static final int DOUBLE_TAP_TIMEOUT = ViewConfiguration.getDoubleTapTimeout();
    private final OnGestureListener listener;
    private final Handler handler;
    private OnDoubleTapListener doubleTapListener;
    private MotionEvent downEvent;
    private MotionEvent previousUpEvent;
    private float lastX, lastY;
    private long lastTapUpTime;
    private float lastTapX, lastTapY;
    private boolean longPressFired;
    private boolean alwaysInTapRegion;
    private boolean isDoubleTapping;
    private boolean stillDown;
    private boolean deferConfirmSingleTap;

    public GestureDetector(Context context, OnGestureListener listener) {
        this.listener = listener;
        if (listener instanceof OnDoubleTapListener) {
            this.doubleTapListener = (OnDoubleTapListener) listener;
        }
        this.handler = new Handler(msg -> {
            if (msg.what == MSG_LONG_PRESS && downEvent != null && !longPressFired && stillDown) {
                longPressFired = true;
                listener.onLongPress(downEvent);
            } else if (msg.what == MSG_TAP_CONFIRMED && doubleTapListener != null) {
                if (!stillDown) {
                    if (downEvent != null) doubleTapListener.onSingleTapConfirmed(downEvent);
                } else {
                    deferConfirmSingleTap = true;
                }
            }
            return true;
        });
    }

    private boolean longpressEnabled = true;

    public void setIsLongpressEnabled(boolean isLongpressEnabled) {
        this.longpressEnabled = isLongpressEnabled;
    }

    public boolean isLongpressEnabled() {
        return longpressEnabled;
    }

    public void setOnDoubleTapListener(OnDoubleTapListener onDoubleTapListener) {
        this.doubleTapListener = onDoubleTapListener;
    }

    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                boolean hadTapMessage = handler.hasMessages(MSG_TAP_CONFIRMED);
                if (hadTapMessage) handler.removeMessages(MSG_TAP_CONFIRMED);
                handler.removeMessages(MSG_LONG_PRESS);
                longPressFired = false;
                stillDown = true;
                alwaysInTapRegion = true;
                deferConfirmSingleTap = false;
                isDoubleTapping = false;

                long now = event.getEventTime();
                boolean handled = false;
                if (doubleTapListener != null && hadTapMessage
                        && previousUpEvent != null
                        && now - previousUpEvent.getEventTime() <= DOUBLE_TAP_TIMEOUT
                        && Math.abs(event.getX() - lastTapX) < 40
                        && Math.abs(event.getY() - lastTapY) < 40) {
                    isDoubleTapping = true;
                    handled = doubleTapListener.onDoubleTap(event)
                            | doubleTapListener.onDoubleTapEvent(event);
                } else if (doubleTapListener != null) {
                    handler.sendEmptyMessageDelayed(MSG_TAP_CONFIRMED, DOUBLE_TAP_TIMEOUT);
                }

                downEvent = MotionEvent.obtain(event);
                lastX = event.getX();
                lastY = event.getY();
                if (!isDoubleTapping) {
                    handler.sendEmptyMessageDelayed(MSG_LONG_PRESS, LONG_PRESS_TIMEOUT);
                }
                return handled | listener.onDown(event);
            }
            case MotionEvent.ACTION_MOVE: {
                if (isDoubleTapping && doubleTapListener != null) {
                    return doubleTapListener.onDoubleTapEvent(event);
                }
                float dx = lastX - event.getX();
                float dy = lastY - event.getY();
                lastX = event.getX();
                lastY = event.getY();
                if (alwaysInTapRegion && downEvent != null
                        && (Math.abs(event.getX() - downEvent.getX()) > 12 || Math.abs(event.getY() - downEvent.getY()) > 12)) {
                    alwaysInTapRegion = false;
                    handler.removeMessages(MSG_LONG_PRESS);
                    handler.removeMessages(MSG_TAP_CONFIRMED);
                }
                if (alwaysInTapRegion) return false;
                return listener.onScroll(downEvent, event, dx, dy);
            }
            case MotionEvent.ACTION_UP: {
                stillDown = false;
                handler.removeMessages(MSG_LONG_PRESS);
                if (isDoubleTapping) {
                    isDoubleTapping = false;
                    return doubleTapListener != null && doubleTapListener.onDoubleTapEvent(event);
                }
                if (longPressFired) {
                    longPressFired = false;
                    handler.removeMessages(MSG_TAP_CONFIRMED);
                    return true;
                }
                long upTime = event.getEventTime();
                long duration = downEvent == null ? 0 : upTime - downEvent.getEventTime();
                boolean handled = false;
                if (deferConfirmSingleTap && doubleTapListener != null && alwaysInTapRegion) {
                    handled = doubleTapListener.onSingleTapConfirmed(event);
                } else if (alwaysInTapRegion) {
                    handled = listener.onSingleTapUp(event);
                } else if (downEvent != null && duration > 0) {
                    float vx = (event.getX() - downEvent.getX()) * 1000f / duration;
                    float vy = (event.getY() - downEvent.getY()) * 1000f / duration;
                    float dist = (float) Math.hypot(event.getX() - downEvent.getX(), event.getY() - downEvent.getY());
                    if (dist > 48 && (Math.abs(vx) > 200 || Math.abs(vy) > 200)) {
                        handled = listener.onFling(downEvent, event, vx, vy);
                    }
                }
                previousUpEvent = MotionEvent.obtain(event);
                lastTapUpTime = upTime;
                lastTapX = event.getX();
                lastTapY = event.getY();
                return handled;
            }
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_OUTSIDE:
                stillDown = false;
                isDoubleTapping = false;
                deferConfirmSingleTap = false;
                handler.removeMessages(MSG_LONG_PRESS);
                handler.removeMessages(MSG_TAP_CONFIRMED);
                downEvent = null;
                return false;
            default:
                return false;
        }
    }
}
