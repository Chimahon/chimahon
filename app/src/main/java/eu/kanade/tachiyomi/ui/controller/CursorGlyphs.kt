package eu.kanade.tachiyomi.ui.controller

import androidx.compose.ui.geometry.Rect
import java.text.BreakIterator
import java.util.Locale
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
) {
    /** Whether [direction] follows the reading order. Vertical text runs from right to left. */
    fun isForward(direction: Direction) =
        direction == Direction.DOWN || direction == if (vertical) Direction.LEFT else Direction.RIGHT
}

/** The character one step away on screen, or null if there is none that way. */
fun List<CursorGlyph>.step(from: Int, direction: Direction): Int? {
    val glyph = this[from]
    val upOrDown = direction == Direction.UP || direction == Direction.DOWN
    if (upOrDown == glyph.vertical) {
        return (if (glyph.isForward(direction)) from + 1 else from - 1).takeIf { it in indices }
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

/** Whether there is no text left in that direction. Boxes placed freely only end with the last one. */
fun List<CursorGlyph>.isPageEdge(index: Int, forward: Boolean) =
    this[index].block == (if (forward) last() else first()).block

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
    if (continues) {
        lines.dropLast(1) + Rect(
            minOf(line.left, rect.left),
            minOf(line.top, rect.top),
            maxOf(line.right, rect.right),
            maxOf(line.bottom, rect.bottom),
        )
    } else {
        lines + rect
    }
}

/** Word positions in a page of text. The system's word breaker knows Japanese and Chinese words. */
class WordIndex(private val glyphs: List<CursorGlyph>, locale: Locale) {
    /** Where words, and the punctuation between them, start. */
    private val starts: List<Int>

    init {
        val text = StringBuilder()
        val offsets = glyphs.map {
            if (it.startsRun) text.append('\n')
            text.length.also { _ -> text.appendCodePoint(it.codePoint) }
        }
        val breaks = BreakIterator.getWordInstance(locale).apply { setText(text.toString()) }
        starts = glyphs.indices.filter { breaks.isBoundary(offsets[it]) }
    }

    fun before(index: Int): Int? = starts.lastOrNull { it < index && isWord(it) }

    fun after(index: Int): Int? = starts.firstOrNull { it > index && isWord(it) }

    fun around(index: Int): IntRange {
        val start = starts.lastOrNull { it <= index } ?: 0
        val end = starts.firstOrNull { it > index } ?: glyphs.size
        return start until end
    }

    private fun isWord(index: Int) = Character.isLetterOrDigit(glyphs[index].codePoint)
}
