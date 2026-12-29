package android.app;

import android.graphics.Color;

/** Desktop Android runtime leaf: WallpaperColors carrier. */
public final class WallpaperColors {
    private final Color primaryColor;

    public WallpaperColors(Color primaryColor) {
        this.primaryColor = primaryColor != null ? primaryColor : Color.valueOf(Color.BLUE);
    }

    public Color getPrimaryColor() { return primaryColor; }
}
