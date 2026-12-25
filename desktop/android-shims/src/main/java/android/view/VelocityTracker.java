package android.view;

import java.util.ArrayList;
import java.util.List;

/** Desktop shim for android.view.VelocityTracker (touch history velocity). */
public final class VelocityTracker {
    private static class Sample {
        final long time;
        final float x, y;

        Sample(long time, float x, float y) {
            this.time = time;
            this.x = x;
            this.y = y;
        }
    }

    private final List<Sample> samples = new ArrayList<>();
    private float velocityX;
    private float velocityY;

    private VelocityTracker() {
    }

    public static VelocityTracker obtain() {
        return new VelocityTracker();
    }

    public void recycle() {
        samples.clear();
    }

    public void clear() {
        samples.clear();
        velocityX = 0;
        velocityY = 0;
    }

    public void addMovement(MotionEvent event) {
        samples.add(new Sample(event.getEventTime(), event.getX(), event.getY()));
        if (samples.size() > 32) samples.remove(0);
    }

    public void computeCurrentVelocity(int units) {
        computeCurrentVelocity(units, Float.MAX_VALUE);
    }

    public void computeCurrentVelocity(int units, float maxVelocity) {
        velocityX = 0;
        velocityY = 0;
        if (samples.size() < 2) return;
        Sample last = samples.get(samples.size() - 1);
        Sample first = samples.get(0);
        for (int i = samples.size() - 2; i >= 0; i--) {
            Sample s = samples.get(i);
            if (last.time - s.time <= 120) {
                first = s;
            } else {
                break;
            }
        }
        long dt = last.time - first.time;
        if (dt <= 0) return;
        float scale = units / (float) dt;
        velocityX = clamp((last.x - first.x) * scale, maxVelocity);
        velocityY = clamp((last.y - first.y) * scale, maxVelocity);
    }

    private static float clamp(float v, float max) {
        if (max <= 0) return v;
        return Math.max(-max, Math.min(max, v));
    }

    public float getXVelocity() { return velocityX; }
    public float getYVelocity() { return velocityY; }
    public float getXVelocity(int pointerId) { return velocityX; }
    public float getYVelocity(int pointerId) { return velocityY; }
}
