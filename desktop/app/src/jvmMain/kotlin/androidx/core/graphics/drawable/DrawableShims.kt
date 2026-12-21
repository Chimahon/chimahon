package androidx.core.graphics.drawable

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable

/** Desktop drawable rasterization for androidx.core helpers (real drawables). */
fun Drawable.toBitmap(
    width: Int = intrinsicWidth,
    height: Int = intrinsicHeight,
    config: Bitmap.Config? = null,
): Bitmap {
    val targetWidth = width.coerceAtLeast(1)
    val targetHeight = height.coerceAtLeast(1)
    val targetConfig = config ?: Bitmap.Config.ARGB_8888
    return when (this) {
        is BitmapDrawable -> {
            val source = bitmap
            when {
                source == null -> Bitmap.createBitmap(targetWidth, targetHeight, targetConfig)
                source.width == targetWidth && source.height == targetHeight -> source
                else -> Bitmap.createScaledBitmap(source, targetWidth, targetHeight, true)
            }
        }
        is ColorDrawable -> Bitmap.createBitmap(targetWidth, targetHeight, targetConfig).also { bitmap ->
            Canvas(bitmap).drawColor(color)
        }
        else -> Bitmap.createBitmap(targetWidth, targetHeight, targetConfig).also { bitmap ->
            setBounds(0, 0, targetWidth, targetHeight)
            draw(Canvas(bitmap))
        }
    }
}
