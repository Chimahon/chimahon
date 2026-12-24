package android.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

/** Desktop Android runtime leaf: scrollable vertical container. */
public class ScrollView extends FrameLayout {
    private boolean fillViewport;
    private float lastTouchY;
    private float downTouchY;
    private boolean isDragging;

    public ScrollView(Context context) { super(context); }
    public ScrollView(Context context, AttributeSet attrs) { super(context, attrs); }
    public ScrollView(Context context, AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }

    public boolean isFillViewport() { return fillViewport; }
    public void setFillViewport(boolean fillViewport) { this.fillViewport = fillViewport; }
    public void smoothScrollTo(int x, int y) { scrollTo(x, y); }
    public void smoothScrollBy(int dx, int dy) { scrollBy(dx, dy); }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        int heightSize = MeasureSpec.getSize(heightMeasureSpec);
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int heightMode = MeasureSpec.getMode(heightMeasureSpec);

        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            int childWSpec = getChildMeasureSpec(
                    widthMeasureSpec,
                    getPaddingLeft() + getPaddingRight(),
                    lp != null ? lp.width : ViewGroup.LayoutParams.MATCH_PARENT
            );
            int childHSpec = (lp != null && lp.height >= 0)
                    ? MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY)
                    : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            child.measure(childWSpec, childHSpec);
        }

        int measuredW = widthMode == MeasureSpec.UNSPECIFIED ? 0 : widthSize;
        int measuredH = heightMode == MeasureSpec.UNSPECIFIED ? maxContentHeight() : heightSize;
        setMeasuredDimension(measuredW, measuredH);
    }

    private int maxContentHeight() {
        int maxBottom = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            int topM = lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).topMargin : 0;
            int bottomM = lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).bottomMargin : 0;
            maxBottom = Math.max(maxBottom, topM + child.getMeasuredHeight() + bottomM);
        }
        return maxBottom + getPaddingTop() + getPaddingBottom();
    }

    public int getMaxScrollY() {
        return Math.max(0, maxContentHeight() - getHeight());
    }

    @Override
    public boolean canScrollVertically(int direction) {
        int max = getMaxScrollY();
        if (direction > 0) return getScrollY() < max;
        if (direction < 0) return getScrollY() > 0;
        return max > 0;
    }

    @Override
    public void scrollTo(int x, int y) {
        int clampedY = Math.max(0, Math.min(y, getMaxScrollY()));
        super.scrollTo(x, clampedY);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        if (isDisallowInterceptTouchEvent()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downTouchY = event.getY();
                lastTouchY = downTouchY;
                isDragging = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                float dy = Math.abs(event.getY() - downTouchY);
                if (dy > ViewConfiguration.get(getContext()).getScaledTouchSlop() && getMaxScrollY() > 0) {
                    isDragging = true;
                    lastTouchY = event.getY();
                    return true;
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                isDragging = false;
                return false;
            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downTouchY = event.getY();
                lastTouchY = downTouchY;
                isDragging = false;
                return getMaxScrollY() > 0;
            case MotionEvent.ACTION_MOVE:
                float y = event.getY();
                if (!isDragging && Math.abs(y - downTouchY) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                    isDragging = true;
                }
                if (isDragging) {
                    int delta = Math.round(lastTouchY - y);
                    lastTouchY = y;
                    if (delta != 0) scrollBy(0, delta);
                    return true;
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean wasDragging = isDragging;
                isDragging = false;
                return wasDragging;
            default:
                return false;
        }
    }
}
