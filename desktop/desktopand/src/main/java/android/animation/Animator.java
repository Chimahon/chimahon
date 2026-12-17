package android.animation;

import java.util.ArrayList;
import java.util.List;

/** Desktop shim for android.animation.Animator (SSIV/webtoon surface). */
public abstract class Animator {
    public interface AnimatorListener {
        void onAnimationStart(Animator animation);
        void onAnimationEnd(Animator animation);
        void onAnimationCancel(Animator animation);
        void onAnimationRepeat(Animator animation);
    }

    private final List<AnimatorListener> listeners = new ArrayList<>();
    private long duration = 300;
    private TimeInterpolator interpolator;

    public void setInterpolator(TimeInterpolator interpolator) {
        this.interpolator = interpolator;
    }

    public TimeInterpolator getInterpolator() {
        return interpolator;
    }

    public void addListener(AnimatorListener listener) {
        if (listener != null) listeners.add(listener);
    }

    public void removeListener(AnimatorListener listener) {
        listeners.remove(listener);
    }

    public Animator setDuration(long duration) {
        this.duration = duration;
        return this;
    }

    public long getDuration() { return duration; }

    public abstract void start();
    public abstract void cancel();
    public abstract boolean isRunning();

    void fireStart() {
        for (AnimatorListener l : new ArrayList<>(listeners)) l.onAnimationStart(this);
    }

    void fireEnd() {
        for (AnimatorListener l : new ArrayList<>(listeners)) l.onAnimationEnd(this);
    }

    void fireCancel() {
        for (AnimatorListener l : new ArrayList<>(listeners)) l.onAnimationCancel(this);
    }
}
