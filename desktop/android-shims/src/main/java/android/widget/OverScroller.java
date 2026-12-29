package android.widget;

import android.content.Context;
import android.view.animation.Interpolator;

/**
 * Desktop shim for android.widget.OverScroller.
 * Extends Object (matching Android SDK) and delegates internally to Scroller
 * so grafted final Scroller methods (e.g. setFriction) never collide.
 */
public class OverScroller {
    private final Scroller delegate;

    public OverScroller(Context context) {
        this(context, null);
    }

    public OverScroller(Context context, Interpolator interpolator) {
        this.delegate = new Scroller(context, interpolator);
    }

    public OverScroller(Context context, Interpolator interpolator, float bounceCoefficientX, float bounceCoefficientY) {
        this(context, interpolator);
    }

    public OverScroller(Context context, Interpolator interpolator, float bounceCoefficientX, float bounceCoefficientY, boolean flywheel) {
        this(context, interpolator);
    }

    public final boolean isFinished() { return delegate.isFinished(); }
    public final void forceFinished(boolean finished) { delegate.forceFinished(finished); }
    public final int getCurrX() { return delegate.getCurrX(); }
    public final int getCurrY() { return delegate.getCurrY(); }
    public float getCurrVelocity() { return delegate.getCurrVelocity(); }
    public final int getStartX() { return delegate.getStartX(); }
    public final int getStartY() { return delegate.getStartY(); }
    public final int getFinalX() { return delegate.getFinalX(); }
    public final int getFinalY() { return delegate.getFinalY(); }
    public boolean computeScrollOffset() { return delegate.computeScrollOffset(); }
    public void abortAnimation() { delegate.abortAnimation(); }

    public void startScroll(int startX, int startY, int dx, int dy) {
        delegate.startScroll(startX, startY, dx, dy);
    }

    public void startScroll(int startX, int startY, int dx, int dy, int duration) {
        delegate.startScroll(startX, startY, dx, dy, duration);
    }

    public void fling(int startX, int startY, int velocityX, int velocityY,
                      int minX, int maxX, int minY, int maxY) {
        delegate.fling(startX, startY, velocityX, velocityY, minX, maxX, minY, maxY);
    }

    public void fling(int startX, int startY, int velocityX, int velocityY,
                      int minX, int maxX, int minY, int maxY,
                      int overX, int overY) {
        delegate.fling(startX, startY, velocityX, velocityY, minX, maxX, minY, maxY, overX, overY, 0, 0);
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
