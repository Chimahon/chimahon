package android.view;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;

import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.util.ArrayList;
import java.util.List;

/** Desktop shim for android.view.ViewGroup (SSIV/pager surface). */
public class ViewGroup extends View implements ViewParent {

    private boolean disallowIntercept;

    @Override
    public void requestDisallowInterceptTouchEvent(boolean disallowIntercept) {
        this.disallowIntercept = disallowIntercept;
        ViewParent parent = super.getParent();
        if (parent != null && parent != this) {
            parent.requestDisallowInterceptTouchEvent(disallowIntercept);
        }
    }

    public boolean isDisallowInterceptTouchEvent() {
        return disallowIntercept;
    }
    public static class MarginLayoutParams extends LayoutParams {
        public int leftMargin;
        public int topMargin;
        public int rightMargin;
        public int bottomMargin;

        public MarginLayoutParams(Context context, AttributeSet attrs) {
            super(context, attrs);
        }

        public MarginLayoutParams(int width, int height) {
            super(width, height);
        }

        public MarginLayoutParams(ViewGroup.LayoutParams source) {
            super(source.width, source.height);
        }

        public MarginLayoutParams(MarginLayoutParams source) {
            super(source.width, source.height);
            leftMargin = source.leftMargin;
            topMargin = source.topMargin;
            rightMargin = source.rightMargin;
            bottomMargin = source.bottomMargin;
        }

        public void setMargins(int left, int top, int right, int bottom) {
            leftMargin = left;
            topMargin = top;
            rightMargin = right;
            bottomMargin = bottom;
        }

        public int getMarginStart() { return leftMargin; }
        public void setMarginStart(int start) { leftMargin = start; }
        public int getMarginEnd() { return rightMargin; }
        public void setMarginEnd(int end) { rightMargin = end; }
    }

    public static class LayoutParams extends View.LayoutParams {
        public LayoutParams(int width, int height) {
            super(width, height);
        }

        public LayoutParams(Context context, AttributeSet attrs) {
            super(context, attrs);
        }

        public LayoutParams(ViewGroup.LayoutParams source) {
            super(source.width, source.height);
        }
    }

    private final List<View> children = new ArrayList<>();

    public ViewGroup(Context context) {
        super(context);
    }

    public ViewGroup(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public ViewGroup(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void addView(View child) {
        addView(child, children.size());
    }

    public void addView(View child, int index) {
        LayoutParams params = child.getLayoutParams();
        addView(child, index, params != null ? params : generateDefaultLayoutParams());
    }

    protected LayoutParams generateDefaultLayoutParams() {
        return new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    public void addView(View child, int width, int height) {
        addView(child, children.size(), new LayoutParams(width, height));
    }

    public void addView(View child, int index, int width, int height) {
        if (index < 0) index = 0;
        if (index > children.size()) index = children.size();
        addView(child, index, new LayoutParams(width, height));
    }

    public void addView(View child, LayoutParams params) {
        addView(child, children.size(), params);
    }

    public void addView(View child, int index, LayoutParams params) {
        if (child == null) throw new NullPointerException("child");
        if (index < 0) index = 0;
        if (index > children.size()) index = children.size();
        children.add(index, child);
        child.setLayoutParams(params);
        child.parentGroup = this;
        child.onAttachedToWindow();
        requestLayout();
        invalidate();
    }

    public void removeView(View child) {
        int i = children.indexOf(child);
        if (i >= 0) removeViewAt(i);
    }

    public void removeViewAt(int index) {
        if (index >= 0 && index < children.size()) {
            View child = children.remove(index);
            child.onDetachedFromWindow();
            child.parentGroup = null;
            requestLayout();
            invalidate();
        }
    }

    public void removeAllViews() {
        for (View c : children) {
            c.onDetachedFromWindow();
            c.parentGroup = null;
        }
        children.clear();
        requestLayout();
    }

    public int getChildCount() { return children.size(); }

    public View getChildAt(int index) { return children.get(index); }

    public int indexOfChild(View child) { return children.indexOf(child); }

    public void bringChildToFront(View child) {
        int i = children.indexOf(child);
        if (i >= 0) {
            children.remove(i);
            children.add(child);
        }
    }

    public void removeViewInLayout(View view) { removeView(view); }

    public void removeViews(int start, int count) {
        for (int i = Math.min(children.size() - 1, start + count - 1); i >= start; i--) {
            if (i >= 0 && i < children.size()) removeViewAt(i);
        }
    }

    public static int getChildMeasureSpec(int spec, int padding, int childDimension) {
        int specMode = MeasureSpec.getMode(spec);
        int specSize = MeasureSpec.getSize(spec);
        int size = Math.max(0, specSize - padding);
        if (childDimension >= 0) {
            return MeasureSpec.makeMeasureSpec(childDimension, MeasureSpec.EXACTLY);
        }
        if (childDimension == LayoutParams.MATCH_PARENT) {
            if (specMode == MeasureSpec.EXACTLY || specMode == MeasureSpec.AT_MOST) {
                return MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY);
            }
            return MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        }
        if (specMode == MeasureSpec.EXACTLY || specMode == MeasureSpec.AT_MOST) {
            return MeasureSpec.makeMeasureSpec(size, MeasureSpec.AT_MOST);
        }
        return MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
    }

    protected void measureChild(View child, int parentWidthMeasureSpec, int parentHeightMeasureSpec) {
        LayoutParams lp = child.getLayoutParams();
        int childWidthMeasureSpec = getChildMeasureSpec(parentWidthMeasureSpec,
                getPaddingLeft() + getPaddingRight(), lp != null ? lp.width : LayoutParams.WRAP_CONTENT);
        int childHeightMeasureSpec = getChildMeasureSpec(parentHeightMeasureSpec,
                getPaddingTop() + getPaddingBottom(), lp != null ? lp.height : LayoutParams.WRAP_CONTENT);
        child.measure(childWidthMeasureSpec, childHeightMeasureSpec);
    }

    protected void measureChildren(int widthMeasureSpec, int heightMeasureSpec) {
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() != GONE) {
                measureChild(child, widthMeasureSpec, heightMeasureSpec);
            }
        }
    }

    public void setClipChildren(boolean clipChildren) { }
    public void setClipToPadding(boolean clipToPadding) { }
    public void setChildrenDrawingOrderEnabled(boolean enabled) { }
    public boolean isChildrenDrawingOrderEnabled() { return false; }
    protected int getChildDrawingOrder(int childCount, int i) { return i; }
    public void setDescendantFocusability(int focusability) { }
    public int getDescendantFocusability() { return 0x00060000; }

    @Override
    public <T extends View> T findViewById(int id) {
        T found = super.findViewById(id);
        for (int i = 0; found == null && i < children.size(); i++) {
            found = children.get(i).findViewById(id);
        }
        return found;
    }

    @Override
    public void paint(Graphics g) {
        // One Skia surface per frame for the whole hierarchy: children draw
        // into the same Canvas (translated to their bounds) and the host path
        // flushes exactly once.
        if (!(g instanceof Graphics2D g2)) return;
        AffineTransform base = g2.getTransform();
        if (getTranslationX() != 0 || getTranslationY() != 0) {
            g2.translate(getTranslationX(), getTranslationY());
        }
        if (getScaleX() != 1f || getScaleY() != 1f) {
            g2.translate(getPivotX(), getPivotY());
            g2.scale(getScaleX(), getScaleY());
            g2.translate(-getPivotX(), -getPivotY());
        }
        Canvas canvas = new Canvas(g2, getWidth(), getHeight());
        draw(canvas);
        canvas.flushToGraphics(g2);
        g2.setTransform(base);
    }

    @Override
    public void draw(Canvas canvas) {
        super.draw(canvas);
        int save = canvas.save();
        canvas.translate(-getScrollX(), -getScrollY());
        dispatchDraw(canvas);
        canvas.restoreToCount(save);
    }

    protected void dispatchDraw(Canvas canvas) {
        for (View child : children) {
            if (child.getVisibility() != VISIBLE) continue;
            int save = canvas.save();
            canvas.translate(child.getLeft(), child.getTop());
            int cw = child.getWidth();
            int ch = child.getHeight();
            if (cw > 0 && ch > 0) {
                canvas.clipRect(0, 0, cw, ch);
            }
            float tx = child.getTranslationX();
            float ty = child.getTranslationY();
            if (tx != 0f || ty != 0f) {
                canvas.translate(tx, ty);
            }
            float sx = child.getScaleX();
            float sy = child.getScaleY();
            if (sx != 1f || sy != 1f) {
                canvas.scale(sx, sy, child.getPivotX(), child.getPivotY());
            }
            child.draw(canvas);
            canvas.restoreToCount(save);
        }
    }

    protected void onLayout(boolean changed, int l, int t, int r, int b) {
    }

    protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
        return false;
    }

    // --- Android-faithful touch dispatch ---
    // DOWN: offer to the children under the pointer from the top, with child-local coordinates.
    // MOVE: parent may intercept (beyond slop) -> CANCEL to child, parent takes over.
    // Without this layer containers swallowed every touch in their own
    // onTouchEvent and child views (SSIV) never saw gestures at all.
    private View touchTarget;

    protected View hitChild(float x, float y) {
        float px = x + getScrollX();
        float py = y + getScrollY();
        for (int i = children.size() - 1; i >= 0; i--) {
            View child = children.get(i);
            if (isHit(child, px, py)) return child;
        }
        return null;
    }

    private static boolean isHit(View child, float px, float py) {
        float lx = px - child.getX();
        float ly = py - child.getY();
        return child.getVisibility() == VISIBLE
                && lx >= 0 && lx < child.getWidth() && ly >= 0 && ly < child.getHeight();
    }

    protected MotionEvent translateForChild(MotionEvent ev, View child) {
        return translateForChild(ev, child, ev.getActionMasked());
    }

    protected MotionEvent translateForChild(MotionEvent ev, View child, int action) {
        float lx = ev.getX() + getScrollX() - child.getX();
        float ly = ev.getY() + getScrollY() - child.getY();
        MotionEvent translated = new MotionEvent(
                ev.getDownTime(), ev.getEventTime(), action,
                lx, ly, ev.getRawX(), ev.getRawY());
        translated.setSource(ev.getSource());
        return translated;
    }

    /** Reflective zoom check (SSIV getScale/getMinScale) for intercept decisions. */
    protected static boolean childIsZoomed(View child) {
        if (child == null) return false;
        try {
            float scale = (Float) child.getClass().getMethod("getScale").invoke(child);
            float min = (Float) child.getClass().getMethod("getMinScale").invoke(child);
            return scale > min + 1e-4f;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            touchTarget = null;
            if (onInterceptTouchEvent(ev)) {
                return super.dispatchTouchEvent(ev);
            }
            for (int i = children.size() - 1; i >= 0; i--) {
                View child = children.get(i);
                if (isHit(child, ev.getX() + getScrollX(), ev.getY() + getScrollY())
                        && child.dispatchTouchEvent(translateForChild(ev, child))) {
                    touchTarget = child;
                    return true;
                }
            }
            return super.dispatchTouchEvent(ev);
        }
        if (touchTarget != null) {
            if (action == MotionEvent.ACTION_MOVE && onInterceptTouchEvent(ev)) {
                View target = touchTarget;
                touchTarget = null;
                target.dispatchTouchEvent(translateForChild(ev, target, MotionEvent.ACTION_CANCEL));
                return super.dispatchTouchEvent(ev);
            }
            boolean handled = touchTarget.dispatchTouchEvent(translateForChild(ev, touchTarget));
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                touchTarget = null;
            }
            return handled;
        }
        if (action == MotionEvent.ACTION_MOVE && onInterceptTouchEvent(ev)) {
            return super.dispatchTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
    }
}
