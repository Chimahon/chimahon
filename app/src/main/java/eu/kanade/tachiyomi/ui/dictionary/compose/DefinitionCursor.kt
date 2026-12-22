package eu.kanade.tachiyomi.ui.dictionary.compose

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.toSize
import eu.kanade.tachiyomi.ui.controller.ControllerAction
import eu.kanade.tachiyomi.ui.controller.ControllerPreferences
import eu.kanade.tachiyomi.ui.controller.CursorGlyph
import eu.kanade.tachiyomi.ui.controller.Direction
import eu.kanade.tachiyomi.ui.controller.LookupCursor
import eu.kanade.tachiyomi.ui.controller.LookupCursorOverlay
import eu.kanade.tachiyomi.ui.controller.Situation
import eu.kanade.tachiyomi.ui.controller.TextCursorTarget
import eu.kanade.tachiyomi.ui.controller.WordFinder
import kotlinx.coroutines.CoroutineScope
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.math.abs

/** The cursor inside the entries of a popup, and the selection made with it. */
internal class DefinitionCursor(
    private val preferences: ControllerPreferences,
    scope: CoroutineScope,
    wordFinder: () -> WordFinder,
    private val list: LazyListState,
    private val cards: () -> List<NativeTermCard>,
) : TextCursorTarget {

    /** One character: the [index]th, from [start] to [end], in one of the texts of an entry. */
    private data class Place(val entry: Int, val surface: Int, val index: Int, val start: Int, val end: Int)

    val cursor = LookupCursor(preferences, scope, wordFinder, charsPerHour = { 0 }) { this }

    /** Where the content of the list starts in the window. */
    var origin by mutableStateOf(Offset.Zero)

    /** By entry, for the ones that have been on screen. */
    val views = HashMap<Int, NativeGlossaryView>()
    private val documents = HashMap<Int, NativeGlossaryDocument>()

    /** Where each entry starts, if the first one starts at 0. */
    private var tops = listOf(0f)

    /** Where the selection started. */
    private var anchor by mutableStateOf<Place?>(null)
    private val place get() = cursor.glyph?.id as Place?

    /** The entry the cursor is in. */
    val entry get() = place?.entry

    val situation
        get() = when {
            !cursor.visible -> Situation.DICTIONARY_POPUP
            anchor != null -> Situation.DEFINITION_SELECTION
            else -> Situation.DEFINITION_CURSOR
        }

    fun perform(action: ControllerAction, direction: Direction?): Boolean {
        when (action) {
            ControllerAction.DEF_CURSOR_ENTER -> {
                cursor.perform(ControllerAction.CURSOR_SHOW, null)
                // On screen, or further down if there is only a long headword on it.
                goToDefinition { toWindow(it.rect).center.y >= viewport.top }
            }
            ControllerAction.DEF_CURSOR_MOVE, ControllerAction.DEF_SELECTION_EXTEND ->
                cursor.perform(ControllerAction.CURSOR_MOVE, direction)
            ControllerAction.DEF_WORD_PREV -> cursor.perform(ControllerAction.WORD_PREV, null)
            ControllerAction.DEF_WORD_NEXT -> cursor.perform(ControllerAction.WORD_NEXT, null)
            ControllerAction.DEF_LOOKUP_RECURSIVE -> cursor.perform(ControllerAction.LOOKUP_TOGGLE, null)
            ControllerAction.DEF_CURSOR_EXIT -> {
                cancelSelection()
                cursor.hide()
            }
            ControllerAction.DEF_SELECTION_TOGGLE -> if (anchor == null) select(from = place) else cancelSelection()
            ControllerAction.DEF_SELECTION_CANCEL -> cancelSelection()
            else -> return false
        }
        val from = anchor
        val to = place
        if (from != null && to != null) {
            views[from.entry]?.select(from.surface, minOf(from.start, to.start), maxOf(from.end, to.end))
        }
        return true
    }

    /** While selecting, the cursor stays within the text it started in. */
    private fun select(from: Place?) {
        anchor = from
        cursor.onTextChanged(reveal = false)
    }

    fun cancelSelection() {
        views[anchor?.entry ?: return]?.clearSelection()
        select(from = null)
    }

    fun document(entry: Int): NativeGlossaryDocument? = documents[entry] ?: cards().getOrNull(entry)?.initial

    /** To be called when [entry] is shown, folded or unfolded. */
    fun onShown(entry: Int, document: NativeGlossaryDocument) {
        val old = document(entry)
        documents[entry] = document
        if (document !== old) cursor.onTextChanged(reveal = false)
    }

    /** Takes the cursor along to another entry. */
    fun follow(entry: Int) {
        if (!cursor.visible) return
        cancelSelection()
        cursor.moveTo { (it.id as Place).entry == entry }
        goToDefinition { (it.id as Place).entry == entry }
    }

    /** Goes to the start of the first definition that [matches], after tags such as "noun". */
    private fun goToDefinition(matches: (CursorGlyph) -> Boolean) {
        val tags = HashMap<List<StructuredNode>, Int>()
        cursor.moveTo {
            val place = it.id as Place
            val definition = document(place.entry)?.definitions?.get(place.surface)
            definition != null && matches(it) &&
                place.index >= tags.getOrPut(definition) { tagLength(nativeCoreRaw(definition)) }
        }
    }

    /** Takes the cursor along after scrolling away from it. */
    fun followScroll() {
        if (anchor == null && cursor.glyph?.let(::isOnScreen) == false) cursor.moveTo(::isOnScreen)
    }

    private fun isOnScreen(glyph: CursorGlyph) = viewport.contains(toWindow(glyph.rect).center)

    override val page get() = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset

    /** Without any definition, it starts at the top. */
    override val progress get() = 0f

    override val viewport get() = Rect(origin, list.layoutInfo.viewportSize.toSize())

    override val hasMorePages get() = false

    override fun glyphs(): List<CursorGlyph> {
        val shown = cards().indices.mapNotNull(::document)
        tops = shown.runningFold(0f) { top, document -> top + document.height }
        val selecting = anchor
        return shown.flatMapIndexed { entry, document ->
            if (selecting != null && selecting.entry != entry) return@flatMapIndexed emptyList()
            val characters = document.characters.filter {
                !isSpace(it.codePoint) && (selecting == null || selecting.surface == it.surface)
            }
            var first = 0
            characters.mapIndexed { index, character ->
                val before = characters.getOrNull(index - 1)
                if (before?.surface != character.surface) first = index
                CursorGlyph(
                    id = Place(entry, character.surface, index - first, character.offset, character.end),
                    codePoint = character.codePoint,
                    rect = character.bounds.run { Rect(left, tops[entry] + top, right, tops[entry] + bottom) },
                    vertical = false,
                    block = entry,
                    startsRun = before?.surface != character.surface || before.run != character.run ||
                        before.end != character.offset,
                )
            }
        }
    }

    override fun toWindow(rect: Rect): Rect {
        val layout = list.layoutInfo
        val entry = tops.indexOfLast { it <= rect.top }
        val shown = layout.visibleItemsInfo.minByOrNull { abs(it.index - entry) } ?: return rect
        return rect.translate(origin.x, origin.y + shown.offset - layout.viewportStartOffset - tops[shown.index])
    }

    override fun reveal(rect: Rect) {
        val place = toWindow(rect)
        if (place.top < viewport.top) {
            list.dispatchRawDelta(place.top - viewport.top)
        } else if (place.bottom > viewport.bottom) {
            list.dispatchRawDelta(place.bottom - viewport.bottom)
        }
    }

    override fun lookup(glyph: CursorGlyph) {
        val entry = (glyph.id as Place).entry
        val center = glyph.rect.center
        views[entry]?.activate(center.x, center.y - tops[entry])
    }

    override fun turnPage(forward: Boolean) = Unit

    /** To be placed over the list. */
    @Composable
    fun Overlay() {
        val cards = cards()
        LaunchedEffect(cards) { cursor.onTextChanged(reveal = false) }
        LaunchedEffect(this) { snapshotFlow { page }.collect { cursor.onScrolled() } }
        LookupCursorOverlay(cursor, preferences, reading = false)
    }
}

private fun isSpace(codePoint: Int) = Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)

/** How many characters of a definition are in tags before its meaning. */
private fun tagLength(definition: String): Int {
    var length = 0

    /** False once the meaning has started. */
    fun skip(node: Any?, inTag: Boolean): Boolean = when (node) {
        is JSONArray -> (0 until node.length()).all { skip(node.opt(it), inTag) }
        is JSONObject -> {
            val classes = node.optJSONObject("data")?.optString("class").orEmpty().split(' ')
            skip(node.opt("content"), inTag || "tag" in classes)
        }
        is String -> {
            val characters = node.codePoints().filter { !isSpace(it) }.count().toInt()
            if (inTag) length += characters
            inTag || characters == 0
        }
        else -> true
    }
    skip(runCatching { JSONTokener(definition).nextValue() }.getOrDefault(definition), inTag = false)
    return length
}
