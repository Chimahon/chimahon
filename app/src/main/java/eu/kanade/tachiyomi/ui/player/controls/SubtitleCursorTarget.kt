package eu.kanade.tachiyomi.ui.player.controls

import android.view.View
import androidx.compose.ui.geometry.Rect
import eu.kanade.tachiyomi.ui.controller.CursorGlyph
import eu.kanade.tachiyomi.ui.controller.TextCursorTarget
import eu.kanade.tachiyomi.ui.controller.boundsInWindow
import eu.kanade.tachiyomi.ui.player.PlayerViewModel
import eu.kanade.tachiyomi.ui.reader.viewer.isLookupStartChar

/** The subtitles on screen. The secondary ones only when there are no others. */
internal class SubtitleCursorTarget(
    private val player: View,
    private val viewModel: PlayerViewModel,
    private val lookup: SubtitleLookup,
) : TextCursorTarget {
    override val page: Any? = null

    override val viewport get() = player.boundsInWindow()

    /** How much of the subtitle has been heard. */
    override val progress: Float
        get() {
            val events = subtitles().map { it.event }.ifEmpty { return 0f }
            val start = events.minOf { it.start }
            return ((viewModel.pos.value - start) / (events.maxOf { it.end } - start)).toFloat().coerceIn(0f, 1f)
        }

    override fun glyphs(): List<CursorGlyph> = subtitles().cursorGlyphs()

    override fun toWindow(rect: Rect) = rect.translate(viewport.topLeft)

    override fun lookup(glyph: CursorGlyph) {
        val (key, offset) = glyph.id as SubtitlePosition
        val subtitle = subtitles().firstOrNull { it.key == key } ?: return
        if (isLookupStartChar(subtitle.event.text[offset])) subtitle.lookup(offset)?.let { lookup.open(it) }
    }

    override fun turnPage(forward: Boolean) = viewModel.seekToAdjacentSubtitle(forward)

    private fun subtitles(): List<PlacedSubtitle> {
        if (!viewModel.subtitlesVisible.value) return emptyList()
        return NativeSubtitleGeometry.onScreen(player.width, player.height).firstOrNull { it.isNotEmpty() }.orEmpty()
    }
}

internal data class SubtitlePosition(val key: String, val offset: Int)

internal fun List<PlacedSubtitle>.cursorGlyphs(): List<CursorGlyph> =
    // Styled subtitles can be drawn in layers, each with the whole text.
    distinctBy { Triple(it.event.text, it.event.start, it.event.end) }.flatMapIndexed { block, subtitle ->
        val text = subtitle.event.text
        val vertical = subtitle.rectangles.isVertical()
        var end = 0
        subtitle.rectangles
            .groupVisualLines()
            .flatMap { (line, glyphs) -> glyphs.map { it.fill(line, vertical) } }
            .filterNot { text[it.start].isWhitespace() }
            .distinctBy { it.start }
            .sortedBy { it.start }
            .map {
                val startsRun = end == 0 || text.substring(end, maxOf(end, it.start)).any(Char::isWhitespace)
                end = it.end
                CursorGlyph(
                    id = SubtitlePosition(subtitle.key, it.start),
                    codePoint = text.codePointAt(it.start),
                    rect = it.bounds,
                    vertical = vertical,
                    block = block,
                    startsRun = startsRun,
                )
            }
    }

/**
 * mpv only measures the ink, so a full stop would be below the characters next to it. The outline around
 * the characters is not measured either.
 */
private fun NativeSubtitleRectangle.fill(line: Rect, vertical: Boolean) = copy(
    bounds = if (vertical) {
        Rect(line.left - line.width * OUTLINE, bounds.top, line.right + line.width * OUTLINE, bounds.bottom)
    } else {
        Rect(bounds.left, line.top - line.height * OUTLINE, bounds.right, line.bottom + line.height * OUTLINE)
    },
)

/** About how thick it is next to the size of the text. */
private const val OUTLINE = 0.1f
