package android.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

/** Desktop Android runtime leaf: full-size child container (reader overlay stacking). */
public class FrameLayout extends ViewGroup {

    public FrameLayout(Context context) {
        super(context);
    }

    public FrameLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public FrameLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs);
    }

    public FrameLayout(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs);
    }

    public static class LayoutParams extends ViewGroup.MarginLayoutParams {
        public int gravity = -1;

        public LayoutParams(int width, int height) {
            super(width, height);
        }

        public LayoutParams(int width, int height, int gravity) {
            super(width, height);
            this.gravity = gravity;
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

        public void setMarginStart(int margin) {
            leftMargin = margin;
        }

        public void setMarginEnd(int margin) {
            rightMargin = margin;
        }
    }

    @Override
    protected LayoutParams generateDefaultLayoutParams() {
        return new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        int width = widthMode == MeasureSpec.UNSPECIFIED ? 0 : MeasureSpec.getSize(widthMeasureSpec);
        int height = heightMode == MeasureSpec.UNSPECIFIED ? 0 : MeasureSpec.getSize(heightMeasureSpec);
        int paddingW = getPaddingLeft() + getPaddingRight();
        int paddingH = getPaddingTop() + getPaddingBottom();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            int marginW = paddingW + (lp instanceof MarginLayoutParams m ? m.leftMargin + m.rightMargin : 0);
            int marginH = paddingH + (lp instanceof MarginLayoutParams m ? m.topMargin + m.bottomMargin : 0);
            child.measure(
                    getChildMeasureSpec(widthMeasureSpec, marginW, lp == null ? ViewGroup.LayoutParams.WRAP_CONTENT : lp.width),
                    getChildMeasureSpec(heightMeasureSpec, marginH, lp == null ? ViewGroup.LayoutParams.WRAP_CONTENT : lp.height));
            width = Math.max(width, child.getMeasuredWidth() + marginW);
            height = Math.max(height, child.getMeasuredHeight() + marginH);
        }
        setMeasuredDimension(
                widthMode == MeasureSpec.UNSPECIFIED ? width : MeasureSpec.getSize(widthMeasureSpec),
                heightMode == MeasureSpec.UNSPECIFIED ? height : MeasureSpec.getSize(heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int w = right - left - getPaddingLeft() - getPaddingRight();
        int h = bottom - top - getPaddingTop() - getPaddingBottom();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            int leftMargin = lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).leftMargin : 0;
            int topMargin = lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).topMargin : 0;
            int rightMargin = lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).rightMargin : 0;
            int bottomMargin = lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).bottomMargin : 0;
            int availW = Math.max(0, w - leftMargin - rightMargin);
            int availH = Math.max(0, h - topMargin - bottomMargin);
            int width = child.getMeasuredWidth();
            int height = child.getMeasuredHeight();
            if (lp != null) {
                if (lp.width == ViewGroup.LayoutParams.MATCH_PARENT) width = availW;
                if (lp.height == ViewGroup.LayoutParams.MATCH_PARENT) height = availH;
            }
            int l = leftMargin, t = topMargin;
            if (lp instanceof LayoutParams) {
                LayoutParams flp = (LayoutParams) lp;
                if (flp.gravity != -1) {
                    int g = flp.gravity;
                    if ((g & 0x07) == 0x05) l = w - rightMargin - width; // RIGHT
                    else if ((g & 0x07) == 0x01) l = leftMargin + (availW - width) / 2; // CENTER_HORIZONTAL
                    if ((g & 0x70) == 0x50) t = h - bottomMargin - height; // BOTTOM
                    else if ((g & 0x70) == 0x10) t = topMargin + (availH - height) / 2; // CENTER_VERTICAL
                }
            }
            l += getPaddingLeft();
            t += getPaddingTop();
            child.layout(l, t, l + width, t + height);
        }
    }
}
