package chimahon.dictionary.ko.morph

import chimahon.dictionary.morph.Lexicon
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

/**
 * The analyzer must not depend on how a dictionary is made. The case table runs over three
 * dictionaries with the same headwords: A has parts of speech, B is a bare word list, C also
 * lists endings and particles as headwords (-었-, -습니다, 에서). The best reading is the same.
 */
class ImpartialityTest {

    private fun best(query: String, lexicon: Lexicon): Parse? {
        val parses = Fixtures.analyzer.analyze(Normalized.of(query, KoreanMorphologyLookup.MAX_CHARS).text, lexicon)
        return KoreanAnalyzer.group(parses).firstOrNull()?.best
    }

    @TestFactory
    fun sameBestReading(): List<DynamicTest> = Fixtures.tsv("ko/cases.tsv")
        .filter { it.getOrElse(2) { "" } != "any" }
        .flatMap { (query, expected) ->
            listOf("B" to Fixtures.lexiconB, "C" to Fixtures.lexiconC).map { (name, lexicon) ->
                DynamicTest.dynamicTest("$name: $query → $expected") {
                    val parses = Fixtures.analyzer.analyze(Normalized.of(query, KoreanMorphologyLookup.MAX_CHARS).text, lexicon)
                    assertEquals(expected, best(query, lexicon)?.summary, "lexicon $name, $query\n${Fixtures.dump(parses)}")
                }
            }
        }

    @Test
    fun `ending headwords in a dictionary do not change the segmentation`() {
        // KRDICT-style headwords such as -었- and -습니다 are links, never extra morphemes.
        val p = best("먹었습니다", Fixtures.lexiconC)!!
        assertEquals("먹다 + -았/었/였- + -(스)ㅂ니다", p.summary)
    }

    @Test
    fun `a morpheme links to the spelling the dictionary uses`() {
        val p = Fixtures.analyzer.analyze("먹었습니다", Fixtures.lexiconC).first()
        val withEndings = KoreanMorphologyLookup.breakdown(p, emptyList(), Fixtures.lexiconC)
        assertEquals("-었-", withEndings.parts.first { it.pattern == "-았/었/였-" }.lookup)
        assertEquals("-습니다", withEndings.parts.first { it.pattern == "-(스)ㅂ니다" }.lookup)
        // Of the pattern's spellings, the one written comes first: 는데 in 먹는데, though -은데 is a headword too.
        val q = Fixtures.analyzer.analyze("먹는데", Fixtures.lexiconC).first()
        assertEquals("-는데", KoreanMorphologyLookup.breakdown(q, emptyList(), Fixtures.lexiconC).parts.last().lookup)
        // A dictionary without ending headwords gets no link, and the row is plain text.
        val bare = KoreanMorphologyLookup.breakdown(p, emptyList(), Fixtures.lexiconA)
        assertTrue(bare.parts.all { it.lookup == null })
    }
}
