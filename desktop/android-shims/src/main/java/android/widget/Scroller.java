package android.widget;

import android.content.Context;
import android.view.animation.Interpolator;

/** Desktop shim for android.widget.Scroller (time-based, AndroidX-compatible surface). */
public class Scroller {
    private int startX, startY, dx, dy, finalX, finalY, currX, currY;
    private long startTime;
    private int duration;
    private boolean finished = true;
    private final Interpolator interpolator;

    public Scroller(Context context) {
        this.interpolator = null;
    }

    public Scroller(Context context, Interpolator interpolator) {
        this.interpolator = interpolator;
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
        // Simplified fling: target is the bound in velocity direction.
        int targetX = velocityX > 0 ? maxX : velocityX < 0 ? minX : startX;
        int targetY = velocityY > 0 ? maxY : velocityY < 0 ? minY : startY;
        if (overX > 0) targetX = Math.max(minX, Math.min(maxX, targetX));
        if (overY > 0) targetY = Math.max(minY, Math.min(maxY, targetY));
        int distX = targetX - startX;
        int distY = targetY - startY;
        double dist = Math.hypot(distX, distY);
        double vel = Math.hypot(velocityX, velocityY);
        int dur = vel > 0 ? (int) Math.min(800, Math.max(120, dist / vel * 1000.0)) : 250;
        startScroll(startX, startY, distX, distY, dur);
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
