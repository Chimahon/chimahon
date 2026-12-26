package eu.kanade.tachiyomi.ui.controller

import android.os.SystemClock
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.hours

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
    private val scope: CoroutineScope,
    private val wordFinder: () -> WordFinder,
    private val charsPerHour: () -> Int = { 0 },
    val preferences: ControllerPreferences = Injekt.get(),
    private val target: () -> TextCursorTarget?,
) {
    private var glyphs by mutableStateOf(emptyList<CursorGlyph>())
    private var index by mutableIntStateOf(-1)
    private var frame by mutableIntStateOf(0)

    /** Split into words only as far as they are needed, and once per page. */
    private var words: WordIndex? = null

    /** Derived, so that a step of the cursor only draws it again, without composing it. */
    val visible by derivedStateOf { index in glyphs.indices }

    /** The character it is on. */
    val glyph get() = glyphs.getOrNull(index)

    /** The text runs top to bottom at the cursor. */
    val vertical get() = glyph?.vertical == true

    /** Visible, or waiting for text to show up on. */
    val active get() = visible || landing != null

    val timer = PageTimer()
    private var timedPage: Any? = null

    /** Set while waiting for the text that is being turned to. */
    private var landing: Landing? = null
    private var lookupJob: Job? = null
    private var movedAt = 0L

    /**
     * @param lookup look up the word there too
     * @param place where to put the cursor, or null if the text is not there yet. Given where the cursor was,
     * or null if another page took the place of that text
     */
    private class Landing(val lookup: Boolean = false, val place: (old: Int?) -> Int?)

    /** Returns false for actions that are not the cursor's, or that need text when there is none. */
    fun perform(action: ControllerAction, direction: Direction?): Boolean {
        when (action) {
            ControllerAction.CURSOR_SHOW, ControllerAction.CURSOR_SHOW_OR_PAGE_TURN -> return show()
            ControllerAction.CURSOR_MOVE -> move(direction ?: return false, lookup = false)
            ControllerAction.CURSOR_MOVE_AND_RELOOKUP -> move(direction ?: return false, lookup = true)
            ControllerAction.WORD_PREV -> jump(forward = false) { words().before(it) }
            ControllerAction.WORD_NEXT -> jump(forward = true) { words().after(it) }
            ControllerAction.PARAGRAPH_PREV -> jump(forward = false) { from -> paragraphs().lastOrNull { it < from } }
            ControllerAction.PARAGRAPH_NEXT -> jump(forward = true) { from -> paragraphs().firstOrNull { it > from } }
            ControllerAction.PAGE_PREV, ControllerAction.PAGE_NEXT,
            ControllerAction.SUBTITLE_PREV, ControllerAction.SUBTITLE_NEXT,
            -> {
                if (!active) return false
                val forward = action == ControllerAction.PAGE_NEXT || action == ControllerAction.SUBTITLE_NEXT
                val landing = Landing { old ->
                    if (old == null) 0 else onScreen().firstOrNull() ?: outOfView(forward)
                }
                turnPage(forward, landing)
            }
            ControllerAction.LOOKUP_TOGGLE -> glyph?.let { target()?.lookup(it) }
            ControllerAction.CURSOR_HIDE -> hide()
            else -> return false
        }
        return true
    }

    /** Goes to the first character that [matches], if there is one. */
    fun moveTo(matches: (CursorGlyph) -> Boolean) {
        val next = glyphs.indexOfFirst(matches)
        if (next >= 0) goTo(next)
    }

    fun hide() {
        index = -1
        landing = null
        cancelLookup()
    }

    /** To be called when the user closes the popup, which a lookup on its way would open again. */
    fun cancelLookup() {
        lookupJob?.cancel()
        // A pending page turn can still land after the popup was closed.
        val pending = landing ?: return
        if (pending.lookup) landing = Landing(place = pending.place)
    }

    /** To be called when the reader itself turns a page without text, over which the cursor is waiting. */
    fun onPassingPage(forward: Boolean) {
        landing = landing?.let { Landing(it.lookup) { old -> beyond(old, forward) } }
    }

    /**
     * To be called when another page or layout is showing.
     *
     * @param reveal bring the cursor back into view, unless the reader may have moved away from it on purpose
     */
    fun onTextChanged(reveal: Boolean = true) {
        val target = target()
        timePage(target)
        if (!active) return
        val id = glyph?.id
        load(target)
        if (glyphs.isEmpty()) {
            // A page without text: wait for the next one.
            index = -1
            landing = landing ?: Landing { 0 }
            return
        }
        val old = glyphs.indexOfFirst { it.id == id }.takeIf { it >= 0 }
        val waiting = landing
        val landed = waiting?.place?.invoke(old)
        if (landed != null) return goTo(landed, waiting.lookup)
        if (old == null) landing = null
        index = old ?: onScreen().firstOrNull() ?: 0
        if (reveal) target?.reveal(glyphs[index].rect)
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
        // They hold on to the page.
        if (!active) load(null)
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
        val target = target()?.takeIf { visible } ?: return null
        val block = glyphs[beyond(index, forward) ?: return null].block
        return glyphs.filter { it.block == block }.map { target.toWindow(it.rect) }.reduce(Rect::union)
    }

    private fun load(target: TextCursorTarget?) {
        val old = glyphs
        glyphs = target?.glyphs().orEmpty()
        // Most of the time, only its place has changed.
        if (glyphs.map { it.id to it.codePoint } != old.map { it.id to it.codePoint }) words = null
    }

    private fun words() = words ?: WordIndex(glyphs, wordFinder()).also { words = it }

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

    /** The nearest character of the text boxes after or before the one with [old], or of a new page. */
    private fun beyond(old: Int?, forward: Boolean): Int? {
        val block = old?.let { glyphs[it].block }
        return if (forward) {
            glyphs.indices.firstOrNull { block == null || glyphs[it].block > block }
        } else {
            glyphs.indices.lastOrNull { block == null || glyphs[it].block < block }
        }
    }

    private fun show(): Boolean {
        load(target())
        val onScreen = onScreen()
        if (onScreen.isEmpty()) return false
        val start = when (preferences.cursorStart().get()) {
            CursorStart.FIRST_CHARACTER -> 0
            CursorStart.MIDDLE_CHARACTER -> onScreen.size / 2
            CursorStart.ESTIMATED -> {
                val progress = target()?.progress
                if (progress != null) {
                    (progress * onScreen.size).toInt()
                } else {
                    val speed = charsPerHour().takeIf { it > 0 } ?: preferences.fallbackCharsPerHour().get()
                    val elapsedHours = timer.elapsedMs.toDouble() / 1.hours.inWholeMilliseconds
                    (speed * elapsedHours).toInt()
                }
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
        val forward = direction.isForward(rightToLeft = vertical)
        val next = glyphs.step(index, direction)
        // Boxes are placed freely, so there may be more of them the other ways.
        if (next == null && beyond(index, forward) != null) return
        goTo(next, forward, Landing(lookup) { old -> beyond(old, forward) })
    }

    /** Goes to the [next] stop after or before a character. */
    private fun jump(forward: Boolean, next: (from: Int) -> Int?) {
        if (!visible) return
        goTo(next(index), forward, Landing { old -> next(old ?: if (forward) -1 else glyphs.size) })
    }

    /** Goes to [next], or to where [landing] says on another page. */
    private fun goTo(next: Int?, forward: Boolean, landing: Landing) {
        if (next != null) {
            goTo(next, landing.lookup)
        } else if (target()?.hasMorePages == true && preferences.cursorTurnsPages().get()) {
            turnPage(forward, landing)
        }
    }

    private fun goTo(next: Int, lookup: Boolean = false) {
        index = next
        landing = null
        target()?.reveal(glyphs[next].rect)
        if (lookup) lookupSoon()
    }

    private fun turnPage(forward: Boolean, landing: Landing) {
        this.landing = landing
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
            glyph?.let { target()?.lookup(it) }
        }
    }
}

private const val LOOKUP_DELAY_MS = 150L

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
