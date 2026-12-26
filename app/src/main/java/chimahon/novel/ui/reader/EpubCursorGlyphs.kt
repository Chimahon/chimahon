package chimahon.novel.ui.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import chimahon.nativeepub.NativeEpub
import chimahon.renderer.NativeCharacter
import eu.kanade.tachiyomi.ui.controller.CursorGlyph

// What NativeEpub.glyphs marks characters with. Everything else starts a run.
private const val CONTINUES = 0
private const val STARTS_PARAGRAPH = 2

/**
 * The characters of a [page] in the chapter at [spine], without spaces.
 *
 * @param scrollLength how long the page is, if the chapter scrolls. A line across the edge is on both pages
 * then, and only counts for the one with its center
 */
internal fun epubCursorGlyphs(
    document: Long,
    spine: Int,
    page: Int,
    vertical: Boolean,
    scrollLength: Int?,
): List<CursorGlyph> {
    var afterSpace = false
    var startsParagraph = false
    return NativeCharacter.read(NativeEpub.glyphs(document, page)).mapNotNull { character ->
        // Often on the space that indents the paragraph.
        if (character.mark == STARTS_PARAGRAPH) startsParagraph = true
        if (Character.isWhitespace(character.codePoint)) {
            afterSpace = true
            return@mapNotNull null
        }
        CursorGlyph(
            id = spine to character.offset,
            codePoint = character.codePoint,
            rect = Rect(Offset(character.x, character.y), Size(character.width, character.height)),
            vertical = vertical,
            startsRun = afterSpace || character.mark != CONTINUES,
            startsParagraph = startsParagraph,
        ).also {
            afterSpace = false
            startsParagraph = false
        }
    }.filter {
        val center = it.rect.center
        scrollLength == null || (if (vertical) center.x else center.y) in 0f..<scrollLength.toFloat()
    }
}
