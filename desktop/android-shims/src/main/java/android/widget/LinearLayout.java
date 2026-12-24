package android.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

/** Desktop Android runtime leaf: simple horizontal/vertical linear container. */
public class LinearLayout extends ViewGroup {
    public static final int HORIZONTAL = 0;
    public static final int VERTICAL = 1;

    public static final int CENTER_HORIZONTAL = 0x01;
    public static final int CENTER_VERTICAL = 0x10;
    public static final int CENTER = 0x11;
    public static final int TOP = 0x30;
    public static final int BOTTOM = 0x50;
    public static final int LEFT = 0x03;
    public static final int RIGHT = 0x05;
    public static final int START = 0x00800003;
    public static final int END = 0x00800005;

    private int orientation = HORIZONTAL;
    private int gravity = START | TOP;

    public LinearLayout(Context context) {
        super(context);
    }

    public LinearLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public LinearLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs);
    }

    public LinearLayout(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs);
    }

    public static class LayoutParams extends ViewGroup.MarginLayoutParams {
        public float weight;
        public int gravity = -1;

        public LayoutParams(int width, int height) {
            super(width, height);
        }

        public LayoutParams(int width, int height, float weight) {
            super(width, height);
            this.weight = weight;
        }

        public LayoutParams(Context context, AttributeSet attrs) {
            super(context, attrs);
        }

        public LayoutParams(ViewGroup.LayoutParams source) {
            super(source);
        }

        public LayoutParams(ViewGroup.MarginLayoutParams source) {
            super(source);
        }
    }

    public void setOrientation(int orientation) {
        this.orientation = orientation;
    }

    public int getOrientation() {
        return orientation;
    }

    public void setGravity(int gravity) {
        this.gravity = gravity;
    }

    public int getGravity() {
        return gravity;
    }

    public void setWeightSum(float weightSum) { }

    public void setBaselineAligned(boolean baselineAligned) { }

    public void setShowDividers(int showDividers) { }

    @Override
    protected LayoutParams generateDefaultLayoutParams() {
        return new LayoutParams(
                orientation == VERTICAL ? LayoutParams.MATCH_PARENT : LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        boolean vertical = orientation == VERTICAL;
        int paddingW = getPaddingLeft() + getPaddingRight();
        int paddingH = getPaddingTop() + getPaddingBottom();
        int main = 0;
        int cross = 0;
        float totalWeight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            MarginLayoutParams lp = marginParams(child);
            int marginW = lp.leftMargin + lp.rightMargin;
            int marginH = lp.topMargin + lp.bottomMargin;
            child.measure(
                    getChildMeasureSpec(widthMeasureSpec, paddingW + marginW + (vertical ? 0 : main), lp.width),
                    getChildMeasureSpec(heightMeasureSpec, paddingH + marginH + (vertical ? main : 0), lp.height));
            int w = child.getMeasuredWidth() + marginW;
            int h = child.getMeasuredHeight() + marginH;
            main += vertical ? h : w;
            cross = Math.max(cross, vertical ? w : h);
            totalWeight += weight(lp);
        }

        int mainSpec = vertical ? heightMeasureSpec : widthMeasureSpec;
        int free = MeasureSpec.getSize(mainSpec) - (vertical ? paddingH : paddingW) - main;
        if (totalWeight > 0 && MeasureSpec.getMode(mainSpec) == MeasureSpec.EXACTLY && free != 0) {
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                float weight = weight(marginParams(child));
                if (child.getVisibility() == GONE || weight == 0) continue;
                int share = Math.round(free * weight / totalWeight);
                int w = Math.max(0, child.getMeasuredWidth() + (vertical ? 0 : share));
                int h = Math.max(0, child.getMeasuredHeight() + (vertical ? share : 0));
                child.measure(
                        MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            }
        }
        setMeasuredDimension(
                resolveSize((vertical ? cross : main) + paddingW, widthMeasureSpec),
                resolveSize((vertical ? main : cross) + paddingH, heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        boolean vertical = orientation == VERTICAL;
        int width = r - l - getPaddingLeft() - getPaddingRight();
        int height = b - t - getPaddingTop() - getPaddingBottom();
        int main = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            MarginLayoutParams lp = marginParams(child);
            main += vertical
                    ? child.getMeasuredHeight() + lp.topMargin + lp.bottomMargin
                    : child.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
        }
        int x = getPaddingLeft() + (vertical ? 0 : offset(gravity, width - main, false));
        int y = getPaddingTop() + (vertical ? offset(gravity, height - main, true) : 0);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            MarginLayoutParams lp = marginParams(child);
            int w = child.getMeasuredWidth();
            int h = child.getMeasuredHeight();
            int childGravity = lp instanceof LayoutParams llp && llp.gravity != -1 ? llp.gravity : gravity;
            int left = x + lp.leftMargin;
            int top = y + lp.topMargin;
            if (vertical) {
                left += offset(childGravity, width - w - lp.leftMargin - lp.rightMargin, false);
                y += h + lp.topMargin + lp.bottomMargin;
            } else {
                top += offset(childGravity, height - h - lp.topMargin - lp.bottomMargin, true);
                x += w + lp.leftMargin + lp.rightMargin;
            }
            child.layout(left, top, left + w, top + h);
        }
    }

    private static MarginLayoutParams marginParams(View child) {
        ViewGroup.LayoutParams lp = child.getLayoutParams();
        if (lp instanceof MarginLayoutParams margin) return margin;
        return lp != null
                ? new MarginLayoutParams(lp)
                : new MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    private static float weight(MarginLayoutParams lp) {
        return lp instanceof LayoutParams llp ? llp.weight : 0;
    }

    /** Where gravity puts a child inside the free space of one axis. */
    private static int offset(int gravity, int free, boolean verticalAxis) {
        int axis = verticalAxis ? gravity >> 4 : gravity;
        return switch (axis & 0x07) {
            case 0x01 -> free / 2;
            case 0x05 -> free;
            default -> 0;
        };
    }
}
