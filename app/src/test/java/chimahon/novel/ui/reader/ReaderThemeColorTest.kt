package chimahon.novel.ui.reader

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReaderThemeColorTest {
    @Test
    fun customThemeRetainsAlphaWhenEdited() {
        for (color in listOf(0x00123456, 0x7F122ABC, 0xFF123456.toInt())) {
            assertEquals(color, parseHexColor(colorToHex(color)))
        }
        assertEquals(0xFF112233.toInt(), parseHexColor("#123"))
    }
}
