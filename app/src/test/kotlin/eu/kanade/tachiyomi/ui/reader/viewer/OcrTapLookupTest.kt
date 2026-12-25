package eu.kanade.tachiyomi.ui.reader.viewer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class OcrTapLookupTest {
    private fun block(vararg lines: String) = OcrTextBlock(0f, 0f, 1f, 1f, lines.toList())

    @Test
    fun `every tap in finally starts at F and stops before IN`() {
        val block = block("WE'RE", "FINALLY", "IN THE", "SAME", "SCHOOL!")
        for (tap in 5..11) {
            val lookup = requireNotNull(block.lookupAt(tap, wholeWord = true))
            assertEquals("FINALLY IN THE SAME SCHOOL", lookup.query)
            assertEquals(6, lookup.sentenceOffset)
            assertEquals("FINALLY", lookup.sentence.substring(lookup.sentenceOffset, lookup.sentenceOffset + 7))
            assertEquals(listOf(5..11), lookup.highlightRanges(7))
        }
    }

    @Test
    fun `reached stops before junior even on a late tap`() {
        val lookup = requireNotNull(block("WHEN WE", "REACHED", "JUNIOR").lookupAt(12, true))
        assertEquals("REACHED JUNIOR", lookup.query)
        assertEquals(8, lookup.sentenceOffset)
        assertEquals(listOf(7..13), lookup.highlightRanges(7))
    }

    @Test
    fun `phrase spans ignore inserted spaces and preserve actual spaces`() {
        val lookup = requireNotNull(block("AS SOON", "AS I GOT", "INTO HIGH", "SCHOOL!").lookupAt(1, true))
        assertEquals("AS SOON AS I GOT INTO HIGH SCHOOL", lookup.query)
        assertEquals(listOf(0..8), lookup.highlightRanges("AS SOON AS".length))
        assertEquals(listOf(0..1), lookup.highlightRanges(2))
    }

    @Test
    fun `wrapped hyphen uses the entire source span from either line`() {
        val block = block("ME AND", "JUN ARE", "NEIGH-", "BORS...")
        for (tap in 13..22) {
            val lookup = requireNotNull(block.lookupAt(tap, true))
            assertEquals("NEIGH- BORS", lookup.query)
            assertEquals(15, lookup.sentenceOffset)
            assertEquals(listOf(13..22), lookup.highlightRanges(lookup.query.length))
        }
    }

    @Test
    fun `geometry order can separate a phrase in raw box order`() {
        fun at(y: Float) = OcrLineGeometry(0f, y, 1f, y + 0.2f)
        val block = block("SCHOOL", "ENDS", "HIGH").copy(lineGeometries = listOf(at(0.4f), at(0.7f), at(0f)))
        val lookup = requireNotNull(block.lookupAt(12, true))
        assertEquals("HIGH SCHOOL ENDS", lookup.sentence)
        assertEquals(0, lookup.sentenceOffset)
        assertEquals(listOf(10..13, 0..5), lookup.highlightRanges("HIGH SCHOOL".length))
    }

    @Test
    fun `line overlap is removed without shifting the following word`() {
        val lookup = requireNotNull(block("THE SAME", "SAME SCHOOL").lookupAt(15, true))
        assertEquals("THE SAME SCHOOL", lookup.sentence)
        assertEquals(9, lookup.sentenceOffset)
        assertEquals(listOf(13..18), lookup.highlightRanges(6))
    }

    @Test
    fun `internal punctuation belongs to the word but separators are ignored`() {
        val block = block("I WASN’T, OK")
        assertEquals("WASN’T", block.lookupAt(6, true)?.query)
        assertNull(block.lookupAt(1, true))
        assertNull(block.lookupAt(8, true))
        assertNull(block.lookupAt(-1, true))
        assertNull(block.lookupAt(12, true))
        assertNull(block().lookupAt(0, true))
    }

    @Test
    fun `character mode and CJK keep scanning from the tap`() {
        assertEquals("ALLY", block("FINALLY HERE").lookupAt(3, false)?.query)
        assertEquals("本語", block("日本", "語").copy(vertical = true).lookupAt(1, true)?.query)
        val lookup = requireNotNull(block("𠮷田").lookupAt(1, false))
        assertEquals(listOf(0..1), lookup.highlightRanges(1))
        assertEquals(emptyList<IntRange>(), lookup.highlightRanges(0))
    }
}
