package eu.kanade.tachiyomi.ui.dictionary

import chimahon.GlossaryEntry
import chimahon.LookupResult
import chimahon.MorphemeBreakdown
import chimahon.TermResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LookupOrderTest {

    private fun result(matched: String, word: String, dictionary: String, analyzed: Boolean = false) = LookupResult(
        matched = matched,
        deinflected = word,
        process = emptyArray(),
        term = TermResult(word, "", "", arrayOf(GlossaryEntry(dictionary, "$word in $dictionary", "", "")), emptyArray(), emptyArray()),
        preprocessorSteps = 0,
        breakdown = if (analyzed) MorphemeBreakdown(lemma = word, parts = emptyList(), tags = emptyList()) else null,
    )

    private fun order(vararg results: LookupResult) =
        orderByPriority(results.toList()) { listOf("first", "second").indexOf(it) }.map { it.term.glossaries.single().glossary }

    @Test
    fun `the longest match comes first, then the dictionary order`() {
        assertEquals(
            listOf("longer in second", "word in first", "word in second"),
            order(result("ab", "word", "second"), result("ab", "word", "first"), result("abc", "longer", "second")),
        )
    }

    @Test
    fun `an analyzer's order stays, and the dictionary order is for the entries of one word`() {
        assertEquals(
            listOf("비 in first", "비 in second", "비가 오다 in first"),
            order(
                result("비가", "비", "second", analyzed = true),
                result("비가", "비", "first", analyzed = true),
                result("비가 오는", "비가 오다", "first", analyzed = true),
            ),
        )
    }
}
