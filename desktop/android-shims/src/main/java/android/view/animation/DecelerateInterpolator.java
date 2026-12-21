package android.view.animation;

/** Desktop shim (AndroidX formula). */
public class DecelerateInterpolator implements Interpolator {
    private final float factor;

    public DecelerateInterpolator() {
        this.factor = 1.0f;
    }

    public DecelerateInterpolator(float factor) {
        this.factor = factor;
    }

    @Override public float getInterpolation(float input) {
        float result;
        if (factor == 1.0f) {
            result = 1.0f - (1.0f - input) * (1.0f - input);
        } else {
            result = 1.0f - (float) Math.pow(1.0f - input, 2 * factor);
        }
        return result;
    }
}
