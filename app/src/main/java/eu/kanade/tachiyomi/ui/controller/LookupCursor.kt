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

    /** How much of the page has been read, from 0 to 1. Null to work it out from the reading speed. */
    val progress: Float? get() = null

    /** The characters of the page in reading order, without spaces. */
    fun glyphs(): List<CursorGlyph>

    fun toWindow(rect: Rect): Rect

    /** Scrolls [rect] into view. */
    fun reveal(rect: Rect) = Unit

    /** Opens or updates the dictionary popup for the text at [glyph]. */
    fun lookup(glyph: CursorGlyph)

    /** False if [glyphs] is all the text there is. */
    val hasMorePages: Boolean get() = true

    /** Must lead to [LookupCursor.onTextChanged] once the new page is there. */
    fun turnPage(forward: Boolean)
}

/** The on-screen cursor: one per activity, over whichever [target] is showing. */
class LookupCursor(
    private val preferences: ControllerPreferences,
    private val scope: CoroutineScope,
    private val locale: () -> Locale,
    private val charsPerHour: () -> Int,
    private val target: () -> TextCursorTarget?,
) {
    private var glyphs by mutableStateOf(emptyList<CursorGlyph>())
    private var index by mutableIntStateOf(-1)
    private var frame by mutableIntStateOf(0)

    /** Split into words only when a word is needed, and once per page. */
    private var words: WordIndex? = null
    val visible get() = index in glyphs.indices

    /** The character it is on. */
    val glyph get() = glyphs.getOrNull(index)

    /** Visible, or waiting for text to show up on. */
    val active get() = visible || landing != null

    val timer = PageTimer()
    private var timedPage: Any? = null

    /**
     * Where to put the cursor when the text being turned to arrives, or null if it is not there yet.
     * Given where the cursor was, or null if another page took the place of that text.
     */
    private var landing: ((old: Int?) -> Int?)? = null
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
                goTo(words().before(index), forward = false, lookup = false) { old ->
                    words().before(old ?: glyphs.size) ?: if (old == null) 0 else null
                }
            }
            ControllerAction.WORD_NEXT -> if (visible) {
                goTo(words().after(index), forward = true, lookup = false) { old ->
                    if (old == null) 0 else words().after(old)
                }
            }
            ControllerAction.PARAGRAPH_PREV -> if (visible) {
                goTo(paragraphs().lastOrNull { it < index }, forward = false, lookup = false) { old ->
                    paragraphs().lastOrNull { it < (old ?: glyphs.size) }
                }
            }
            ControllerAction.PARAGRAPH_NEXT -> if (visible) {
                goTo(paragraphs().firstOrNull { it > index }, forward = true, lookup = false) { old ->
                    paragraphs().firstOrNull { it > (old ?: -1) }
                }
            }
            ControllerAction.PAGE_PREV, ControllerAction.PAGE_NEXT,
            ControllerAction.SUBTITLE_PREV, ControllerAction.SUBTITLE_NEXT,
            -> {
                if (!active) return false
                val forward = action == ControllerAction.PAGE_NEXT || action == ControllerAction.SUBTITLE_NEXT
                turnPage(forward, lookup = false) { old ->
                    if (old == null) 0 else onScreen().firstOrNull() ?: outOfView(forward)
                }
            }
            ControllerAction.LOOKUP_TOGGLE -> if (visible) target()?.lookup(glyphs[index])
            ControllerAction.CURSOR_HIDE -> hide()
            else -> return false
        }
        return true
    }

    /** Goes to the first character that [matches], if there is one. */
    fun moveTo(matches: (CursorGlyph) -> Boolean) {
        val next = glyphs.indexOfFirst(matches)
        if (next >= 0) goTo(next, forward = true, lookup = false) { null }
    }

    fun hide() {
        index = -1
        landing = null
        lookupJob?.cancel()
    }

    /** To be called when the reader itself turns a page without text, over which the cursor is waiting. */
    fun onPassingPage(forward: Boolean) {
        if (landing != null) landing = { beyond(it, forward) }
    }

    /**
     * To be called when another page or layout is showing.
     *
     * @param reveal bring the cursor back into view, unless the reader may have moved away from it on purpose
     */
    fun onTextChanged(reveal: Boolean = true) {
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
        val old = glyphs.indexOfFirst { it.id == id }.takeIf { it >= 0 }
        val landed = landing?.invoke(old)
        if (landed != null) landing = null
        index = landed ?: old ?: onScreen().firstOrNull() ?: 0
        if (reveal || landed != null) target?.reveal(glyphs[index].rect)
        if (landed != null && lookupAfterLanding) lookupSoon()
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

    /** The text box before or after the one with the cursor, in the window. */
    fun nextBox(forward: Boolean): Rect? {
        frame
        val target = target() ?: return null
        val block = glyph?.block ?: return null
        val next = if (forward) glyphs.firstOrNull { it.block > block } else glyphs.lastOrNull { it.block < block }
        return glyphs.filter { it.block == next?.block }.map { target.toWindow(it.rect) }.reduceOrNull { box, rect ->
            Rect(
                minOf(box.left, rect.left),
                minOf(box.top, rect.top),
                maxOf(box.right, rect.right),
                maxOf(box.bottom, rect.bottom),
            )
        }
    }

    /** The text runs top to bottom at the cursor. */
    val vertical get() = glyphs.getOrNull(index)?.vertical == true

    private fun load(target: TextCursorTarget?) {
        glyphs = target?.glyphs().orEmpty()
        words = null
    }

    private fun words() = words ?: WordIndex(glyphs, locale()).also { words = it }

    /** Where paragraphs or text boxes start. The top of a page counts, even in the middle of a paragraph. */
    private fun paragraphs() = glyphs.indices.filter {
        it == 0 || glyphs[it].startsParagraph || glyphs[it].block != glyphs[it - 1].block
    }

    private fun onScreen(): List<Int> {
        val target = target() ?: return emptyList()
        val viewport = target.viewport
        return glyphs.indices.filter { viewport.contains(target.toWindow(glyphs[it].rect).center) }
    }

    /** The nearest text further up or down, when there is none on screen. */
    private fun outOfView(forward: Boolean): Int? {
        val target = target() ?: return null
        val viewport = target.viewport
        fun place(index: Int) = target.toWindow(glyphs[index].rect)
        return if (forward) {
            glyphs.indices.firstOrNull { place(it).top >= viewport.bottom }
        } else {
            glyphs.indices.lastOrNull { place(it).bottom <= viewport.top }
        }
    }

    /** The character next to [old], or the nearest one of a new page. */
    private fun beyond(old: Int?, forward: Boolean): Int? = when {
        old == null -> if (forward) 0 else glyphs.lastIndex
        forward -> old + 1
        else -> old - 1
    }.takeIf { it in glyphs.indices }

    private fun show(): Boolean {
        load(target())
        val onScreen = onScreen()
        if (onScreen.isEmpty()) return false
        val start = when (preferences.cursorStart().get()) {
            CursorStart.FIRST_CHARACTER -> 0
            CursorStart.MIDDLE_CHARACTER -> onScreen.size / 2
            CursorStart.ESTIMATED -> {
                val speed = charsPerHour().takeIf { it > 0 } ?: preferences.fallbackCharsPerHour().get()
                val read = target()?.progress?.let { it * onScreen.size } ?: (speed * timer.elapsedMs / 3_600_000f)
                read.toInt()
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
        goTo(next, forward, lookup) { beyond(it, forward) }
    }

    private fun goTo(next: Int?, forward: Boolean, lookup: Boolean, landing: (old: Int?) -> Int?) {
        if (next == null) {
            if (target()?.hasMorePages == true && preferences.cursorTurnsPages().get()) {
                turnPage(forward, lookup, landing)
            }
            return
        }
        index = next
        this.landing = null
        target()?.reveal(glyphs[next].rect)
        if (lookup) lookupSoon()
    }

    private fun turnPage(forward: Boolean, lookup: Boolean, landing: (old: Int?) -> Int?) {
        this.landing = landing
        lookupAfterLanding = lookup
        target()?.turnPage(forward)
    }

    /** Looks up at once for a single step, but only where it stops while the button is held. */
    private fun lookupSoon() {
        if (!preferences.lookupWhileMoving().get()) return
        val time = SystemClock.uptimeMillis()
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
class PageTimer {
    private var counted = 0L
    private var since: Long? = null
    private val now get() = SystemClock.uptimeMillis()

    val elapsedMs get() = counted + (since?.let { now - it } ?: 0)

    fun resume() {
        since = since ?: now
    }

    fun pause() {
        counted = elapsedMs
        since = null
    }

    fun restart() {
        counted = 0
        since = since?.let { now }
    }
}
