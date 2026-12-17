package android.view;

/**
 * Desktop Android runtime leaf: ViewPropertyAnimator subset. Animations are
 * applied immediately (desktop reader chrome does not rely on long tweens).
 */
public class ViewPropertyAnimator {
    private final View view;
    private float alpha = Float.NaN;
    private float translationX = Float.NaN;
    private float translationY = Float.NaN;
    private float x = Float.NaN;
    private float y = Float.NaN;
    private float scaleX = Float.NaN;
    private float scaleY = Float.NaN;
    private float rotation = Float.NaN;
    private long duration = 300;
    private long startDelay;
    private Runnable startAction;
    private Runnable endAction;

    ViewPropertyAnimator(View view) {
        this.view = view;
    }

    public ViewPropertyAnimator alpha(float value) { alpha = value; return this; }
    public ViewPropertyAnimator translationX(float value) { translationX = value; return this; }
    public ViewPropertyAnimator translationY(float value) { translationY = value; return this; }
    public ViewPropertyAnimator translationZ(float value) { return this; }
    public ViewPropertyAnimator x(float value) { x = value; return this; }
    public ViewPropertyAnimator y(float value) { y = value; return this; }
    public ViewPropertyAnimator scaleX(float value) { scaleX = value; return this; }
    public ViewPropertyAnimator scaleY(float value) { scaleY = value; return this; }
    public ViewPropertyAnimator rotation(float value) { rotation = value; return this; }
    public ViewPropertyAnimator rotationX(float value) { return this; }
    public ViewPropertyAnimator rotationY(float value) { return this; }
    public ViewPropertyAnimator setDuration(long duration) { this.duration = duration; return this; }
    public long getDuration() { return duration; }
    public ViewPropertyAnimator setStartDelay(long delay) { this.startDelay = delay; return this; }
    public long getStartDelay() { return startDelay; }
    public ViewPropertyAnimator setInterpolator(Object interpolator) { return this; }
    public ViewPropertyAnimator withLayer() { return this; }
    public ViewPropertyAnimator withStartAction(Runnable runnable) { this.startAction = runnable; return this; }
    public ViewPropertyAnimator withEndAction(Runnable runnable) { this.endAction = runnable; return this; }
    public void setListener(Object listener) { }
    public void start() {
        if (startAction != null) startAction.run();
        if (view != null) {
            if (!Float.isNaN(alpha)) view.setAlpha(alpha);
            if (!Float.isNaN(translationX)) view.setTranslationX(translationX);
            if (!Float.isNaN(translationY)) view.setTranslationY(translationY);
            if (!Float.isNaN(x)) view.setX(x);
            if (!Float.isNaN(y)) view.setY(y);
            if (!Float.isNaN(scaleX)) view.setScaleX(scaleX);
            if (!Float.isNaN(scaleY)) view.setScaleY(scaleY);
            if (!Float.isNaN(rotation)) view.setRotation(rotation);
            view.invalidate();
        }
        if (endAction != null) endAction.run();
    }
    public void cancel() { }
    public void withLayerUnused() { }
}
