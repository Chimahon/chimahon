package android.animation;

import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Desktop shim for android.animation.ValueAnimator (Timer-driven, 60fps ticks). */
public class ValueAnimator extends Animator {
    public interface AnimatorUpdateListener {
        void onAnimationUpdate(ValueAnimator animation);
    }

    private static final ScheduledExecutorService TIMER =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "value-animator");
                t.setDaemon(true);
                return t;
            });

    private final float[] floatValues;
    private final int[] intValues;
    private final boolean isFloat;
    private TimeInterpolator interpolator = new DecelerateInterpolator();
    private final List<AnimatorUpdateListener> updateListeners = new ArrayList<>();
    private volatile boolean running;
    private volatile boolean cancelled;
    private float animatedFraction;
    private long startTime;

    public ValueAnimator() {
        this.floatValues = new float[] { 0f };
        this.intValues = null;
        this.isFloat = true;
    }

    private ValueAnimator(float[] values, boolean isFloat) {
        this.floatValues = values;
        this.intValues = null;
        this.isFloat = isFloat;
    }

    private ValueAnimator(int[] values) {
        this.floatValues = null;
        this.intValues = values;
        this.isFloat = false;
    }

    public static ValueAnimator ofFloat(float... values) {
        return new ValueAnimator(values, true);
    }

    public static ValueAnimator ofInt(int... values) {
        return new ValueAnimator(values);
    }

    @Override
    public void setInterpolator(TimeInterpolator interpolator) {
        this.interpolator = interpolator;
        super.setInterpolator(interpolator);
    }

    @Override
    public ValueAnimator setDuration(long duration) {
        super.setDuration(duration);
        return this;
    }

    public void addUpdateListener(AnimatorUpdateListener listener) {
        if (listener != null) updateListeners.add(listener);
    }

    public void removeUpdateListener(AnimatorUpdateListener listener) {
        updateListeners.remove(listener);
    }

    public Object getAnimatedValue() {
        float v = animatedValueFloat();
        return isFloat ? (Object) v : (Object) Math.round(v);
    }

    public float getAnimatedFraction() { return animatedFraction; }

    private float animatedValueFloat() {
        float[] vals = isFloat ? floatValues : null;
        if (isFloat) {
            if (vals.length == 1) return vals[0];
            int seg = Math.min((int) (animatedFraction * (vals.length - 1)), vals.length - 2);
            float local = animatedFraction * (vals.length - 1) - seg;
            return vals[seg] + (vals[seg + 1] - vals[seg]) * local;
        }
        if (intValues.length == 1) return intValues[0];
        int seg = Math.min((int) (animatedFraction * (intValues.length - 1)), intValues.length - 2);
        float local = animatedFraction * (intValues.length - 1) - seg;
        return intValues[seg] + (intValues[seg + 1] - intValues[seg]) * local;
    }

    @Override
    public void start() {
        if (running) return;
        running = true;
        cancelled = false;
        startTime = System.currentTimeMillis();
        fireStart();
        scheduleTick();
    }

    private void scheduleTick() {
        TIMER.schedule(() -> {
            if (!running || cancelled) return;
            javax.swing.SwingUtilities.invokeLater(() -> {
                if (!running || cancelled) return;
                long elapsed = System.currentTimeMillis() - startTime;
                long dur = Math.max(1, getDuration());
                float linear = Math.min(1f, elapsed / (float) dur);
                animatedFraction = interpolator != null ? interpolator.getInterpolation(linear) : linear;
                for (AnimatorUpdateListener l : new ArrayList<>(updateListeners)) l.onAnimationUpdate(this);
                if (linear >= 1f) {
                    running = false;
                    fireEnd();
                } else if (running && !cancelled) {
                    scheduleTick();
                }
            });
        }, 16, TimeUnit.MILLISECONDS);
    }

    @Override
    public void cancel() {
        if (!running) return;
        cancelled = true;
        running = false;
        fireCancel();
        fireEnd();
    }

    @Override
    public boolean isRunning() { return running; }
}
