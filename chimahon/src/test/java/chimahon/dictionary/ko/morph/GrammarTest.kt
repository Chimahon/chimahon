package chimahon.dictionary.ko.morph

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The lists of endings: how a pattern is read, and that a mistake is an error rather than a rule that never applies. */
class GrammarTest {

    private val grammar = Grammar.default

    private fun head(pattern: String) = Final(pattern, "x", Level.HAE).variants.single().head

    /** Today's grammar with the entry spelled as [line]'s replaced by it. */
    private fun with(line: GrammarLine) =
        Grammar(grammar.lines.filterNot { it.kind == line.kind && it.pattern == line.pattern } + line, grammar.facts)

    @Test
    fun `heads compile to their leads`() {
        assertEquals(Piece(Lead.VOWEL, "서"), head("-아/어/여서").piece)
        assertEquals(Lead.EPEN, head("-(으)면").piece.lead)
        assertEquals(Lead.SEU, head("-(스)ㅂ니다").piece.lead)
        assertEquals(Lead.CODA, head("-ㅂ시오").piece.lead)
        assertEquals(Marker.EU_N_NEUN, head("-(으)ㄴ/는데").marker)
        assertEquals(Marker.NEUN_N, head("-(ㄴ/는)다").marker)
        assertEquals("와" to "과", Particle("와/과", "and", ParticleCat.CONJ).variants.single().head.pair)
    }

    @Test
    fun `a tilde is a space shown joined`() {
        val v = Construction("-아/어/여~지다", "become").variants.single()
        assertEquals(listOf(Segment.Junction, Segment.Pred("지다")), v.rest)
        assertEquals("-아/어/여지다", v.display)
    }

    @Test
    fun `other forms are shown as written, colloquial forms and misspellings as the ending`() {
        val (ge, kke) = Final("-(으)ㄹ게", "I'll", Level.HAE, misspellings = setOf("-(으)ㄹ께")).variants
        assertEquals(null, ge.spelling)
        assertEquals(listOf("-(으)ㄹ게", Register.NONSTANDARD, "께 for 게"), listOf(kke.label, kke.register, kke.spelling))
        assertEquals(listOf("-(으)ㄴ 후에", "-(으)ㄴ 후"), Connective("-(으)ㄴ 후에", "after", otherForms = setOf("-(으)ㄴ 후")).variants.map { it.label })
        fun note(pattern: String, form: String) = Connective(pattern, "x", colloquialForms = setOf(form)).variants.last().spelling
        assertEquals("거들랑 for 거든", note("-거든", "-거들랑"))
        assertEquals("땜에 for 때문에", note("-기 때문에", "-기 땜에"))
        assertEquals("런지 for 는지", note("-(으)ㄹ는지", "-(으)ㄹ런지"))
        assertEquals("깐 for 까", note("-(으)니까", "-(으)니깐"))
        assertEquals("ㄹ려 for 려", note("-(으)려고", "-(으)ㄹ려고"))
        assertEquals("다 for 다가", note("-(으)려다가", "-(으)려다"))
    }

    @Test
    fun `a pattern that cannot be read is an error`() {
        for (pattern in listOf("", "-", "고", "-(으러", "-(의)러", "-(으)", "-아/어여서", "-고  서", "-고 ", "-go")) {
            assertThrows(GrammarException::class.java, { Connective(pattern, "x").variants }, pattern)
        }
        for (pattern in listOf("-고싶다", "-고 싶")) assertThrows(GrammarException::class.java, { Construction(pattern, "x").variants }, pattern)
        assertThrows(GrammarException::class.java) { Prefinal("-겠", "will", order = 3).variants }
        assertThrows(GrammarException::class.java) { Connective("-고", "and", otherForms = setOf("-고")).variants }
    }

    @Test
    fun `a condition that names nothing is an error`() {
        for (line in listOf(
            Connective("-고", "and", notAfter = setOf("겟")),
            Connective("-고", "and", onlyAfter = setOf("있디")),
            Connective("-고", "and", colloquialAfter = setOf("-었-")),
            Prefinal("-았었/었었/였었-", "had", order = 2, countsAs = "엇"),
            Particle("이/가", "subject", ParticleCat.CASE, afterConnectives = setOf("-짖")),
        )) {
            assertThrows(GrammarException::class.java, { with(line) }, line.toString())
        }
    }

    @Test
    fun `no ending is listed twice`() {
        // One copied to start a new entry and not changed. -자 is two connectives, one of them the copula's.
        val twice = grammar.lines.groupBy { Triple(it.kind, it.pattern, it.onlyAfter) }.values.filter { it.size > 1 }
        assertTrue(twice.isEmpty(), "listed twice: $twice")
    }

    @Test
    fun `a restriction lives in its own entry alone`() {
        fun Grammar.reads(text: String) =
            KoreanAnalyzer(this).analyze(text, Fixtures.lexiconA).any { it.lemma == "먹다" && it.end == text.length }
        assertFalse(grammar.reads("먹었으러"))
        assertTrue(with(Connective("-(으)러", "in order to", usedWith = VERBS)).reads("먹었으러"))
        assertFalse(grammar.reads("먹었고 싶다"))
        assertTrue(with(Construction("-고 싶다", "want to", alsoAfter = setOf(었))).reads("먹었고 싶다"))
        assertTrue(grammar.reads("먹었어서"))
        assertFalse(with(Connective("-아/어/여서", "so", notAfter = setOf(었))).reads("먹었어서"))
    }
}
