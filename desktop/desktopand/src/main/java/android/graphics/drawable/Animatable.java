package android.graphics.drawable;

/** Desktop Android runtime leaf: Animatable drawable contract. */
public interface Animatable {
    void start();
    void stop();
    boolean isRunning();
}
