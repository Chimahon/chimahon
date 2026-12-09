package eu.kanade.tachiyomi.ui.dictionary.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.math.roundToInt

class CssFilterSupportTest {
    @Test
    fun `meikyo red gaiji filter recolors black SVG to bright red`() {
        val ops = CssFilterSupport.parse(
            "invert(60%) sepia(75%) saturate(7130%) hue-rotate(340deg) brightness(97%) contrast(108%)",
        )
        assertEquals(6, ops.size)
        val out = CssFilterSupport.evaluateClamped(ops, 0f, 0f, 0f, 255f)
        assertEquals(255, out[0].roundToInt())
        assertEquals(55, out[1].roundToInt())
        assertEquals(49, out[2].roundToInt())
        assertEquals(255, out[3].roundToInt())

        // API < 31 fallback matrix maps black to the exact same RGB.
        val m = CssFilterSupport.fallbackMatrix(ops)
        assertEquals(255, m[4].roundToInt())
        assertEquals(55, m[9].roundToInt())
        assertEquals(49, m[14].roundToInt())
    }

    @Test
    fun `invert 90 percent turns black dark-mode icon into light gray`() {
        val ops = CssFilterSupport.parse("invert(90%)")
        assertEquals(1, ops.size)
        val out = CssFilterSupport.evaluateClamped(ops, 0f, 0f, 0f, 255f)
        assertEquals(230, out[0].roundToInt())
        assertEquals(230, out[1].roundToInt())
        assertEquals(230, out[2].roundToInt())
    }

    @Test
    fun `doubled meikyo filter matches WebView gold icon color`() {
        val single = "invert(60%) sepia(75%) saturate(7130%) hue-rotate(340deg) brightness(97%) contrast(108%)"
        val ops = CssFilterSupport.parse("$single $single")
        assertEquals(12, ops.size)
        val out = CssFilterSupport.evaluateClamped(ops, 0f, 0f, 0f, 255f)
        assertEquals(255, out[0].roundToInt())
        assertEquals(192, out[1].roundToInt())
        assertEquals(19, out[2].roundToInt())
    }
}
