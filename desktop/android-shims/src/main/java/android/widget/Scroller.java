package android.widget;

import android.content.Context;
import android.view.animation.Interpolator;

/** Desktop shim for android.widget.Scroller (time-based, AndroidX-compatible surface). */
public class Scroller {
    private static final double INFLEXION = 0.35;
    private static final double FRICTION = 0.015;
    private static final double DECELERATION_RATE = Math.log(0.78) / Math.log(0.9);

    private final double physicalCoeff;
    private int startX, startY, dx, dy, finalX, finalY, currX, currY;
    private long startTime;
    private int duration;
    private boolean finished = true;
    private final Interpolator interpolator;

    public Scroller(Context context) {
        this(context, null);
    }

    public Scroller(Context context, Interpolator interpolator) {
        this.interpolator = interpolator;
        physicalCoeff = 9.80665 * 39.37 * context.getResources().getDisplayMetrics().density * 160 * 0.84;
    }

    public boolean isFinished() { return finished; }
    public int getCurrX() { return currX; }
    public int getCurrY() { return currY; }
    public int getFinalX() { return finalX; }
    public int getFinalY() { return finalY; }
    public int getStartX() { return startX; }
    public int getStartY() { return startY; }
    public int getDuration() { return duration; }
    public float getCurrVelocity() { return 0f; }

    public void startScroll(int startX, int startY, int dx, int dy, int duration) {
        this.startX = startX;
        this.startY = startY;
        this.dx = dx;
        this.dy = dy;
        this.finalX = startX + dx;
        this.finalY = startY + dy;
        this.currX = startX;
        this.currY = startY;
        this.duration = Math.max(0, duration);
        this.startTime = System.currentTimeMillis();
        // Android semantics: even duration-0 scrolls are not finished until
        // the first computeScrollOffset() call snaps to the final position.
        this.finished = false;
    }

    public void startScroll(int startX, int startY, int dx, int dy) {
        startScroll(startX, startY, dx, dy, 250);
    }

    public void fling(int startX, int startY, int velocityX, int velocityY,
                     int minX, int maxX, int minY, int maxY) {
        fling(startX, startY, velocityX, velocityY, minX, maxX, minY, maxY, 0, 0, 0, 0);
    }

    public void fling(int startX, int startY, int velocityX, int velocityY,
                      int minX, int maxX, int minY, int maxY,
                      int overX, int overY, int overAngleX, int overAngleY) {
        // Same distance and duration as AOSP's OverScroller spline.
        double velocity = Math.hypot(velocityX, velocityY);
        if (velocity == 0) {
            startScroll(startX, startY, 0, 0, 0);
            return;
        }
        double l = Math.log(INFLEXION * velocity / (FRICTION * physicalCoeff));
        double distance = FRICTION * physicalCoeff * Math.exp(DECELERATION_RATE / (DECELERATION_RATE - 1) * l);
        int targetX = startX + (int) Math.round(distance * velocityX / velocity);
        int targetY = startY + (int) Math.round(distance * velocityY / velocity);
        targetX = Math.max(minX, Math.min(maxX, targetX));
        targetY = Math.max(minY, Math.min(maxY, targetY));
        int duration = (int) (1000 * Math.exp(l / (DECELERATION_RATE - 1)));
        startScroll(startX, startY, targetX - startX, targetY - startY, duration);
    }

    public boolean computeScrollOffset() {
        if (finished) return false;
        long elapsed = System.currentTimeMillis() - startTime;
        if (elapsed >= duration) {
            currX = finalX;
            currY = finalY;
            finished = true;
            return true;
        }
        float t = (float) elapsed / duration;
        float interp = interpolator != null ? interpolator.getInterpolation(t) : decelerate(t);
        currX = startX + Math.round(dx * interp);
        currY = startY + Math.round(dy * interp);
        return true;
    }

    private static float decelerate(float t) {
        float inv = 1f - t;
        return 1f - inv * inv;
    }

    public void abortAnimation() {
        currX = finalX;
        currY = finalY;
        finished = true;
    }

    public void forceFinished(boolean finished) {
        this.finished = finished;
    }

    public void setFinalX(int newX) {
        finalX = newX;
        dx = finalX - startX;
    }

    public void setFinalY(int newY) {
        finalY = newY;
        dy = finalY - startY;
    }
}
