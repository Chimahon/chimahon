package android.hardware.display;

import android.view.Display;
import android.view.Surface;

/** Desktop Android runtime leaf: VirtualDisplay. */
public final class VirtualDisplay {
    public abstract static class Callback {
        public void onPaused() { }
        public void onResumed() { }
        public void onStopped() { }
    }

    private Surface surface;
    private final Display display = new Display();

    public Display getDisplay() { return display; }
    public Surface getSurface() { return surface; }
    public void setSurface(Surface surface) { this.surface = surface; }
    public void resize(int width, int height, int densityDpi) { }
    public void release() { }
}
