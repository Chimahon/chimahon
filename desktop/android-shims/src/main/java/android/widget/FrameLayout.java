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
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        int width = widthMode == MeasureSpec.UNSPECIFIED ? 0 : MeasureSpec.getSize(widthMeasureSpec);
        int height = heightMode == MeasureSpec.UNSPECIFIED ? 0 : MeasureSpec.getSize(heightMeasureSpec);
        // Children get the available size first (AT_MOST for wrap_content),
        // exact lp dimensions are honored, then wrap-content containers grow.
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            int specW;
            int specH;
            if (lp != null && lp.width >= 0) {
                specW = MeasureSpec.makeMeasureSpec(lp.width, MeasureSpec.EXACTLY);
            } else if (lp != null && lp.width == ViewGroup.LayoutParams.MATCH_PARENT) {
                specW = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);
            } else {
                specW = MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST);
            }
            if (lp != null && lp.height >= 0) {
                specH = MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY);
            } else if (lp != null && lp.height == ViewGroup.LayoutParams.MATCH_PARENT) {
                specH = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY);
            } else {
                specH = MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST);
            }
            child.measure(specW, specH);
            width = Math.max(width, child.getMeasuredWidth());
            height = Math.max(height, child.getMeasuredHeight());
        }
        setMeasuredDimension(
                widthMode == MeasureSpec.UNSPECIFIED ? width : MeasureSpec.getSize(widthMeasureSpec),
                heightMode == MeasureSpec.UNSPECIFIED ? height : MeasureSpec.getSize(heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int w = right - left;
        int h = bottom - top;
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
            child.layout(l, t, l + width, t + height);
        }
    }
}
