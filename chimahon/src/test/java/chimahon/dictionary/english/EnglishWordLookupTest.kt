package chimahon.dictionary.english

import chimahon.TermResult
import chimahon.dictionary.lookupDeinflectedTerms
import chimahon.ocr.ocrWordRange
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EnglishWordLookupTest {
    private fun lookup(text: String, tap: Int, vararg entries: String, wholeWords: Boolean = true) =
        lookupDeinflectedTerms(
            text.substring(requireNotNull(ocrWordRange(text, tap))),
            "en",
            EnglishDeinflector,
            wholeWords,
        ) { candidate ->
            if (candidate in entries) {
                arrayOf(TermResult(candidate, "", "", emptyArray(), emptyArray(), emptyArray()))
            } else {
                emptyArray()
            }
        }

    @Test
    fun `phrases precede whole words without partial matches in word mode`() {
        val matches = lookup("AS SOON AS I GOT", 1, "AS", "as so", "as soon as", "as soon")
        assertEquals(listOf("as soon as", "as soon", "AS"), matches.map { it.term.expression })
        assertEquals("AS SOON AS", matches.first().matched)
        assertEquals("high school", lookup("IN HIGH SCHOOL!", 5, "high", "high school").first().term.expression)
        assertEquals("as so", lookup("AS SOON", 0, "as so", wholeWords = false).first().term.expression)
    }

    @Test
    fun `contractions preserve original spelling and match mixed case entries`() {
        for (text in listOf("I'M", "I’m", "i’M", "Ｉ＇Ｍ", "IʼM")) {
            val match = lookup(text, 1, "I'm", "i'", "I").single()
            assertEquals("I'm", match.term.expression)
            assertEquals(text, match.matched)
        }
        assertEquals("I’m", lookup("I'M", 1, "I’m").single().term.expression)
        assertEquals("New York", lookup("NEW YORK", 1, "New York").single().term.expression)
        val match = lookup("I WASN’T EXACTLY", 7, "wasn't", "was").single()
        assertEquals("WASN’T", match.matched)
        assertEquals("wasn't", match.term.expression)
    }

    @Test
    fun `either half of a wrapped word finds joined and literal spellings`() {
        val text = "ARE NEIGH- BORS..."
        for (tap in listOf(5, 12)) {
            val results = lookup(text, tap, "neighbors", "neigh-bors", "neigh- bors", "neigh")
            assertEquals(setOf("neighbors", "neigh-bors", "neigh- bors"), results.map { it.term.expression }.toSet())
            assertTrue(results.all { it.matched == "NEIGH- BORS" })
        }
        assertEquals("neighbor", lookup("NEIGH- BORS", 7, "neighbor").first().term.expression)
        assertEquals("neighbors", lookup("NEIGH\u00adBORS", 7, "neighbors").single().term.expression)
        assertTrue(lookup("CO-OP", 1, "coop").isEmpty())
    }

    @Test
    fun `limit the phrase without cutting a word in half`() {
        val words = "one two three four five six seven eight nine"
        assertEquals(words.substringBeforeLast(' '), words.substring(ocrWordRange(words, 0)!!))
        val long = "first " + "x".repeat(76)
        assertEquals("first", long.substring(ocrWordRange(long, 2)!!))
    }

    @Test
    fun `punctuation ends phrases and cannot start a lookup`() {
        val text = "‘HIGH SCHOOL’, HI"
        assertNull(ocrWordRange(text, 0))
        assertNull(ocrWordRange(text, 5))
        assertNull(ocrWordRange(text, text.length))
        assertEquals("HIGH SCHOOL", text.substring(ocrWordRange(text, 2)!!))
    }
}
