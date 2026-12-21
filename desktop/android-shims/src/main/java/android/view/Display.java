package android.view;

/** Desktop Android runtime leaf: display metadata derived from AWT display. */
public class Display {
    public static final int DEFAULT_DISPLAY = 0;

    private final int displayId;
    private int widthPixels = 1280;
    private int heightPixels = 800;

    public Display() {
        this(DEFAULT_DISPLAY);
    }

    public Display(int displayId) {
        this.displayId = displayId;
        try {
            java.awt.GraphicsConfiguration gc = java.awt.GraphicsEnvironment
                    .getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration();
            java.awt.Rectangle bounds = gc.getBounds();
            if (bounds.width > 0) widthPixels = bounds.width;
            if (bounds.height > 0) heightPixels = bounds.height;
        } catch (Throwable ignored) {
        }
    }

    public int getDisplayId() { return displayId; }
    public void getSize(android.graphics.Point outSize) {
        if (outSize != null) {
            outSize.x = widthPixels;
            outSize.y = heightPixels;
        }
    }
    public void getRealSize(android.graphics.Point outSize) { getSize(outSize); }
    public void getMetrics(android.util.DisplayMetrics outMetrics) {
        if (outMetrics != null) {
            outMetrics.widthPixels = widthPixels;
            outMetrics.heightPixels = heightPixels;
        }
    }
    public void getRealMetrics(android.util.DisplayMetrics outMetrics) {
        getMetrics(outMetrics);
    }
    public int getWidth() { return widthPixels; }
    public int getHeight() { return heightPixels; }
    public float getRefreshRate() { return 60f; }
}
