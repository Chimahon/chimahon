package android.widget;

import android.content.Context;
import android.util.AttributeSet;

/** Desktop Android runtime leaf: HorizontalScrollView. */
public class HorizontalScrollView extends FrameLayout {
    private boolean fillViewport;

    public HorizontalScrollView(Context context) { super(context); }
    public HorizontalScrollView(Context context, AttributeSet attrs) { super(context, attrs); }
    public HorizontalScrollView(Context context, AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); }

    public boolean isFillViewport() { return fillViewport; }
    public void setFillViewport(boolean fillViewport) { this.fillViewport = fillViewport; }
    public void smoothScrollTo(int x, int y) { scrollTo(x, y); }
    public void smoothScrollBy(int dx, int dy) { scrollBy(dx, dy); }
}
