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
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        int heightSize = MeasureSpec.getSize(heightMeasureSpec);

        int totalMain = 0;
        int maxCross = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            int childWSpec;
            int childHSpec;
            if (orientation == VERTICAL) {
                childWSpec = makeChildSpec(lp != null ? lp.width : LayoutParams.WRAP_CONTENT, widthSize, widthMode);
                childHSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            } else {
                childWSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
                childHSpec = makeChildSpec(lp != null ? lp.height : LayoutParams.WRAP_CONTENT, heightSize, heightMode);
            }
            child.measure(childWSpec, childHSpec);
            if (orientation == VERTICAL) {
                totalMain += child.getMeasuredHeight() + (lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).topMargin + ((MarginLayoutParams) lp).bottomMargin : 0);
                maxCross = Math.max(maxCross, child.getMeasuredWidth());
            } else {
                totalMain += child.getMeasuredWidth() + (lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).leftMargin + ((MarginLayoutParams) lp).rightMargin : 0);
                maxCross = Math.max(maxCross, child.getMeasuredHeight());
            }
        }
        if (orientation == VERTICAL) {
            int w = widthMode == MeasureSpec.UNSPECIFIED ? maxCross : widthSize;
            int h = heightMode == MeasureSpec.UNSPECIFIED ? totalMain : heightSize;
            setMeasuredDimension(resolveSize(Math.max(w, totalMain), widthMeasureSpec),
                    resolveSize(Math.min(h, Math.max(totalMain, 0)), heightMeasureSpec));
        } else {
            int w = widthMode == MeasureSpec.UNSPECIFIED ? totalMain : widthSize;
            int h = heightMode == MeasureSpec.UNSPECIFIED ? maxCross : heightSize;
            setMeasuredDimension(resolveSize(Math.min(w, Math.max(totalMain, 0)), widthMeasureSpec),
                    resolveSize(Math.max(h, totalMain), heightMeasureSpec));
        }
    }

    private int makeChildSpec(int childDim, int available, int parentMode) {
        if (childDim == LayoutParams.MATCH_PARENT) {
            return MeasureSpec.makeMeasureSpec(parentMode == MeasureSpec.UNSPECIFIED ? 0 : available,
                    parentMode == MeasureSpec.UNSPECIFIED ? MeasureSpec.UNSPECIFIED : MeasureSpec.EXACTLY);
        }
        if (childDim == LayoutParams.WRAP_CONTENT) {
            return MeasureSpec.makeMeasureSpec(parentMode == MeasureSpec.UNSPECIFIED ? 0 : available,
                    MeasureSpec.AT_MOST);
        }
        return MeasureSpec.makeMeasureSpec(childDim, MeasureSpec.EXACTLY);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int cursor = 0;
        int width = r - l;
        int height = b - t;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            int cw = child.getMeasuredWidth();
            int ch = child.getMeasuredHeight();
            if (lp instanceof LayoutParams && ((LayoutParams) lp).weight > 0) {
                float w = ((LayoutParams) lp).weight;
                if (orientation == VERTICAL) ch = Math.max(ch, (int) (height * w));
                else cw = Math.max(cw, (int) (width * w));
            }
            int left;
            int top;
            if (orientation == VERTICAL) {
                left = (width - cw) / 2;
                top = cursor;
                cursor += ch;
            } else {
                left = cursor;
                top = (height - ch) / 2;
                cursor += cw;
            }
            if (lp instanceof MarginLayoutParams) {
                MarginLayoutParams mlp = (MarginLayoutParams) lp;
                left += mlp.leftMargin;
                top += mlp.topMargin;
            }
            child.layout(left, top, left + cw, top + ch);
        }
    }
}
