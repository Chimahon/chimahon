package chimahon.novel.ui.reader

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
}
