package android.animation;

/** Desktop Android runtime leaf: animation time interpolator contract. */
public interface TimeInterpolator {
    float getInterpolation(float input);
}
