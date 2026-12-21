package android.view;

import android.content.Context;

/**
 * Desktop Android runtime leaf for android.view.ScaleGestureDetector.
 * Single-pointer mouse input never forms a two-pointer span, so pinch
 * callbacks simply never fire on desktop (webtoon pinch zoom is a no-op);
 * the detector API is present for the real WebtoonFrame code path.
 */
public class ScaleGestureDetector {

    public interface OnScaleGestureListener {
        boolean onScaleBegin(ScaleGestureDetector detector);
        boolean onScale(ScaleGestureDetector detector);
        void onScaleEnd(ScaleGestureDetector detector);
    }

    public static class SimpleOnScaleGestureListener implements OnScaleGestureListener {
        @Override public boolean onScaleBegin(ScaleGestureDetector detector) { return true; }
        @Override public boolean onScale(ScaleGestureDetector detector) { return false; }
        @Override public void onScaleEnd(ScaleGestureDetector detector) { }
    }

    private final OnScaleGestureListener listener;
    private boolean inProgress;
    private float scaleFactor = 1f;
    private float currentSpanX;
    private float currentSpanY;
    private float previousSpanX;
    private float previousSpanY;
    private float focusX;
    private float focusY;
    private long eventTime;
    private int pointerCount;
    private boolean quickScaleEnabled;

    public ScaleGestureDetector(Context context, OnScaleGestureListener listener) {
        this.listener = listener;
    }

    public boolean onTouchEvent(MotionEvent event) {
        if (event == null) return false;
        eventTime = event.getEventTime();
        pointerCount = event.getPointerCount();
        if (pointerCount < 2) {
            if (inProgress) {
                inProgress = false;
                if (listener != null) listener.onScaleEnd(this);
            }
            return false;
        }
        float x0 = event.getX(0);
        float y0 = event.getY(0);
        float x1 = event.getX(1);
        float y1 = event.getY(1);
        previousSpanX = currentSpanX;
        previousSpanY = currentSpanY;
        currentSpanX = Math.abs(x0 - x1);
        currentSpanY = Math.abs(y0 - y1);
        focusX = (x0 + x1) * 0.5f;
        focusY = (y0 + y1) * 0.5f;
        float previousSpan = (float) Math.hypot(previousSpanX, previousSpanY);
        float currentSpan = (float) Math.hypot(currentSpanX, currentSpanY);
        scaleFactor = previousSpan > 0f ? currentSpan / previousSpan : 1f;
        if (!inProgress) {
            inProgress = true;
            if (listener != null && !listener.onScaleBegin(this)) {
                inProgress = false;
                return false;
            }
        }
        return listener != null && listener.onScale(this);
    }

    public boolean isInProgress() { return inProgress; }
    public float getScaleFactor() { return scaleFactor; }
    public float getCurrentSpan() {
        return (float) Math.hypot(currentSpanX, currentSpanY);
    }
    public float getCurrentSpanX() { return currentSpanX; }
    public float getCurrentSpanY() { return currentSpanY; }
    public float getPreviousSpan() {
        return (float) Math.hypot(previousSpanX, previousSpanY);
    }
    public float getPreviousSpanX() { return previousSpanX; }
    public float getPreviousSpanY() { return previousSpanY; }
    public float getFocusX() { return focusX; }
    public float getFocusY() { return focusY; }
    public long getEventTime() { return eventTime; }
    public long getTimeDelta() { return 0; }
    public int getPointerCount() { return pointerCount; }
    public void setQuickScaleEnabled(boolean enabled) { quickScaleEnabled = enabled; }
    public boolean isQuickScaleEnabled() { return quickScaleEnabled; }
}
