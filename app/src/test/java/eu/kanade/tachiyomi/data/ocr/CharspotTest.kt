package eu.kanade.tachiyomi.data.ocr

import chimahon.ocr.charspotGrid
import chimahon.ocr.charspotVocabulary
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CharspotTest {
    @Test
    fun gridAndPunctuationFollowModelContract() {
        assertEquals(OcrEngineType.CHARSPOT, OcrEngineType.fromPreference("charspot"))
        assertEquals(224, charspotGrid(50, 50).width)
        for ((w, h) in listOf(1 to 2000, 1000 to 20, 267 to 375)) {
            val grid = charspotGrid(w, h)
            assertTrue(grid.width * grid.height <= 196 * 16 * 16)
            assertTrue(grid.imageWidth in 1..grid.width && grid.imageHeight in 1..grid.height)
        }
        val vocabulary = charspotVocabulary(List(6817) { "語" })
        assertEquals(6830, vocabulary.size)
        assertEquals("", vocabulary[6817])
        assertEquals("!?", vocabulary[6819])
        assertEquals("???", vocabulary.last())
    }
}
