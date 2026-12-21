package androidx.viewpager.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;

/**
 * Desktop shim facade for AndroidX ViewPager: horizontal-only pager backed
 * by the DirectionalViewPager engine. Nested listener/transformer types use
 * the exact AndroidX binary names Chimahon code imports.
 */
public class ViewPager extends DirectionalViewPager {
    public static final int SCROLL_STATE_IDLE = 0;
    public static final int SCROLL_STATE_DRAGGING = 1;
    public static final int SCROLL_STATE_SETTLING = 2;

    public interface OnPageChangeListener {
        void onPageScrolled(int position, float positionOffset, int positionOffsetPixels);
        void onPageSelected(int position);
        void onPageScrollStateChanged(int state);
    }

    public static class SimpleOnPageChangeListener implements OnPageChangeListener {
        @Override public void onPageScrolled(int position, float positionOffset, int positionOffsetPixels) { }
        @Override public void onPageSelected(int position) { }
        @Override public void onPageScrollStateChanged(int state) { }
    }

    public interface PageTransformer {
        void transformPage(View page, float position);
    }

    public static class LayoutParams extends DirectionalViewPager.LayoutParams {
        public LayoutParams() {
            super();
        }

        public LayoutParams(int width, int height) {
            super(width, height);
        }

        public LayoutParams(Context context, AttributeSet attrs) {
            super(context, attrs);
        }

        public LayoutParams(android.view.ViewGroup.LayoutParams source) {
            super(source);
        }
    }

    public ViewPager(Context context) {
        super(context, true);
    }

    public ViewPager(Context context, AttributeSet attrs) {
        super(context, true);
    }
}
