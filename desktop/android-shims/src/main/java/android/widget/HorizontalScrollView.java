package android.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

/** Desktop Android runtime leaf: scrollable horizontal container. */
public class HorizontalScrollView extends FrameLayout {
    private boolean fillViewport;
    private float lastTouchX;
    private float downTouchX;
    private boolean isDragging;

    public HorizontalScrollView(Context context) { super(context); }
    public HorizontalScrollView(Context context, AttributeSet attrs) { super(context, attrs); }
    public HorizontalScrollView(Context context, AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }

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
            int childWSpec = (lp != null && lp.width >= 0)
                    ? MeasureSpec.makeMeasureSpec(lp.width, MeasureSpec.EXACTLY)
                    : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            int childHSpec = getChildMeasureSpec(
                    heightMeasureSpec,
                    getPaddingTop() + getPaddingBottom(),
                    lp != null ? lp.height : ViewGroup.LayoutParams.MATCH_PARENT
            );
            child.measure(childWSpec, childHSpec);
        }

        int measuredW = widthMode == MeasureSpec.UNSPECIFIED ? maxContentWidth() : widthSize;
        int measuredH = heightMode == MeasureSpec.UNSPECIFIED ? 0 : heightSize;
        setMeasuredDimension(measuredW, measuredH);
    }

    private int maxContentWidth() {
        int maxRight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            int leftM = lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).leftMargin : 0;
            int rightM = lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).rightMargin : 0;
            maxRight = Math.max(maxRight, leftM + child.getMeasuredWidth() + rightM);
        }
        return maxRight + getPaddingLeft() + getPaddingRight();
    }

    public int getMaxScrollX() {
        return Math.max(0, maxContentWidth() - getWidth());
    }

    @Override
    public boolean canScrollHorizontally(int direction) {
        int max = getMaxScrollX();
        if (direction > 0) return getScrollX() < max;
        if (direction < 0) return getScrollX() > 0;
        return max > 0;
    }

    @Override
    public void scrollTo(int x, int y) {
        int clampedX = Math.max(0, Math.min(x, getMaxScrollX()));
        super.scrollTo(clampedX, y);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        if (isDisallowInterceptTouchEvent()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downTouchX = event.getX();
                lastTouchX = downTouchX;
                isDragging = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                float dx = Math.abs(event.getX() - downTouchX);
                if (dx > ViewConfiguration.get(getContext()).getScaledTouchSlop() && getMaxScrollX() > 0) {
                    isDragging = true;
                    lastTouchX = event.getX();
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
                downTouchX = event.getX();
                lastTouchX = downTouchX;
                isDragging = false;
                return getMaxScrollX() > 0;
            case MotionEvent.ACTION_MOVE:
                float x = event.getX();
                if (!isDragging && Math.abs(x - downTouchX) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                    isDragging = true;
                }
                if (isDragging) {
                    int delta = Math.round(lastTouchX - x);
                    lastTouchX = x;
                    if (delta != 0) scrollBy(delta, 0);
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
