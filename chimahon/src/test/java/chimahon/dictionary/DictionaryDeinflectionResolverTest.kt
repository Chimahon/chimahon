package chimahon.dictionary

import chimahon.GlossaryEntry
import chimahon.LookupResult
import chimahon.MorphemeBreakdown
import chimahon.TermResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DictionaryDeinflectionResolverTest {

    private fun term(expression: String, glossary: String) =
        TermResult(expression, "", "", arrayOf(GlossaryEntry("dict", glossary, "", "")), emptyArray(), emptyArray())

    /** Entries that only redirect (`[["먹다", ["past"]]]`) merge with the direct result for the same word. */
    @Test
    fun `merging a redirect keeps the morpheme breakdown`() {
        val breakdown = MorphemeBreakdown(lemma = "먹다", parts = emptyList(), tags = emptyList(), alternatives = emptyList(), fullForm = null)
        val redirect = LookupResult("먹었다", "먹었다", emptyArray(), term("먹었다", """[["먹다", ["past"]]]"""), 0)
        val direct = LookupResult("먹었다", "먹다", emptyArray(), term("먹다", """["to eat"]"""), 0, breakdown)
        val query = { t: String -> if (t == "먹다") arrayOf(direct.term) else emptyArray() }
        for (order in listOf(listOf(redirect, direct), listOf(direct, redirect))) {
            val result = resolveDictionaryDeinflections(order, query).results.single { it.term.expression == "먹다" }
            assertEquals(breakdown, result.breakdown)
        }
    }

    /** 갔어도 is 가다 + -았- + -어도, and 갔어 + 도 where a dictionary lists the form 갔어. */
    @Test
    fun `a word keeps its own breakdown over that of a listed form of it`() {
        val own = MorphemeBreakdown(lemma = "가다", parts = emptyList(), tags = emptyList())
        val form = LookupResult("갔어도", "갔어", emptyArray(), term("갔어", """[["가다", ["past"]]]"""), 0, MorphemeBreakdown(lemma = "갔어", parts = emptyList(), tags = emptyList()))
        val direct = LookupResult("갔어도", "가다", emptyArray(), term("가다", """["to go"]"""), 0, own)
        val query = { t: String -> if (t == "가다") arrayOf(direct.term) else emptyArray() }
        for (order in listOf(listOf(form, direct), listOf(direct, form))) {
            assertEquals(own, resolveDictionaryDeinflections(order, query).results.single().breakdown)
        }
    }
}
