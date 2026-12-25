package chimahon.ocr

import android.graphics.Bitmap
import java.io.Closeable
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Optional local recognizer. The page detector supplies the line geometry. */
interface Charspot : Closeable {
    fun read(bitmap: Bitmap, lines: List<EngineLine>, language: OcrLanguage): List<EngineLine>
}

data class CharspotGrid(val width: Int, val height: Int, val imageWidth: Int, val imageHeight: Int)

// CharSpot Nano v1.1.1 accepts at most 196 cells of 16x16, preserving the crop aspect.
fun charspotGrid(width: Int, height: Int): CharspotGrid {
    require(width > 0 && height > 0)
    var low = 0.0
    var high = 196.0 / maxOf(width, height)
    repeat(54) {
        val scale = (low + high) / 2
        if (ceil(width * scale) * ceil(height * scale) <= 196) low = scale else high = scale
    }
    val w = ceil(width * low).toInt() * 16
    val h = ceil(height * low).toInt() * 16
    return CharspotGrid(w, h, (width * low * 16).roundToInt().coerceIn(1, w),
        (height * low * 16).roundToInt().coerceIn(1, h))
}

fun charspotVocabulary(characters: List<String>): List<String> = buildList {
    require(characters.size == 6817)
    addAll(characters)
    add("")
    for (a in "!?") for (b in "!?") add("$a$b")
    for (a in "!?") for (b in "!?") for (c in "!?") add("$a$b$c")
}
