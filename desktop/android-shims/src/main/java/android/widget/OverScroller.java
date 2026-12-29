package android.widget;

import android.content.Context;
import android.view.animation.Interpolator;

/** Desktop shim for android.widget.OverScroller delegating to Scroller. */
public class OverScroller extends Scroller {
    public OverScroller(Context context) {
        super(context);
    }

    public OverScroller(Context context, Interpolator interpolator) {
        super(context, interpolator);
    }

    public OverScroller(Context context, Interpolator interpolator, float bounceCoefficientX, float bounceCoefficientY) {
        super(context, interpolator);
    }

    public OverScroller(Context context, Interpolator interpolator, float bounceCoefficientX, float bounceCoefficientY, boolean flywheel) {
        super(context, interpolator);
    }

    public void fling(int startX, int startY, int velocityX, int velocityY,
                      int minX, int maxX, int minY, int maxY,
                      int overX, int overY) {
        super.fling(startX, startY, velocityX, velocityY, minX, maxX, minY, maxY, overX, overY, 0, 0);
    }

    public boolean springBack(int startX, int startY, int minX, int maxX, int minY, int maxY) {
        int clampedX = Math.max(minX, Math.min(maxX, startX));
        int clampedY = Math.max(minY, Math.min(maxY, startY));
        if (clampedX == startX && clampedY == startY) {
            return false;
        }
        startScroll(startX, startY, clampedX - startX, clampedY - startY, 200);
        return true;
    }

    public boolean isOverScrolled() {
        return false;
    }
}
