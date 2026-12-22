package eu.kanade.tachiyomi.ui.player.controls

import androidx.compose.ui.geometry.Rect
import eu.kanade.tachiyomi.ui.controller.Direction
import eu.kanade.tachiyomi.ui.controller.step
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class NativeSubtitleGeometryTest {

    /** Characters of 10 by 20, on a video of 200 by 100. */
    private fun event(id: Int, text: String, y: Int = 0, vertical: Boolean = false) = NativeSubtitleEvent(
        id = id,
        text = text,
        start = 1.0,
        end = 3.0,
        spans = text.indices.filter { text[it] != '\n' }.map {
            if (vertical) {
                NativeSubtitleSpan(it, it + 1, 0, it * 20, 10, 20)
            } else {
                NativeSubtitleSpan(it, it + 1, it * 10, y, 10, 20)
            }
        },
    )

    private fun place(vararg events: NativeSubtitleEvent, width: Int = 200, height: Int = 100) =
        NativeSubtitleGeometry(1, 200, 100, events.toList()).place(width, height, "sub")

    @Test
    fun `the cursor skips spaces and starts a new run after them`() {
        val glyphs = place(event(1, "ab c\nd")).cursorGlyphs()
        glyphs.map { it.codePoint.toChar() }.shouldContainExactly('a', 'b', 'c', 'd')
        glyphs.map { it.startsRun }.shouldContainExactly(true, false, true, true)
    }

    @Test
    fun `a character keeps its identity when the video changes size`() {
        val small = place(event(1, "猫は")).cursorGlyphs()
        val large = place(event(1, "猫は"), width = 400, height = 200).cursorGlyphs()
        large.map { it.id } shouldBe small.map { it.id }
        large[1].rect shouldBe Rect(20f, 0f, 40f, 40f)
    }

    @Test
    fun `layers of the same subtitle count once and other subtitles are apart`() {
        val glyphs = place(event(1, "猫"), event(2, "猫"), event(3, "犬", y = 40)).cursorGlyphs()
        glyphs.map { it.block }.shouldContainExactly(0, 1)
    }

    @Test
    fun `a full stop is not a line below`() {
        val line = event(1, "猫だ。").let {
            it.copy(spans = it.spans.dropLast(1) + NativeSubtitleSpan(2, 3, 20, 15, 3, 5))
        }
        val glyphs = place(line).cursorGlyphs()
        glyphs[2].rect shouldBe Rect(20f, 0f, 23f, 20f)
        glyphs.step(0, Direction.DOWN) shouldBe null
    }

    @Test
    fun `text going down is vertical`() {
        place(event(1, "猫はいる", vertical = true)).cursorGlyphs().all { it.vertical } shouldBe true
        place(event(1, "猫はいる")).cursorGlyphs().any { it.vertical } shouldBe false
    }

    @Test
    fun `a tap and the cursor look up the same place`() {
        val subtitles = place(event(1, "猫はいる"))
        val tapped = subtitles.lookupAt(25f, 10f)!!
        tapped.lookupString shouldBe "いる"
        tapped.matchesTap(subtitles.single().lookup(2)!!) shouldBe true
    }

    @Test
    fun `a subtitle without a place or a duration is left out`() {
        place(event(1, "猫").copy(spans = emptyList()), event(2, "犬").copy(end = 1.0)).shouldBeEmpty()
    }
}
