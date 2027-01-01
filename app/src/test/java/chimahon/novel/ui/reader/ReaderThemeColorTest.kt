package chimahon.novel.ui.reader

import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderThemeColorTest {
    @Test
    fun customThemeRetainsAlphaWhenEdited() {
        for (color in listOf(0x00123456, 0x7F122ABC, 0xFF123456.toInt())) {
            assertEquals(color, parseHexColor(colorToHex(color)))
        }
        assertEquals(0xFF112233.toInt(), parseHexColor("#123"))
    }

    @Test
    fun colorToHexAlwaysWritesEightDigits() {
        assertEquals("#00123456", colorToHex(0x00123456))
        assertEquals("#7F122ABC", colorToHex(0x7F122ABC))
        assertEquals("#FF123456", colorToHex(0xFF123456.toInt()))
        assertEquals("#00000000", colorToHex(0x00000000))
    }

    @Test
    fun parsesTransparentArgbHex() {
        assertEquals(0x00000000, parseHexColor("#00000000"))
        assertEquals(0x00ABCDEF, parseHexColor("#00abcdef"))
    }

    @Test
    fun parsesTranslucentArgbHex() {
        assertEquals(0x80123456.toInt(), parseHexColor("#80123456"))
        assertEquals(0x40FFFFFF, parseHexColor("#40ffffff"))
        assertEquals(0x01000000, parseHexColor("#01000000"))
        assertEquals(0xFEFFFFFF.toInt(), parseHexColor("#FEFFFFFF"))
    }

    @Test
    fun parsesOpaqueArgbHex() {
        assertEquals(0xFF123456.toInt(), parseHexColor("#FF123456"))
        assertEquals(0xFFAABBCC.toInt(), parseHexColor("#ffaabbcc"))
    }

    @Test
    fun parsesRgbHexAsOpaque() {
        assertEquals(0xFF112233.toInt(), parseHexColor("#112233"))
        assertEquals(0xFFABCDEF.toInt(), parseHexColor("#abcdef"))
        assertEquals(0xFF112233.toInt(), parseHexColor("112233"))
    }

    @Test
    fun parsesShortRgbHexAsOpaque() {
        assertEquals(0xFF112233.toInt(), parseHexColor("#123"))
        assertEquals(0xFFAABBCC.toInt(), parseHexColor("#abc"))
        assertEquals(0xFFAABBCC.toInt(), parseHexColor("ABC"))
    }

    @Test
    fun acceptsLowercaseAndSurroundingWhitespace() {
        assertEquals(0x7F0A1B2C, parseHexColor("  #7f0a1b2c  "))
        assertEquals(0xFF0A1B2C.toInt(), parseHexColor(" #0a1b2c "))
        assertEquals(0xFFAABBCC.toInt(), parseHexColor(" #abc "))
    }

    @Test
    fun rejectsInvalidHex() {
        assertNull(parseHexColor(""))
        assertNull(parseHexColor("   "))
        assertNull(parseHexColor("#"))
        assertNull(parseHexColor("#1"))
        assertNull(parseHexColor("#12"))
        assertNull(parseHexColor("#1234"))
        assertNull(parseHexColor("#12345"))
        assertNull(parseHexColor("#1234567"))
        assertNull(parseHexColor("#123456789"))
        assertNull(parseHexColor("#GGGGGG"))
        assertNull(parseHexColor("#12GG34"))
        assertNull(parseHexColor("#-12345"))
        assertNull(parseHexColor("red"))
    }

    @Test
    fun parseColorInputAcceptsHexAndRgbForms() {
        assertEquals(0x80123456.toInt(), parseColorInput("  #80123456  "))
        assertEquals(0xFF112233.toInt(), parseColorInput("#112233"))
        assertEquals(0xFF112233.toInt(), parseColorInput("rgb(17, 34, 51)"))
        assertEquals(0x80123456.toInt(), parseColorInput("rgba(18, 52, 86, 128)"))
    }

    @Test
    fun parsesRgbFunctionAsOpaque() {
        assertEquals(0xFF112233.toInt(), parseRgbColor("rgb(17, 34, 51)"))
        assertEquals(0xFF000000.toInt(), parseRgbColor("rgb(0, 0, 0)"))
        assertEquals(0xFFFFFFFF.toInt(), parseRgbColor("rgb(255, 255, 255)"))
        assertEquals(0xFFFF0080.toInt(), parseRgbColor("  RGB ( 255 , 0 , 128 )  "))
    }

    @Test
    fun parsesRgbaAlphaChannel() {
        assertEquals(0x00123456, parseRgbColor("rgba(18, 52, 86, 0)"))
        assertEquals(0x01123456, parseRgbColor("rgba(18, 52, 86, 1)"))
        assertEquals(0x80123456.toInt(), parseRgbColor("RGBA(18,52,86,128)"))
        assertEquals(0xFE123456.toInt(), parseRgbColor("rgba(18, 52, 86, 254)"))
        assertEquals(0xFF123456.toInt(), parseRgbColor("rgba(18, 52, 86, 255)"))
    }

    @Test
    fun rejectsInvalidRgbAndRgbaValues() {
        assertNull(parseRgbColor(""))
        assertNull(parseRgbColor("   "))
        assertNull(parseRgbColor("rgb()"))
        assertNull(parseRgbColor("rgb(1, 2)"))
        assertNull(parseRgbColor("rgb(1, 2, 3, 4)"))
        assertNull(parseRgbColor("rgba(1, 2, 3)"))
        assertNull(parseRgbColor("rgba(1, 2, 3, 4, 5)"))
        assertNull(parseRgbColor("rgb(256, 0, 0)"))
        assertNull(parseRgbColor("rgb(-1, 0, 0)"))
        assertNull(parseRgbColor("rgba(0, 0, 0, 256)"))
        assertNull(parseRgbColor("rgba(0, 0, 0, -1)"))
        assertNull(parseRgbColor("rgba(0, 0, 0, 0.5)"))
        assertNull(parseRgbColor("rgb(1, 2, 3) trailing"))
        assertNull(parseRgbColor("rgb(1, 2, 3,)"))
        assertNull(parseRgbColor("rgb(a, b, c)"))
        assertNull(parseRgbColor("red"))
    }

    @Test
    fun parseColorInputRejectsInvalidValues() {
        assertNull(parseColorInput(""))
        assertNull(parseColorInput("   "))
        assertNull(parseColorInput("rgb(1, 2, 3, 4)"))
        assertNull(parseColorInput("rgb(1, 2)"))
        assertNull(parseColorInput("rgba(1, 2, 3, 300)"))
        assertNull(parseColorInput("#12"))
        assertNull(parseColorInput("not-a-color"))
    }

    @Test
    fun transparentTextHasNoContrastAndFailsThreshold() {
        val background = Color(0xFFFFFFFF.toInt())
        // RGB that would look dark if alpha were ignored (old false pass).
        val transparentText = Color(0x005D7D63)
        val ratio = contrastRatio(transparentText, background)
        assertEquals(1.0, ratio, 0.001)
        assertFalse(ratio >= 4.5)
    }

    @Test
    fun opaqueBlackOnWhiteHasMaximumContrast() {
        val ratio = contrastRatio(Color(0xFF000000.toInt()), Color(0xFFFFFFFF.toInt()))
        assertEquals(21.0, ratio, 0.01)
        assertTrue(ratio >= 4.5)
    }

    @Test
    fun translucentTextReducesContrast() {
        val background = Color(0xFFFFFFFF.toInt())
        val opaqueTextRatio = contrastRatio(Color(0xFF000000.toInt()), background)
        val translucentTextRatio = contrastRatio(Color(0x80000000.toInt()), background)

        assertTrue(translucentTextRatio < opaqueTextRatio)
        assertTrue(translucentTextRatio > 1.0)
    }

    @Test
    fun translucentBackgroundUsesOpaqueReaderBaseForContrast() {
        val black = Color(0xFF000000.toInt())
        val white = Color(0xFFFFFFFF.toInt())
        // A fully transparent white background is composited over the
        // deterministic light base, so black text keeps its full contrast.
        val transparentWhite = Color(0x00FFFFFF)
        assertEquals(21.0, contrastRatio(black, transparentWhite), 0.01)
        // A transparent black background resolves to the dark base.
        assertEquals(1.0, contrastRatio(black, Color(0x00000000)), 0.01)
        assertTrue(contrastRatio(black, white) >= 4.5)
        // Low-alpha text over that background no longer passes.
        assertTrue(contrastRatio(Color(0x005D7D63), transparentWhite) < 4.5)
    }

    @Test
    fun wallpaperContrastAtZeroOpacityIgnoresImagePixels() {
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        val ratio = worstCaseWallpaperContrast(
            sampledPixels = intArrayOf(black, white),
            themeBackgroundColor = white,
            themeTextColor = black,
            wallpaperOpacity = 0f,
        )
        assertEquals(21.0, ratio, 0.01)
    }

    @Test
    fun wallpaperContrastAtFullOpacityUsesWorstPatch() {
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        assertEquals(
            21.0,
            worstCaseWallpaperContrast(
                sampledPixels = intArrayOf(white),
                themeBackgroundColor = white,
                themeTextColor = black,
                wallpaperOpacity = 1f,
            ),
            0.01,
        )
        assertEquals(
            1.0,
            worstCaseWallpaperContrast(
                sampledPixels = intArrayOf(black),
                themeBackgroundColor = white,
                themeTextColor = black,
                wallpaperOpacity = 1f,
            ),
            0.01,
        )
        // One black patch beside white ones drops the worst-case ratio to 1:1
        // instead of letting the average hide the unreadable area.
        assertEquals(
            1.0,
            worstCaseWallpaperContrast(
                sampledPixels = intArrayOf(white, black),
                themeBackgroundColor = white,
                themeTextColor = black,
                wallpaperOpacity = 1f,
            ),
            0.01,
        )
    }

    @Test
    fun wallpaperContrastAtPartialOpacitySitsBetweenNoneAndFull() {
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        val pixels = intArrayOf(black)
        val none = worstCaseWallpaperContrast(pixels, white, black, 0f)
        val partial = worstCaseWallpaperContrast(pixels, white, black, 0.5f)
        val full = worstCaseWallpaperContrast(pixels, white, black, 1f)
        assertEquals(21.0, none, 0.01)
        assertEquals(1.0, full, 0.01)
        assertTrue(partial > full)
        assertTrue(partial < none)
    }

    @Test
    fun wallpaperContrastBrightPatchLowersWorstCaseOnDarkTheme() {
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        assertEquals(
            21.0,
            worstCaseWallpaperContrast(
                sampledPixels = intArrayOf(black),
                themeBackgroundColor = black,
                themeTextColor = white,
                wallpaperOpacity = 1f,
            ),
            0.01,
        )
        assertEquals(
            1.0,
            worstCaseWallpaperContrast(
                sampledPixels = intArrayOf(black, white),
                themeBackgroundColor = black,
                themeTextColor = white,
                wallpaperOpacity = 1f,
            ),
            0.01,
        )
    }

    @Test
    fun wallpaperContrastTransparentTextIsAlwaysOne() {
        val ratios = listOf(0f, 0.5f, 1f).map { opacity ->
            worstCaseWallpaperContrast(
                sampledPixels = intArrayOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt()),
                themeBackgroundColor = 0xFFFFFFFF.toInt(),
                themeTextColor = 0x005D7D63,
                wallpaperOpacity = opacity,
            )
        }
        ratios.forEach { ratio -> assertEquals(1.0, ratio, 0.001) }
    }

    @Test
    fun wallpaperContrastTransparentImagePixelDoesNotChangeBackground() {
        val ratio = worstCaseWallpaperContrast(
            sampledPixels = intArrayOf(0x00000000),
            themeBackgroundColor = 0xFFFFFFFF.toInt(),
            themeTextColor = 0xFF000000.toInt(),
            wallpaperOpacity = 1f,
        )
        assertEquals(21.0, ratio, 0.01)
    }
}
