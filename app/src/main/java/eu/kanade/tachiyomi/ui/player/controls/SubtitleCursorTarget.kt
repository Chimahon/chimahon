package eu.kanade.tachiyomi.ui.player.controls

import android.view.View
import androidx.compose.ui.geometry.Rect
import eu.kanade.tachiyomi.ui.controller.CursorGlyph
import eu.kanade.tachiyomi.ui.controller.TextCursorTarget
import eu.kanade.tachiyomi.ui.controller.boundsInWindow
import eu.kanade.tachiyomi.ui.player.PlayerViewModel
import eu.kanade.tachiyomi.ui.reader.viewer.isLookupStartChar
import `is`.xyz.mpv.MPVLib

/** Where mpv tells what it last drew, for the subtitles and the secondary ones. */
internal val subtitleGeometryProperties = listOf("sub-text-geometry", "secondary-sub-text-geometry")

/** The subtitles on screen. The secondary ones only when there are no others. */
internal class SubtitleCursorTarget(
    private val player: View,
    private val viewModel: PlayerViewModel,
    private val open: (SubtitleLookupRequest) -> Unit,
) : TextCursorTarget {

    /** One subtitle by itself, as another one could be drawn over it. */
    private inner class Subtitle(val property: String, val geometry: NativeSubtitleGeometry) {
        val event = geometry.events.single()
        val key = "$property:${event.id}:${event.start}:${event.end}"
        val characters =
            geometry.spansForEvent(event, player.width.toFloat() / geometry.w, player.height.toFloat() / geometry.h)
    }

    private data class Position(val subtitle: String, val offset: Int)

    override val page: Any? = null

    override val viewport get() = player.boundsInWindow()

    /** How much of the subtitle has been heard. */
    override val progress: Float
        get() {
            val events = subtitles().map { it.event }.ifEmpty { return 0f }
            val start = events.minOf { it.start }
            return ((viewModel.pos.value - start) / (events.maxOf { it.end } - start)).toFloat().coerceIn(0f, 1f)
        }

    override fun glyphs(): List<CursorGlyph> = subtitles()
        // Styled subtitles can be drawn in layers, each with the whole text.
        .distinctBy { Triple(it.event.text, it.event.start, it.event.end) }
        .flatMapIndexed(::glyphs)

    override fun toWindow(rect: Rect) = rect.translate(viewport.topLeft)

    override fun lookup(glyph: CursorGlyph) {
        val (key, offset) = glyph.id as Position
        val subtitle = subtitles().firstOrNull { it.key == key } ?: return
        if (!isLookupStartChar(subtitle.event.text[offset])) return
        val at = subtitle.characters.first { it.start == offset }.bounds.center
        subtitle.geometry.lookupAt(at.x, at.y, player.width, player.height, subtitle.property)?.let(open)
    }

    override fun turnPage(forward: Boolean) = viewModel.seekToAdjacentSubtitle(forward)

    private fun subtitles(): List<Subtitle> {
        if (!viewModel.subtitlesVisible.value) return emptyList()
        return subtitleGeometryProperties.firstNotNullOfOrNull { property ->
            val geometry = NativeSubtitleGeometry.parse(MPVLib.getPropertyString(property))
            geometry?.events.orEmpty()
                .map { Subtitle(property, geometry!!.copy(events = listOf(it))) }
                .filter { it.characters.isNotEmpty() }
                .ifEmpty { null }
        }.orEmpty()
    }

    private fun glyphs(block: Int, subtitle: Subtitle): List<CursorGlyph> {
        val text = subtitle.event.text
        val vertical = subtitle.characters.isVertical()
        val lines = subtitle.characters.mergedHighlightBounds(0, text.length)
        var end = 0
        return subtitle.characters
            .filterNot { text[it.start].isWhitespace() }
            .distinctBy { it.start }
            .sortedBy { it.start }
            .map { character ->
                val startsRun = end == 0 || text.substring(end, maxOf(end, character.start)).any(Char::isWhitespace)
                end = character.end
                CursorGlyph(
                    id = Position(subtitle.key, character.start),
                    codePoint = text.codePointAt(character.start),
                    rect = character.bounds.fill(lines.first { it.contains(character.bounds.center) }, vertical),
                    vertical = vertical,
                    block = block,
                    startsRun = startsRun,
                )
            }
    }
}

/**
 * mpv only measures the ink, so a full stop would be below the characters next to it. The outline around
 * the characters is not measured either.
 */
private fun Rect.fill(line: Rect, vertical: Boolean) = if (vertical) {
    Rect(line.left - line.width * OUTLINE, top, line.right + line.width * OUTLINE, bottom)
} else {
    Rect(left, line.top - line.height * OUTLINE, right, line.bottom + line.height * OUTLINE)
}

/** About how thick it is next to the size of the text. */
private const val OUTLINE = 0.1f
