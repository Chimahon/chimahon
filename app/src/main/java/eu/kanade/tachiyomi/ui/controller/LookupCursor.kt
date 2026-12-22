package eu.kanade.tachiyomi.ui.controller

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/** A surface whose text the cursor can walk through. */
interface TextCursorTarget {
    /** Identifies the page, to know how long it has been read. */
    val page: Any?

    /** The visible part of the surface, in the window. */
    val viewport: Rect

    /** The characters of the page in reading order, without spaces. */
    fun glyphs(): List<CursorGlyph>

    fun toWindow(rect: Rect): Rect

    /** Scrolls [rect] into view. */
    fun reveal(rect: Rect) = Unit

    /** Opens or updates the dictionary popup for the text at [glyph]. */
    fun lookup(glyph: CursorGlyph)

    /** Must lead to [LookupCursor.onTextChanged] once the new page is there. */
    fun turnPage(forward: Boolean)
}

/** The on-screen cursor: one per activity, over whichever [target] is showing. */
class LookupCursor(
    private val preferences: ControllerPreferences,
    private val scope: CoroutineScope,
    private val locale: () -> Locale,
    private val charsPerHour: () -> Int,
    private val now: () -> Long = SystemClock::uptimeMillis,
    private val target: () -> TextCursorTarget?,
) {
    private var glyphs by mutableStateOf(emptyList<CursorGlyph>())
    private var index by mutableIntStateOf(-1)
    private var frame by mutableIntStateOf(0)

    /** Split into words only when a word is needed, and once per page. */
    private var words: WordIndex? = null
    val visible get() = index in glyphs.indices

    val timer = PageTimer(now)
    private var timedPage: Any? = null

    /** Where to put the cursor when the page being turned to arrives. */
    private var landing: (() -> Int)? = null
    private var lookupAfterLanding = false
    private var lookupJob: Job? = null
    private var movedAt = 0L

    /** Returns false for actions that are not the cursor's, or that need text when there is none. */
    fun perform(action: ControllerAction, direction: Direction?): Boolean {
        when (action) {
            ControllerAction.CURSOR_SHOW, ControllerAction.CURSOR_SHOW_OR_PAGE_TURN -> return show()
            ControllerAction.CURSOR_MOVE -> move(direction ?: return false, lookup = false)
            ControllerAction.CURSOR_MOVE_AND_RELOOKUP -> move(direction ?: return false, lookup = true)
            ControllerAction.WORD_PREV -> if (visible) {
                goTo(words().before(index), forward = false, lookup = false) { words().before(glyphs.size) ?: 0 }
            }
            ControllerAction.WORD_NEXT -> if (visible) {
                goTo(words().after(index), forward = true, lookup = false) { 0 }
            }
            ControllerAction.PAGE_PREV_FOLLOW -> turnPage(forward = false, lookup = false) { 0 }
            ControllerAction.PAGE_NEXT_FOLLOW -> turnPage(forward = true, lookup = false) { 0 }
            ControllerAction.LOOKUP_TOGGLE -> if (visible) target()?.lookup(glyphs[index])
            ControllerAction.CURSOR_HIDE -> hide()
            else -> return false
        }
        return true
    }

    fun hide() {
        index = -1
        landing = null
        lookupJob?.cancel()
    }

    /** To be called when the reader itself turns a page without text, over which the cursor is waiting. */
    fun onPassingPage(forward: Boolean) {
        if (landing != null) landing = { if (forward) 0 else glyphs.lastIndex }
    }

    /** To be called when another page or layout is showing. */
    fun onTextChanged() {
        val target = target()
        timePage(target)
        if (!visible && landing == null) return
        val id = glyphs.getOrNull(index)?.id
        load(target)
        if (glyphs.isEmpty()) {
            // A page without text: wait for the next one.
            index = -1
            landing = landing ?: { 0 }
            return
        }
        val land = landing
        landing = null
        index = land?.invoke() ?: glyphs.indexOfFirst { it.id == id }.coerceAtLeast(0)
        target?.reveal(glyphs[index].rect)
        if (land != null && lookupAfterLanding) lookupSoon()
    }

    /** To be called when the same text is somewhere else on screen. */
    fun onScrolled() {
        timePage(target())
        if (visible) frame++
    }

    private fun timePage(target: TextCursorTarget?) {
        if (target?.page == timedPage) return
        timedPage = target?.page
        timer.restart()
    }

    /** What to highlight, in the window. Reading it in a draw block keeps the drawing up to date. */
    fun rects(wholeWord: Boolean): List<Rect> {
        frame
        val target = target()
        if (!visible || target == null) return emptyList()
        val range = if (wholeWord) words().around(index) else index..index
        return glyphs.slice(range).lineRects().map(target::toWindow)
    }

    /** The text runs top to bottom at the cursor. */
    val vertical get() = glyphs.getOrNull(index)?.vertical == true

    private fun load(target: TextCursorTarget?) {
        glyphs = target?.glyphs().orEmpty()
        words = null
    }

    private fun words() = words ?: WordIndex(glyphs, locale()).also { words = it }

    private fun show(): Boolean {
        val target = target() ?: return false
        load(target)
        val viewport = target.viewport
        val onScreen = glyphs.indices.filter { viewport.contains(target.toWindow(glyphs[it].rect).center) }
        if (onScreen.isEmpty()) return false
        val start = when (preferences.cursorStart().get()) {
            CursorStart.FIRST_CHARACTER -> 0
            CursorStart.MIDDLE_CHARACTER -> onScreen.size / 2
            CursorStart.ESTIMATED -> {
                val speed = charsPerHour().takeIf { it > 0 } ?: preferences.fallbackCharsPerHour().get()
                (speed * timer.elapsedMs / 3_600_000).toInt()
            }
        }
        landing = null
        index = onScreen[start.coerceIn(onScreen.indices)]
        return true
    }

    private fun move(direction: Direction, lookup: Boolean) {
        if (!visible) {
            show()
            return
        }
        val forward = glyphs[index].isForward(direction)
        val next = glyphs.step(index, direction)
        if (next == null && !glyphs.isPageEdge(index, forward)) return
        goTo(next, forward, lookup) { if (forward) 0 else glyphs.lastIndex }
    }

    private fun goTo(next: Int?, forward: Boolean, lookup: Boolean, landing: () -> Int) {
        if (next == null) {
            if (preferences.cursorTurnsPages().get()) turnPage(forward, lookup, landing)
            return
        }
        index = next
        this.landing = null
        target()?.reveal(glyphs[next].rect)
        if (lookup) lookupSoon()
    }

    private fun turnPage(forward: Boolean, lookup: Boolean, landing: () -> Int) {
        this.landing = landing
        lookupAfterLanding = lookup
        target()?.turnPage(forward)
    }

    /** Looks up at once for a single step, but only where it stops while the button is held. */
    private fun lookupSoon() {
        if (!preferences.lookupWhileMoving().get()) return
        val time = now()
        val held = time - movedAt < LOOKUP_DELAY_MS
        movedAt = time
        lookupJob?.cancel()
        lookupJob = scope.launch {
            if (held) delay(LOOKUP_DELAY_MS)
            glyphs.getOrNull(index)?.let { target()?.lookup(it) }
        }
    }

    private companion object {
        const val LOOKUP_DELAY_MS = 150L
    }
}

/** How long the current page has been read, not counting the time menus or popups were open. */
class PageTimer(private val now: () -> Long) {
    private var counted = 0L
    private var since: Long? = null

    val elapsedMs get() = counted + (since?.let { now() - it } ?: 0)

    fun resume() {
        since = since ?: now()
    }

    fun pause() {
        counted = elapsedMs
        since = null
    }

    fun restart() {
        counted = 0
        since = since?.let { now() }
    }
}
