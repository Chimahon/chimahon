package android.animation;

import java.util.ArrayList;
import java.util.List;

/** Desktop shim for android.animation.AnimatorSet (plays children together). */
public class AnimatorSet extends Animator {
    private final List<Animator> children = new ArrayList<>();
    private int endedCount;
    private boolean running;

    public AnimatorSet() {
    }

    @Override
    public void setInterpolator(TimeInterpolator interpolator) {
        super.setInterpolator(interpolator);
        for (Animator child : children) child.setInterpolator(interpolator);
    }

    @Override
    public AnimatorSet setDuration(long duration) {
        super.setDuration(duration);
        for (Animator child : children) child.setDuration(duration);
        return this;
    }

    public void playTogether(Animator... animators) {
        children.clear();
        if (animators != null) {
            for (Animator a : animators) if (a != null) children.add(a);
        }
    }

    public void playTogether(java.util.Collection<Animator> animators) {
        children.clear();
        if (animators != null) {
            for (Animator a : animators) if (a != null) children.add(a);
        }
    }

    public Builder play(Animator animator) {
        return new Builder(animator);
    }

    public class Builder {
        private final Animator animator;

        Builder(Animator animator) {
            this.animator = animator;
        }

        public Builder with(Animator other) {
            children.add(other);
            return this;
        }

        public Builder before(Animator other) {
            children.add(other);
            return this;
        }

        public Builder after(Animator other) {
            children.add(other);
            return this;
        }
    }

    @Override
    public void start() {
        if (running) return;
        running = true;
        endedCount = 0;
        fireStart();
        if (children.isEmpty()) {
            running = false;
            fireEnd();
            return;
        }
        for (Animator child : children) {
            child.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    endedCount++;
                    if (endedCount >= children.size() && running) {
                        running = false;
                        fireEnd();
                    }
                }
            });
            child.start();
        }
    }

    @Override
    public void cancel() {
        if (!running) return;
        running = false;
        for (Animator child : children) child.cancel();
        fireCancel();
        fireEnd();
    }

    @Override
    public boolean isRunning() { return running; }
}
