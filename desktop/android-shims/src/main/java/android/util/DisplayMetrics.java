package android.util;

/**
 * Desktop Android runtime leaf: metrics derived from the host AWT display
 * (screen bounds + UI scale), not fixed constants. Density follows the
 * platform scale factor with the Android mdpi baseline (160 dpi = 1.0x).
 */
public class DisplayMetrics {
    public static final int DENSITY_LOW = 120;
    public static final int DENSITY_MEDIUM = 160;
    public static final int DENSITY_DEFAULT = DENSITY_MEDIUM;
    public static final int DENSITY_HIGH = 240;
    public static final int DENSITY_XHIGH = 320;
    public static final int DENSITY_XXHIGH = 480;
    public static final int DENSITY_XXXHIGH = 640;

    public int widthPixels = 1280;
    public int heightPixels = 800;
    public int densityDpi = 160;
    public float density = 1f;
    public float scaledDensity = 1f;
    public float xdpi = 160f;
    public float ydpi = 160f;

    public DisplayMetrics() {
        refreshFromDisplay();
    }

    public void refreshFromDisplay() {
        int w = widthPixels;
        int h = heightPixels;
        float scale = 1f;
        try {
            java.awt.GraphicsDevice device = java.awt.GraphicsEnvironment
                    .getLocalGraphicsEnvironment().getDefaultScreenDevice();
            java.awt.GraphicsConfiguration gc = device.getDefaultConfiguration();
            java.awt.Rectangle bounds = gc.getBounds();
            if (bounds.width > 0 && bounds.height > 0) {
                w = bounds.width;
                h = bounds.height;
            }
            scale = (float) gc.getDefaultTransform().getScaleX();
        } catch (Throwable ignored) {
        }
        if (scale <= 0f) scale = 1f;
        widthPixels = w;
        heightPixels = h;
        density = scale;
        densityDpi = Math.round(160f * scale);
        scaledDensity = density;
        xdpi = densityDpi;
        ydpi = densityDpi;
    }

    public void setTo(DisplayMetrics other) {
        if (other == null) return;
        widthPixels = other.widthPixels;
        heightPixels = other.heightPixels;
        densityDpi = other.densityDpi;
        density = other.density;
        scaledDensity = other.scaledDensity;
        xdpi = other.xdpi;
        ydpi = other.ydpi;
    }
}
