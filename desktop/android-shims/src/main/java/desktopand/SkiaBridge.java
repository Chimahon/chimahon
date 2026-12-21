package desktopand;

import android.graphics.Bitmap;

/**
 * Bridge for Skia bitmap conversions used by Compose/Coil adapters.
 * Android framework leaves are compiled against android.jar stubs at Kotlin
 * compile time, so these desktop-only conversions live outside android.*
 * and are called from the desktop shims/patchers explicitly.
 */
public final class SkiaBridge {
    private SkiaBridge() {
    }

    /** Fresh Skia image view over a desktop bitmap; caller closes it. */
    public static org.jetbrains.skia.Image skiaImageOf(Bitmap bitmap) {
        return bitmap.skiaImage();
    }

    /** Owned Skia bitmap clone for Coil's Android-signature BitmapImage bridge. */
    public static org.jetbrains.skia.Bitmap skiaBitmapCloneOf(Bitmap bitmap) {
        return bitmap.skiaBitmapClone();
    }

    /** Android bitmap leaf wrapping a clone of the given Skia bitmap. */
    public static Bitmap androidBitmapOf(org.jetbrains.skia.Bitmap skiaBitmap) {
        return Bitmap.fromSkiaBitmap(skiaBitmap);
    }
}
