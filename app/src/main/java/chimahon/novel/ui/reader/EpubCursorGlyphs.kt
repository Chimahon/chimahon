package chimahon.novel.ui.reader

import android.view.ViewGroup
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.core.view.children
import chimahon.nativeepub.NativeEpub
import chimahon.renderer.NativeCharacter
import eu.kanade.tachiyomi.ui.controller.ControllerPreferences
import eu.kanade.tachiyomi.ui.controller.CursorGlyph
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// What NativeEpub.glyphs marks characters with. Everything else starts a run.
private const val CONTINUES = 0
private const val STARTS_PARAGRAPH = 2

/** The characters of a [page] in the chapter at [spine], without spaces. */
internal fun epubCursorGlyphs(document: Long, spine: Int, page: Int, vertical: Boolean): List<CursorGlyph> {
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
    }
}

/** The first D-pad press after a touch would focus a scroll view, which jumps to its start. */
internal fun ViewGroup.leaveDpadToController() {
    if (Injekt.get<ControllerPreferences>().enabled().get()) children.forEach { it.isFocusable = false }
}
