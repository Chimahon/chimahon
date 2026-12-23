package android.animation;

import android.util.Property;

/** Minimal desktop shim for android.animation.ObjectAnimator. */
public final class ObjectAnimator extends ValueAnimator {
    public static <T> ObjectAnimator ofFloat(T target, Property<T, Float> property, float... values) {
        if (target != null && property != null && values != null && values.length > 0) {
            try { property.set(target, values[values.length - 1]); } catch (Throwable ignored) { }
        }
        return new ObjectAnimator();
    }

    public static ObjectAnimator ofFloat(Object target, String propertyName, float... values) {
        return new ObjectAnimator();
    }

    public static ObjectAnimator ofInt(Object target, String propertyName, int... values) {
        return new ObjectAnimator();
    }

    public void setAutoCancel(boolean cancel) { }

    @Override
    public ObjectAnimator setDuration(long duration) {
        super.setDuration(duration);
        return this;
    }
}
