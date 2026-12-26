package eu.kanade.tachiyomi.ui.controller

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs

/**
 * One character the cursor can stand on.
 *
 * @param id stays the same when the text is laid out again, so the cursor can keep its place
 * @param rect in the coordinates of the surface that drew it
 * @param block text laid out together, such as one manga text box
 * @param startsRun the text does not continue from the previous character
 * @param startsParagraph the first character of a paragraph inside a block
 */
class CursorGlyph(
    val id: Any,
    val codePoint: Int,
    val rect: Rect,
    val vertical: Boolean,
    val block: Int = 0,
    val startsRun: Boolean = false,
    val startsParagraph: Boolean = false,
)

/** The smallest rectangle around both. */
infix fun Rect.union(other: Rect) = Rect(
    minOf(left, other.left),
    minOf(top, other.top),
    maxOf(right, other.right),
    maxOf(bottom, other.bottom),
)

/** How far to scroll to bring [rect] into this area, or zero if it is there already. */
fun Rect.distanceTo(rect: Rect) = Offset(
    minOf(0f, rect.left - left) + maxOf(0f, rect.right - right),
    minOf(0f, rect.top - top) + maxOf(0f, rect.bottom - bottom),
)

/** The character one step away on screen, or null if there is none that way. */
fun List<CursorGlyph>.step(from: Int, direction: Direction): Int? {
    val glyph = this[from]
    val upOrDown = direction == Direction.UP || direction == Direction.DOWN
    if (upOrDown == glyph.vertical) {
        return (if (direction.isForward(glyph.vertical)) from + 1 else from - 1).takeIf { it in indices }
    }

    val center = glyph.rect.center
    fun distance(index: Int) = this[index].rect.let {
        when (direction) {
            Direction.UP -> center.y - it.bottom
            Direction.DOWN -> it.top - center.y
            Direction.LEFT -> center.x - it.right
            Direction.RIGHT -> it.left - center.x
        }
    }
    fun drift(index: Int) = this[index].rect.center.let { if (upOrDown) abs(it.x - center.x) else abs(it.y - center.y) }

    val ahead = indices.filter { distance(it) >= 0 }
    val inBlock = ahead.filter { this[it].block == glyph.block }
    val nearest = inBlock.minByOrNull(::distance) ?: return ahead.minByOrNull { distance(it) + drift(it) }
    val lineEnd = distance(nearest) + this[nearest].rect.let { if (upOrDown) it.height else it.width } / 2
    return inBlock.filter { distance(it) <= lineEnd }.minBy(::drift)
}

/** One rectangle per line, rather than one per character. */
fun List<CursorGlyph>.lineRects(): List<Rect> = fold(emptyList<Rect>()) { lines, glyph ->
    val line = lines.lastOrNull()
    val rect = glyph.rect
    val continues = line != null &&
        if (glyph.vertical) {
            rect.center.x in line.left..line.right && rect.top >= line.top
        } else {
            rect.center.y in line.top..line.bottom && rect.left >= line.left
        }
    if (continues) lines.dropLast(1) + (line union rect) else lines + rect
}
