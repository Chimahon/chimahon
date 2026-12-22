package eu.kanade.tachiyomi.ui.player.controls

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import eu.kanade.tachiyomi.ui.reader.viewer.extractOcrLookupString
import eu.kanade.tachiyomi.ui.reader.viewer.isLookupStartChar
import `is`.xyz.mpv.MPVLib
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs

/** One native render snapshot. Offsets are UTF-16; times already use the video timeline. */
@Serializable
internal data class NativeSubtitleGeometry(
    val version: Int,
    val w: Int,
    val h: Int,
    val events: List<NativeSubtitleEvent>,
) {
    /** The subtitles as they appear on a surface of this size. */
    fun place(width: Int, height: Int, track: String): List<PlacedSubtitle> {
        if (version != 1 || w <= 0 || h <= 0 || width <= 0 || height <= 0) return emptyList()
        val scaleX = width.toFloat() / w
        val scaleY = height.toFloat() / h
        return events
            .filter { it.start.isFinite() && it.end.isFinite() && it.end > it.start }
            .map { PlacedSubtitle(track, it, spansForEvent(it, scaleX, scaleY)) }
            .filter { it.rectangles.isNotEmpty() }
    }

    private fun spansForEvent(event: NativeSubtitleEvent, scaleX: Float, scaleY: Float): List<NativeSubtitleRectangle> {
        return event.spans
            .filter { it.start >= 0 && it.end in (it.start + 1)..event.text.length && it.w > 0 && it.h > 0 }
            .map { NativeSubtitleRectangle(it.start, it.end, it.rect(scaleX, scaleY)) }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(value: String?): NativeSubtitleGeometry? = value?.takeIf { it.isNotBlank() }?.let {
            runCatching { json.decodeFromString<NativeSubtitleGeometry>(it) }.getOrNull()
        }

        /** What mpv last drew, for each subtitle track. */
        fun onScreen(width: Int, height: Int): Sequence<List<PlacedSubtitle>> =
            sequenceOf("sub-text-geometry", "secondary-sub-text-geometry").mapNotNull { property ->
                parse(MPVLib.getPropertyString(property))?.place(width, height, property)
            }
    }
}

internal class PlacedSubtitle(
    track: String,
    val event: NativeSubtitleEvent,
    val rectangles: List<NativeSubtitleRectangle>,
) {
    val key = "$track:${event.id}:${event.start}:${event.end}"

    /** Null if there is nothing to look up at [offset]. */
    fun lookup(offset: Int): SubtitleLookupRequest? {
        val lookup = extractOcrLookupString(event.text, offset).take(80).trim()
        if (lookup.isBlank()) return null
        val bounds = rectangles.map { it.bounds }.reduce { a, b ->
            Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
        }
        return SubtitleLookupRequest(
            lookupString = lookup,
            fullText = event.text,
            charOffset = offset,
            tapCharOffset = offset,
            lineText = event.text,
            lineIndex = 0,
            lineStartOffset = 0,
            anchorX = bounds.left,
            anchorY = bounds.top,
            anchorWidth = bounds.width,
            anchorHeight = bounds.height,
            lineLeft = bounds.left,
            lineTop = bounds.top,
            lineWidth = bounds.width,
            lineHeight = bounds.height,
            cueStartSeconds = event.start,
            cueEndSeconds = event.end,
            nativeCueKey = key,
            nativeRectangles = rectangles,
        )
    }
}

internal fun List<PlacedSubtitle>.lookupAt(x: Float, y: Float): SubtitleLookupRequest? {
    val point = Offset(x, y)
    for (subtitle in asReversed()) {
        val text = subtitle.event.text
        val directHit = subtitle.rectangles
            .filter { it.bounds.contains(point) }
            .minByOrNull { it.bounds.width * it.bounds.height }
        val selected = if (directHit != null && isLookupStartChar(text[directHit.start])) {
            directHit
        } else {
            subtitle.rectangles.groupVisualLines()
                .filter { (lineRect, _) -> lineRect.contains(point) }
                .flatMap { (_, lineGlyphs) -> lineGlyphs }
                .filter { isLookupStartChar(text[it.start]) }
                .minByOrNull { distanceSquaredToRect(point, it.bounds) }
        } ?: continue
        subtitle.lookup(selected.start)?.let { return it }
    }
    return null
}

private fun distanceSquaredToRect(point: Offset, rect: Rect): Float {
    val dx = when {
        point.x < rect.left -> rect.left - point.x
        point.x > rect.right -> point.x - rect.right
        else -> 0f
    }
    val dy = when {
        point.y < rect.top -> rect.top - point.y
        point.y > rect.bottom -> point.y - rect.bottom
        else -> 0f
    }
    return dx * dx + dy * dy
}

@Serializable
internal data class NativeSubtitleEvent(
    val id: Int,
    val text: String,
    val start: Double,
    val end: Double,
    val spans: List<NativeSubtitleSpan>,
)

@Serializable
internal data class NativeSubtitleSpan(val start: Int, val end: Int, val x: Int, val y: Int, val w: Int, val h: Int) {
    fun rect(scaleX: Float, scaleY: Float) = Rect(x * scaleX, y * scaleY, (x.toFloat() + w) * scaleX, (y.toFloat() + h) * scaleY)
}

data class NativeSubtitleRectangle(val start: Int, val end: Int, val bounds: Rect)

internal fun List<NativeSubtitleRectangle>.isVertical(): Boolean = zipWithNext().count { (a, b) ->
    abs(a.bounds.center.y - b.bounds.center.y) > abs(a.bounds.center.x - b.bounds.center.x)
} > (size - 1) / 2

internal fun List<NativeSubtitleRectangle>.groupVisualLines(): List<Pair<Rect, List<NativeSubtitleRectangle>>> {
    if (isEmpty()) return emptyList()
    val vertical = isVertical()
    val lineRects = mutableListOf<Rect>()
    val lineGlyphs = mutableListOf<MutableList<NativeSubtitleRectangle>>()
    forEach { glyph ->
        val rect = glyph.bounds
        val line = lineRects.indexOfFirst {
            if (vertical) {
                minOf(it.right, rect.right) - maxOf(it.left, rect.left) >= minOf(it.width, rect.width) / 2f
            } else {
                minOf(it.bottom, rect.bottom) - maxOf(it.top, rect.top) >= minOf(it.height, rect.height) / 2f
            }
        }
        if (line < 0) {
            lineRects += rect
            lineGlyphs += mutableListOf(glyph)
        } else {
            val previous = lineRects[line]
            lineRects[line] = Rect(
                minOf(previous.left, rect.left),
                minOf(previous.top, rect.top),
                maxOf(previous.right, rect.right),
                maxOf(previous.bottom, rect.bottom),
            )
            lineGlyphs[line] += glyph
        }
    }
    return lineRects.indices.map { i -> lineRects[i] to lineGlyphs[i] }
}

/** Join selected glyph ink into one highlight per visual line, including rotated vertical text. */
internal fun List<NativeSubtitleRectangle>.mergedHighlightBounds(start: Int, end: Int): List<Rect> {
    return filter { it.start < end && it.end > start }
        .groupVisualLines()
        .map { (lineRect, _) -> lineRect }
}
