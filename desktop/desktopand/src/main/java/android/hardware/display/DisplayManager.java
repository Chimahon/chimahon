package android.hardware.display;

import android.os.Handler;
import android.view.Display;

/** Desktop Android runtime leaf: DisplayManager. */
public final class DisplayManager {
    public interface DisplayListener {
        void onDisplayAdded(int displayId);
        void onDisplayRemoved(int displayId);
        void onDisplayChanged(int displayId);
    }

    public static final int VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR = 1 << 4;

    private final Display defaultDisplay = new Display();

    public Display getDisplay(int displayId) {
        return displayId == Display.DEFAULT_DISPLAY ? defaultDisplay : null;
    }

    public Display[] getDisplays() {
        return new Display[] { defaultDisplay };
    }

    public void registerDisplayListener(DisplayListener listener, Handler handler) { }
    public void unregisterDisplayListener(DisplayListener listener) { }
}
