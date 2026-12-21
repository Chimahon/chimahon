package android.view.animation;

/** Desktop Android runtime leaf: identity linear interpolator. */
public class LinearInterpolator implements Interpolator {
    public LinearInterpolator() { }

    @Override
    public float getInterpolation(float input) {
        return input;
    }
}
