package android.view.animation;

import android.content.Context;

/** Desktop Android runtime leaf: animation resources resolve to no-op interpolators. */
public class AnimationUtils {
    public static Interpolator loadInterpolator(Context context, int id) {
        return new LinearInterpolator();
    }
}
