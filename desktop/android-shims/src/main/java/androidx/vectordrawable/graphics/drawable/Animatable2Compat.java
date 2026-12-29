package androidx.vectordrawable.graphics.drawable;

import android.graphics.drawable.Drawable;

/** Minimal desktop shim for androidx.vectordrawable.graphics.drawable.Animatable2Compat. */
public interface Animatable2Compat {
    void registerAnimationCallback(AnimationCallback callback);
    boolean unregisterAnimationCallback(AnimationCallback callback);
    void clearAnimationCallbacks();

    abstract class AnimationCallback {
        public void onAnimationStart(Drawable drawable) { }
        public void onAnimationEnd(Drawable drawable) { }
    }
}
