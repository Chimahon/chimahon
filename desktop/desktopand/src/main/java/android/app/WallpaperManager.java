package android.app;

import android.content.Context;

/** Desktop Android runtime leaf: WallpaperManager. */
public class WallpaperManager {
    public static final int FLAG_SYSTEM = 1;
    public static final int FLAG_LOCK = 2;

    private static final WallpaperManager INSTANCE = new WallpaperManager();

    public static WallpaperManager getInstance(Context context) {
        return INSTANCE;
    }

    public WallpaperColors getWallpaperColors(int which) {
        return null;
    }
}
