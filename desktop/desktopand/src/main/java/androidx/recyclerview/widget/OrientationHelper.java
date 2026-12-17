package androidx.recyclerview.widget;

import android.view.View;

/** Desktop shim for androidx.recyclerview.widget.OrientationHelper (webtoon surface). */
public class OrientationHelper {
    public static final int HORIZONTAL = 0;
    public static final int VERTICAL = 1;

    public static class Callback implements ViewBoundsCheck.Callback {
        public int parentStart;
        public int parentEnd;
        private final LinearLayoutManager layoutManager;
        private final boolean horizontal;

        public Callback(LinearLayoutManager layoutManager, boolean horizontal) {
            this.layoutManager = layoutManager;
            this.horizontal = horizontal;
        }

        public int getChildStart(View child) {
            return horizontal ? child.getLeft() : child.getTop();
        }

        public int getChildEnd(View child) {
            return horizontal ? child.getRight() : child.getBottom();
        }

        public int getParentStart() { return parentStart; }
        public int getParentEnd() { return parentEnd; }
    }

    private final Callback callback;

    public OrientationHelper(LinearLayoutManager layoutManager, boolean horizontal) {
        this.callback = new Callback(layoutManager, horizontal);
    }

    public Callback getCallback() { return callback; }

    public static OrientationHelper createHorizontalHelper(LinearLayoutManager layoutManager) {
        return new OrientationHelper(layoutManager, true);
    }

    public static OrientationHelper createVerticalHelper(LinearLayoutManager layoutManager) {
        return new OrientationHelper(layoutManager, false);
    }
}
