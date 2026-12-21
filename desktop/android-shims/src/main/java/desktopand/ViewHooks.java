package desktopand;

import android.view.View;

import java.awt.Graphics;

/**
 * Bridge to desktop-only View embedding hooks (invalidate/layout/paint),
 * kept out of android.jar signatures so Kotlin callers compile against the
 * desktop leaf instead of the stub jar.
 */
public final class ViewHooks {
    private ViewHooks() {
    }

    public static void setInvalidateHook(Runnable hook) {
        View.setInvalidateHook(hook);
    }

    public static void setLayoutHook(Runnable hook) {
        View.setLayoutHook(hook);
    }

    public static void addInvalidateListener(Runnable listener) {
        View.addInvalidateListener(listener);
    }

    public static void removeInvalidateListener(Runnable listener) {
        View.removeInvalidateListener(listener);
    }

    public static void addLayoutListener(Runnable listener) {
        View.addLayoutListener(listener);
    }

    public static void removeLayoutListener(Runnable listener) {
        View.removeLayoutListener(listener);
    }

    public static void paint(View root, Graphics graphics) {
        root.paint(graphics);
    }

    /**
     * Renders the Android view hierarchy directly into Compose's Skia canvas
     * (zero offscreen raster buffer, zero snapshot copy, zero CPU->GPU upload).
     */
    public static void render(View root, org.jetbrains.skia.Canvas skiaCanvas, int width, int height) {
        int w = Math.max(1, width);
        int h = Math.max(1, height);
        int saved = skiaCanvas.save();
        try {
            skiaCanvas.clipRect(org.jetbrains.skia.Rect.makeLTRB(0, 0, w, h));
            android.graphics.Canvas canvas = new android.graphics.Canvas(skiaCanvas, w, h);
            root.draw(canvas);
        } finally {
            skiaCanvas.restoreToCount(saved);
        }
    }

    /**
     * Renders the Android view hierarchy into a fresh Skia raster image.
     */
    public static org.jetbrains.skia.Image render(View root, int width, int height) {
        int w = Math.max(1, width);
        int h = Math.max(1, height);
        org.jetbrains.skia.Surface surface =
                org.jetbrains.skia.Surface.Companion.makeRasterN32Premul(w, h);
        try {
            android.graphics.Canvas canvas = new android.graphics.Canvas(surface, w, h);
            root.draw(canvas);
            return surface.makeImageSnapshot();
        } finally {
            surface.close();
        }
    }
}
