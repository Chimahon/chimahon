package eu.kanade.tachiyomi.ui.controller

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.Preference
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class LookupCursorTest {

    private var texts = 0

    /** Lines of 10x10 characters. Vertical lines go from right to left. */
    private fun text(
        vararg lines: String,
        vertical: Boolean = false,
        block: Int = 0,
        at: Offset = Offset.Zero,
    ): List<CursorGlyph> {
        val textId = texts++
        return lines.flatMapIndexed { line, text ->
            text.mapIndexedNotNull { i, char ->
                if (char == ' ') return@mapIndexedNotNull null
                val position = if (vertical) Offset(-20f * line, 10f * i) else Offset(10f * i, 20f * line)
                CursorGlyph(
                    id = Triple(textId, line, i),
                    codePoint = char.code,
                    rect = Rect(at + position, Size(10f, 10f)),
                    vertical = vertical,
                    block = block,
                    startsRun = i > 0 && text[i - 1] == ' ',
                )
            }
        }
    }

    private fun List<CursorGlyph>.walk(from: Char, vararg directions: Direction): Char? {
        val start = indexOfFirst { it.codePoint == from.code }
        return directions.fold(start as Int?) { index, direction -> index?.let { step(it, direction) } }
            ?.let { this[it].codePoint.toChar() }
    }

    @Test
    fun `horizontal text is walked left to right and top to bottom`() {
        val text = text("abc", "def")
        text.walk('a', Direction.RIGHT) shouldBe 'b'
        text.walk('c', Direction.RIGHT) shouldBe 'd'
        text.walk('e', Direction.UP) shouldBe 'b'
        text.walk('b', Direction.DOWN) shouldBe 'e'
        text.walk('a', Direction.LEFT) shouldBe null
        text.walk('e', Direction.DOWN) shouldBe null
    }

    @Test
    fun `vertical text is walked top to bottom and right to left`() {
        val text = text("abc", "def", vertical = true)
        text.walk('a', Direction.DOWN) shouldBe 'b'
        text.walk('b', Direction.LEFT) shouldBe 'e'
        text.walk('e', Direction.RIGHT) shouldBe 'b'
        text.walk('d', Direction.UP) shouldBe 'c'
        text.walk('b', Direction.RIGHT) shouldBe null
    }

    @Test
    fun `the next line is used even if it is short`() {
        text("abcdef", "g", "hijklm").walk('f', Direction.DOWN, Direction.DOWN) shouldBe 'h'
    }

    @Test
    fun `leaving a text box goes to the nearest one on that side`() {
        val boxes = text("ab", vertical = true, block = 0, at = Offset(200f, 0f)) +
            text("cd", vertical = true, block = 1, at = Offset(100f, 0f)) +
            text("ef", vertical = true, block = 2, at = Offset(100f, 300f))
        boxes.walk('a', Direction.LEFT) shouldBe 'c'
        boxes.walk('b', Direction.DOWN) shouldBe 'c'
        boxes.isPageEdge(boxes.indexOfFirst { it.codePoint == 'c'.code }, forward = true) shouldBe false
        boxes.isPageEdge(boxes.indexOfFirst { it.codePoint == 'e'.code }, forward = true) shouldBe true
    }

    @Test
    fun `words skip punctuation and spaces`() {
        val glyphs = text("one, two")
        val words = WordIndex(glyphs, Locale.ENGLISH)
        words.after(0)?.let { glyphs[it].codePoint.toChar() } shouldBe 't'
        words.before(5) shouldBe 4
        words.before(4) shouldBe 0
        words.around(1) shouldBe 0..2
        words.after(4) shouldBe null
    }

    @Test
    fun `a wrapped word is drawn as one rectangle per line`() {
        text("ab", "cd").lineRects().shouldContainExactly(Rect(0f, 0f, 20f, 10f), Rect(0f, 20f, 20f, 30f))
    }

    private class Surface(vararg val pages: List<CursorGlyph>) : TextCursorTarget {
        lateinit var cursor: LookupCursor
        var current = 0
        override var hasMorePages = true
        val lookups = mutableListOf<Char>()
        override var progress: Float? = null
        override val page get() = current
        override val viewport = Rect(-1000f, -1000f, 1000f, 1000f)
        override fun glyphs() = pages[current]
        override fun toWindow(rect: Rect) = rect
        override fun lookup(glyph: CursorGlyph) {
            lookups += glyph.codePoint.toChar()
        }
        override fun turnPage(forward: Boolean) {
            val next = if (forward) current + 1 else current - 1
            if (next !in pages.indices) return
            current = next
            cursor.onTextChanged()
        }
    }

    /** Pages below each other: scrolling on keeps the text that was there. */
    private class Strip(var text: List<CursorGlyph>) : TextCursorTarget {
        lateinit var cursor: LookupCursor
        var scrolled = 0f
        override val page get() = null
        override val viewport = Rect(0f, 0f, 100f, 100f)
        override fun glyphs() = text.map {
            CursorGlyph(it.id, it.codePoint, it.rect.translate(0f, -scrolled), it.vertical, it.block)
        }
        override fun toWindow(rect: Rect) = rect
        override fun reveal(rect: Rect) = scrollBy(minOf(0f, rect.top) + maxOf(0f, rect.bottom - 100f))
        override fun lookup(glyph: CursorGlyph) = Unit
        override fun turnPage(forward: Boolean) = scrollBy(if (forward) 80f else -80f)
        private fun scrollBy(distance: Float) {
            if (distance == 0f) return
            scrolled += distance
            cursor.onTextChanged(reveal = false)
        }
    }

    private val scope = TestScope(UnconfinedTestDispatcher())
    private var time = 0L

    private fun cursor(surface: TextCursorTarget, vararg preferences: InMemoryPreference<*>) = LookupCursor(
        preferences = ControllerPreferences(InMemoryPreferenceStore(sequenceOf(*preferences))),
        scope = scope,
        locale = { Locale.ENGLISH },
        charsPerHour = { 0 },
        now = { time },
        target = { surface },
    ).also {
        when (surface) {
            is Surface -> surface.cursor = it
            is Strip -> surface.cursor = it
        }
    }

    private fun LookupCursor.at() = rects(wholeWord = false).singleOrNull()?.topLeft

    @Test
    fun `it starts where the reader should be after reading for a while`() {
        val cursor = cursor(Surface(text("abcdefghij")))
        cursor.timer.resume()
        time = 3000 // 5 characters at 6000 per hour
        cursor.timer.pause()
        time = 60_000
        cursor.perform(ControllerAction.CURSOR_SHOW, null) shouldBe true
        cursor.at() shouldBe Offset(50f, 0f)
    }

    @Test
    fun `it starts as far as a surface that knows its progress has got`() {
        val surface = Surface(text("abcdefghij"))
        val cursor = cursor(surface)
        surface.progress = 0.52f
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        cursor.at() shouldBe Offset(50f, 0f)
        surface.progress = 1f
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        cursor.at() shouldBe Offset(90f, 0f)
    }

    @Test
    fun `it is still active while it waits for text`() {
        val cursor = cursor(Surface(text("ab"), emptyList(), text("cd")))
        cursor.active shouldBe false
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        cursor.perform(ControllerAction.SUBTITLE_NEXT_FOLLOW, null)
        cursor.visible shouldBe false
        cursor.active shouldBe true
        cursor.perform(ControllerAction.SUBTITLE_NEXT_FOLLOW, null)
        cursor.visible shouldBe true
        cursor.hide()
        cursor.active shouldBe false
    }

    @Test
    fun `scrolling to another page starts the estimate again`() {
        val surface = Surface(text("abcdefghij"), text("klmnopqrst"))
        val cursor = cursor(surface)
        cursor.onTextChanged()
        cursor.timer.resume()
        time = 3000
        surface.current = 1
        cursor.onScrolled()
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        cursor.at() shouldBe Offset.Zero
    }

    @Test
    fun `it does not show without text`() {
        val cursor = cursor(Surface(emptyList()))
        cursor.perform(ControllerAction.CURSOR_SHOW_OR_PAGE_TURN, Direction.DOWN) shouldBe false
        cursor.visible shouldBe false
    }

    @Test
    fun `moving past the ends turns pages and lands on the near side`() {
        val surface = Surface(text("ab"), text("cd", "ef"))
        val cursor = cursor(surface)
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        repeat(2) { cursor.perform(ControllerAction.CURSOR_MOVE, Direction.RIGHT) }
        surface.current shouldBe 1
        cursor.at() shouldBe Offset(0f, 0f)
        cursor.perform(ControllerAction.CURSOR_MOVE, Direction.LEFT)
        surface.current shouldBe 0
        cursor.at() shouldBe Offset(10f, 0f)
        surface.lookups.shouldBeEmpty()
    }

    @Test
    fun `it stays on the last page and when page turning is off`() {
        val off: Preference<Boolean> = InMemoryPreference("pref_controller_cursor_turns_pages", false, true)
        val surface = Surface(text("ab"), text("cd"))
        val cursor = cursor(surface, off as InMemoryPreference<*>)
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        repeat(3) { cursor.perform(ControllerAction.CURSOR_MOVE, Direction.RIGHT) }
        surface.current shouldBe 0
        cursor.at() shouldBe Offset(10f, 0f)
    }

    @Test
    fun `it waits through a page without text`() {
        val surface = Surface(text("a"), emptyList(), text("bc"))
        val cursor = cursor(surface)
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        cursor.perform(ControllerAction.PAGE_NEXT_FOLLOW, null)
        cursor.visible shouldBe false
        surface.turnPage(forward = true)
        cursor.at() shouldBe Offset.Zero
    }

    @Test
    fun `turning around on a page without text lands on the near side`() {
        val surface = Surface(text("ab"), emptyList(), text("cd"))
        val cursor = cursor(surface)
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        repeat(2) { cursor.perform(ControllerAction.CURSOR_MOVE, Direction.RIGHT) }
        cursor.visible shouldBe false
        cursor.onPassingPage(forward = false)
        surface.turnPage(forward = false)
        cursor.at() shouldBe Offset(10f, 0f)
    }

    @Test
    fun `it keeps its character when the text is laid out again`() {
        val wide = text("abcd")
        val narrow = wide.map { CursorGlyph(it.id, it.codePoint, it.rect.translate(0f, 50f), false) }
        val surface = Surface(wide, narrow)
        val cursor = cursor(surface)
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        repeat(2) { cursor.perform(ControllerAction.CURSOR_MOVE, Direction.RIGHT) }
        surface.current = 1
        cursor.onTextChanged()
        cursor.at() shouldBe Offset(20f, 50f)
    }

    @Test
    fun `one step looks up at once and a held button only where it stops`() {
        val surface = Surface(text("abcdef"))
        val cursor = cursor(surface)
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        time = 1000
        repeat(4) {
            cursor.perform(ControllerAction.CURSOR_MOVE_AND_RELOOKUP, Direction.RIGHT)
            time += 90
            scope.advanceTimeBy(90)
        }
        scope.advanceTimeBy(1000)
        surface.lookups.shouldContainExactly('b', 'e')
    }

    @Test
    fun `in a strip it goes on to the next text once that is there`() {
        val first = text("ab")
        val second = text("cd", block = 1, at = Offset(0f, 300f))
        val strip = Strip(first)
        val cursor = cursor(strip)
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        repeat(2) { cursor.perform(ControllerAction.CURSOR_MOVE, Direction.RIGHT) }
        strip.scrolled shouldBe 80f
        cursor.at() shouldBe Offset(10f, -80f)
        strip.text = first + second
        cursor.onTextChanged(reveal = false)
        cursor.at() shouldBe Offset(0f, 90f)
        cursor.perform(ControllerAction.CURSOR_MOVE, Direction.LEFT)
        cursor.at() shouldBe Offset(10f, 0f)
    }

    @Test
    fun `turning a page in a strip goes to the text that comes into view`() {
        val strip = Strip(
            text("ab") + text("cd", block = 1, at = Offset(0f, 150f)) + text("ef", block = 2, at = Offset(0f, 400f)),
        )
        val cursor = cursor(strip)
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        cursor.perform(ControllerAction.PAGE_NEXT_FOLLOW, null)
        cursor.at() shouldBe Offset(0f, 70f)
        // Nothing in view after 160: as far as the next text.
        cursor.perform(ControllerAction.PAGE_NEXT_FOLLOW, null)
        strip.scrolled shouldBe 310f
        cursor.at() shouldBe Offset(0f, 90f)
        // And nothing after 230 on the way back.
        cursor.perform(ControllerAction.PAGE_PREV_FOLLOW, null)
        strip.scrolled shouldBe 150f
        cursor.at() shouldBe Offset(10f, 0f)
    }

    @Test
    fun `scrolling away does not pull the page back to the cursor`() {
        val strip = Strip(text("ab") + text("cd", block = 1, at = Offset(0f, 150f)))
        val cursor = cursor(strip)
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        strip.scrolled = 120f
        cursor.onTextChanged(reveal = false)
        strip.scrolled shouldBe 120f
    }

    @Test
    fun `it goes where it is sent, and stays put if there is no such place`() {
        val cursor = cursor(Surface(text("abc", "def")))
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        cursor.moveTo { it.codePoint == 'e'.code }
        cursor.glyph?.codePoint shouldBe 'e'.code
        cursor.moveTo { it.codePoint == 'x'.code }
        cursor.glyph?.codePoint shouldBe 'e'.code
    }

    @Test
    fun `it stops at the end of a text without pages, and stays there when more text shows up`() {
        val all = text("ab", "cd")
        val surface = Surface(all.take(2), all).apply { hasMorePages = false }
        val cursor = cursor(surface)
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        repeat(2) { cursor.perform(ControllerAction.CURSOR_MOVE, Direction.RIGHT) }
        surface.current shouldBe 0
        surface.current = 1
        cursor.onTextChanged()
        cursor.at() shouldBe Offset(10f, 0f)
    }

    @Test
    fun `it knows the boxes before and after the one it is in`() {
        val cursor = cursor(
            Surface(
                text("ab", "c", block = 0) + text("de", block = 1, at = Offset(100f, 0f)) +
                    text("f", block = 2, at = Offset(200f, 0f)),
            ),
        )
        cursor.nextBox(forward = true) shouldBe null
        cursor.perform(ControllerAction.CURSOR_SHOW, null)
        cursor.nextBox(forward = false) shouldBe null
        cursor.nextBox(forward = true) shouldBe Rect(100f, 0f, 120f, 10f)
        cursor.moveTo { it.codePoint == 'e'.code }
        cursor.nextBox(forward = false) shouldBe Rect(0f, 0f, 20f, 30f)
        cursor.nextBox(forward = true) shouldBe Rect(200f, 0f, 210f, 10f)
    }
}
