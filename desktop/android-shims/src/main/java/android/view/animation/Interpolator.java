package android.view.animation;

import android.animation.TimeInterpolator;

/** Desktop shim for android.view.animation.Interpolator. */
public interface Interpolator extends TimeInterpolator {
    @Override
    float getInterpolation(float input);
}
