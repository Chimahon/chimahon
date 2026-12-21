package androidx.compose.ui.graphics;

/**
 * Desktop facade for the Android artifact's AndroidCanvas_androidKt.
 * Precompiled libraries (Haze blur) link against
 * `androidx.compose.ui.graphics.AndroidCanvas_androidKt.getNativeCanvas(Canvas)`
 * and `.Canvas(android.graphics.Canvas)`. Desktop Compose canvases are
 * Skia-backed, and the desktopand android.graphics.Canvas already wraps Skia,
 * so both directions unwrap/wrap the same underlying Skia canvas.
 * (Java, not Kotlin: a Kotlin `Canvas.nativeCanvas` property would clash with
 * the desktop artifact's Skia-typed property of the same name.)
 */
public final class AndroidCanvas_androidKt {

    private AndroidCanvas_androidKt() { }

    public static android.graphics.Canvas getNativeCanvas(Canvas canvas) {
        if (canvas instanceof SkiaBackedCanvas backed) {
            org.jetbrains.skia.Canvas skia = backed.getInternalSkiaCanvas$ui_graphics();
            int width = 0;
            int height = 0;
            try {
                var m = skia.getClass().getMethod("getBaseLayerWidth");
                width = ((Number) m.invoke(skia)).intValue();
                var h = skia.getClass().getMethod("getBaseLayerHeight");
                height = ((Number) h.invoke(skia)).intValue();
            } catch (Throwable ignored) {
                width = 0;
                height = 0;
            }
            return new android.graphics.Canvas(skia, width, height);
        }
        throw new IllegalStateException(
            "getNativeCanvas: unsupported Canvas implementation " + canvas.getClass().getName());
    }

    public static Canvas Canvas(android.graphics.Canvas androidCanvas) {
        org.jetbrains.skia.Canvas skia = androidCanvas.skiaCanvas();
        if (skia == null) {
            throw new IllegalStateException("Canvas: android canvas has no Skia backing");
        }
        return new SkiaBackedCanvas(skia);
    }
}
