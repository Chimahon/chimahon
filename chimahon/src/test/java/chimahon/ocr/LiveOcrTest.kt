package chimahon.ocr

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LiveOcrTest {
    @Test
    fun preservesRepeatedSymbolsSeparatedByBlankAndUsesRunPeak() {
        val line = decodeLiveLine(
            intArrayOf(0, 1, 1, 0, 1, 2),
            floatArrayOf(1f, .4f, .9f, 1f, .9f, .9f),
            listOf("", "人", "々"),
        )
        assertEquals("人人々", line.text)
        assertEquals(listOf(2.5f / 6, 4.5f / 6, 5.5f / 6), line.centers)
        assertEquals(1, line.hit(.76f))
        assertEquals(2, line.hit(.98f))
    }

    @Test
    fun emptyRecognitionHasNoHit() {
        assertNull(decodeLiveLine(intArrayOf(0), floatArrayOf(1f), listOf("")).hit(.5f))
    }

    @Test
    fun compoundMustCoverHit() {
        val matches = mapOf("日本語" to 2, "本語" to 0, "語" to 1)
        assertEquals(2, liveLookupStart("日本語", 2) { matches.getValue(it) })
        assertEquals(0, liveLookupStart("日本語", 1) { matches.getValue(it) })
    }

    @Test
    fun longestMatchReturnsUtf16Offset() {
        assertEquals(2, liveLookupStart("𠮷東京都", 3) {
            when (it) {
                "東京都" -> 3
                "都" -> 1
                else -> 0
            }
        })
    }

    @Test
    fun wrapRequiresAlignedNearbyLinesOfSimilarSize() {
        val line = ReadingBounds(30, 260, 40, 60)
        assertEquals(5, line.nextDistance(ReadingBounds(35, 200, 65, 86)))
        assertNull(line.nextDistance(ReadingBounds(35, 200, 85, 106)))
        assertNull(line.nextDistance(ReadingBounds(110, 260, 65, 86)))
        assertNull(line.nextDistance(ReadingBounds(30, 260, 65, 72)))
        assertNull(line.nextDistance(line))
    }

    @Test
    fun punctuationStopsLookback() {
        assertNull(liveLookupStart("日本。語", 3) { if (it.startsWith("日本")) 4 else 0 })
        assertNull(liveLookupStart("日本。語", 2) { 4 })
    }
}
