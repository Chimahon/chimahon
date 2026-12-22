package eu.kanade.tachiyomi.ui.controller

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PopupControlsTest {

    // Entry 0 has definitions at 100 and 300, entry 1 one at 80, entry 2 none that are known.
    private val tops = listOf(listOf(100, 300), listOf(80), emptyList())

    private fun stop(entry: Int, scrolled: Int, forward: Boolean) =
        definitionStop(entry, scrolled, forward, tops.size) { tops[it] }

    @Test
    fun `it goes through the definitions of all entries`() {
        stop(0, 0, forward = true) shouldBe (0 to 300)
        stop(0, 300, forward = true) shouldBe (1 to 0)
        stop(1, 0, forward = true) shouldBe (2 to 0)
        stop(2, 0, forward = true) shouldBe null
    }

    @Test
    fun `it goes back to where a definition starts, then to the one before`() {
        stop(2, 0, forward = false) shouldBe (1 to 0)
        stop(1, 0, forward = false) shouldBe (0 to 300)
        stop(0, 350, forward = false) shouldBe (0 to 300)
        stop(0, 300, forward = false) shouldBe (0 to 0)
        stop(0, 0, forward = false) shouldBe null
    }
}
