package chimahon.ocr.history

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import eu.kanade.tachiyomi.ui.dictionary.scaleDownFactor
import java.io.ByteArrayOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

private const val SCREEN_OCR_HISTORY_MAX_DIMENSION = 1280
private const val SCREEN_OCR_HISTORY_THUMBNAIL_DIMENSION = 256
private const val SCREEN_OCR_HISTORY_JPEG_QUALITY = 70

internal fun Bitmap.toScreenOcrHistoryImage(
    maxDimension: Int = SCREEN_OCR_HISTORY_MAX_DIMENSION,
    thumbnailDimension: Int = SCREEN_OCR_HISTORY_THUMBNAIL_DIMENSION,
): ScreenOcrHistoryImage? {
    if (isRecycled || width <= 0 || height <= 0) return null

    val preview = scaledTo(maxDimension)
    try {
        val thumbnail = preview.centerCrop(thumbnailDimension) ?: return null
        try {
            val previewBytes = preview.compressToJpeg() ?: return null
            val thumbnailBytes = thumbnail.compressToJpeg() ?: return null
            return ScreenOcrHistoryImage(previewBytes, thumbnailBytes)
        } finally {
            if (thumbnail !== preview && thumbnail !== this) thumbnail.recycle()
        }
    } finally {
        if (preview !== this) preview.recycle()
    }
}

internal fun ScreenOcrHistoryImage.decodePreview(): Bitmap? = preview.decodeBitmap()

internal fun ScreenOcrHistoryImage.decodeThumbnail(): Bitmap? = thumbnail.decodeBitmap()

private fun ByteArray.decodeBitmap(): Bitmap? {
    return runCatching { BitmapFactory.decodeByteArray(this, 0, size) }.getOrNull()
}

private fun Bitmap.scaledTo(maxDimension: Int): Bitmap {
    val factor = scaleDownFactor(width, height, maxDimension)
    if (factor >= 1f) return this
    return Bitmap.createScaledBitmap(
        this,
        (width * factor).roundToInt().coerceAtLeast(1),
        (height * factor).roundToInt().coerceAtLeast(1),
        true,
    )
}

private fun Bitmap.centerCrop(size: Int): Bitmap? = runCatching {
    val target = size.coerceAtLeast(1)
    val side = min(width, height)
    val cropped = if (side == width && side == height) {
        this
    } else {
        Bitmap.createBitmap(this, (width - side) / 2, (height - side) / 2, side, side)
    }
    if (cropped.width == target && cropped.height == target) {
        cropped
    } else {
        Bitmap.createScaledBitmap(cropped, target, target, true).also { scaled ->
            if (scaled !== cropped && cropped !== this) cropped.recycle()
        }
    }
}.getOrNull()

private fun Bitmap.compressToJpeg(): ByteArray? {
    val output = ByteArrayOutputStream()
    return if (compress(Bitmap.CompressFormat.JPEG, SCREEN_OCR_HISTORY_JPEG_QUALITY, output)) {
        output.toByteArray()
    } else {
        null
    }
}
