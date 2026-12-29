package androidx.compose.ui.graphics

import android.graphics.Bitmap

/**
 * Desktop bridge: Android bitmap -> Compose image. The desktop bitmap leaf
 * is Skia-backed, so this wraps its Skia image directly instead of copying
 * pixels (matching [AndroidDrawables] bitmap loading). Routed through
 * [desktopand.SkiaBridge] because the compile-time android.jar stub does not
 * declare the leaf's `skiaImage()` method.
 */
fun Bitmap.asImageBitmap(): ImageBitmap =
    desktopand.SkiaBridge.skiaImageOf(this).toComposeImageBitmap()
