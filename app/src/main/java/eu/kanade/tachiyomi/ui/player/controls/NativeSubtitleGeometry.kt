package eu.kanade.tachiyomi.ui.player.controls

import androidx.compose.ui.geometry.Rect
import eu.kanade.tachiyomi.ui.controller.CursorGlyph
import eu.kanade.tachiyomi.ui.controller.CursorRect
import eu.kanade.tachiyomi.ui.controller.FlowGlyph
import eu.kanade.tachiyomi.ui.controller.buildFlowLines
import eu.kanade.tachiyomi.ui.reader.viewer.extractOcrLookupString
import eu.kanade.tachiyomi.ui.reader.viewer.isLookupStartChar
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
    fun lookupAt(x: Float, y: Float, width: Int, height: Int, track: String): SubtitleLookupRequest? {
        if (!isUsable(width, height)) return null
        val scaleX = width.toFloat() / w
        val scaleY = height.toFloat() / h
        for (event in events.asReversed()) {
            if (!event.isTimed) continue
            val spans = event.validSpans()
            val selected = spans.filter { it.rect(scaleX, scaleY).contains(androidx.compose.ui.geometry.Offset(x, y)) }
                .minByOrNull { it.w.toLong() * it.h } ?: continue
            return buildRequest(event, spans, selected.start, scaleX, scaleY, track) ?: continue
        }
        return null
    }

    /** Lookup at UTF-16 [offset] of event [eventId] that started at [eventStart] (controller cursor). */
    fun lookupAtOffset(
        eventId: Int,
        eventStart: Double,
        offset: Int,
        width: Int,
        height: Int,
        track: String,
    ): SubtitleLookupRequest? {
        if (!isUsable(width, height)) return null
        val event = events.firstOrNull { it.id == eventId && it.start == eventStart && it.isTimed } ?: return null
        return buildRequest(event, event.validSpans(), offset, width.toFloat() / w, height.toFloat() / h, track)
    }

    /**
     * Visible glyphs as visual lines (columns for vertical subtitles) in reading order, for the
     * controller lookup cursor. Rectangles use the same space as [lookupAt]'s coordinates.
     */
    fun cursorLines(width: Int, height: Int): List<SubtitleCursorLine> {
        if (!isUsable(width, height)) return emptyList()
        val scaleX = width.toFloat() / w
        val scaleY = height.toFloat() / h
        val result = mutableListOf<SubtitleCursorLine>()
        for (event in events) {
            if (!event.isTimed) continue
            val spans = event.validSpans().sortedBy { it.start }
            if (spans.isEmpty()) continue
            val rects = spans.map { it.rect(scaleX, scaleY) }
            val vertical = rects.size > 1 && rects.zipWithNext().count { (a, b) ->
                abs(a.center.y - b.center.y) > abs(a.center.x - b.center.x)
            } > (rects.size - 1) / 2
            val flows = spans.mapIndexed { i, span ->
                val first = event.text[span.start]
                FlowGlyph(
                    glyph = CursorGlyph(
                        text = event.text.substring(span.start, span.end),
                        rect = CursorRect(rects[i].left, rects[i].top, rects[i].right, rects[i].bottom),
                        lookupable = !first.isWhitespace() && isLookupStartChar(first),
                    ),
                    vertical = vertical,
                    group = event.id,
                )
            }
            var consumed = 0
            buildFlowLines(flows).forEachIndexed { lineIndex, line ->
                val offsets = spans.subList(consumed, consumed + line.glyphs.size).map { it.start }
                consumed += line.glyphs.size
                result += SubtitleCursorLine(event.id, event.start, event.end, lineIndex, line.vertical, line.glyphs, offsets)
            }
        }
        return result
    }

    private fun isUsable(width: Int, height: Int) = version == 1 && w > 0 && h > 0 && width > 0 && height > 0

    private fun buildRequest(
        event: NativeSubtitleEvent,
        spans: List<NativeSubtitleSpan>,
        offset: Int,
        scaleX: Float,
        scaleY: Float,
        track: String,
    ): SubtitleLookupRequest? {
        if (spans.isEmpty() || offset !in event.text.indices) return null
        if (!isLookupStartChar(event.text[offset])) return null
        val lookup = extractOcrLookupString(event.text, offset).take(80).trim()
        if (lookup.isBlank()) return null
        val rectangles = spans.map { NativeSubtitleRectangle(it.start, it.end, it.rect(scaleX, scaleY)) }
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
            nativeCueKey = "$track:${event.id}:${event.start}:${event.end}",
            nativeRectangles = rectangles,
        )
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(value: String?): NativeSubtitleGeometry? = value?.takeIf { it.isNotBlank() }?.let {
            runCatching { json.decodeFromString<NativeSubtitleGeometry>(it) }.getOrNull()
        }
    }
}

@Serializable
internal data class NativeSubtitleEvent(
    val id: Int,
    val text: String,
    val start: Double,
    val end: Double,
    val spans: List<NativeSubtitleSpan>,
) {
    val isTimed: Boolean get() = start.isFinite() && end.isFinite() && end > start

    fun validSpans(): List<NativeSubtitleSpan> = spans.filter {
        it.start >= 0 && it.end in (it.start + 1)..text.length && it.w > 0 && it.h > 0
    }
}

/** One visual subtitle line for the controller cursor; [offsets] are UTF-16 starts per glyph. */
internal class SubtitleCursorLine(
    val eventId: Int,
    val eventStart: Double,
    val eventEnd: Double,
    val lineIndex: Int,
    val vertical: Boolean,
    val glyphs: List<CursorGlyph>,
    val offsets: List<Int>,
)

@Serializable
internal data class NativeSubtitleSpan(val start: Int, val end: Int, val x: Int, val y: Int, val w: Int, val h: Int) {
    fun rect(scaleX: Float, scaleY: Float) = Rect(x * scaleX, y * scaleY, (x.toFloat() + w) * scaleX, (y.toFloat() + h) * scaleY)
}

data class NativeSubtitleRectangle(val start: Int, val end: Int, val bounds: Rect)

/** Join selected glyph ink into one highlight per visual line, including rotated vertical text. */
internal fun List<NativeSubtitleRectangle>.mergedHighlightBounds(start: Int, end: Int): List<Rect> {
    val vertical = zipWithNext().count { (a, b) ->
        abs(a.bounds.center.y - b.bounds.center.y) > abs(a.bounds.center.x - b.bounds.center.x)
    } > (size - 1) / 2
    val lines = mutableListOf<Rect>()
    filter { it.start < end && it.end > start }.forEach { glyph ->
        val rect = glyph.bounds
        val line = lines.indexOfFirst {
            if (vertical) {
                minOf(it.right, rect.right) - maxOf(it.left, rect.left) >= minOf(it.width, rect.width) / 2
            } else {
                minOf(it.bottom, rect.bottom) - maxOf(it.top, rect.top) >= minOf(it.height, rect.height) / 2
            }
        }
        if (line < 0) {
            lines += rect
        } else {
            val previous = lines[line]
            lines[line] = Rect(
                minOf(previous.left, rect.left), minOf(previous.top, rect.top),
                maxOf(previous.right, rect.right), maxOf(previous.bottom, rect.bottom),
            )
        }
    }
    return lines
}
