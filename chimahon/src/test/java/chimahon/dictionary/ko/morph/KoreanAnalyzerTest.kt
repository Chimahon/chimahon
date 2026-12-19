package chimahon.dictionary.ko.morph

import chimahon.TermResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

/**
 * Table-driven analyzer tests (`resources/ko/cases.tsv`, `flagged.tsv`, `rejects.tsv`) over the
 * fixture dictionary. Adding an ending to the grammar means adding a row here.
 */
class KoreanAnalyzerTest {

    private val analyzer = Fixtures.analyzer

    private fun analyze(query: String, lexicon: KoreanLexicon = Fixtures.lexiconA): List<Parse> =
        analyzer.analyze(Normalized.of(query, KoreanMorphologyLookup.MAX_CHARS).text, lexicon)

    @TestFactory
    fun cases(): List<DynamicTest> = Fixtures.tsv("ko/cases.tsv").map { cols ->
        val (query, expected) = cols
        val any = cols.getOrElse(2) { "" } == "any"
        DynamicTest.dynamicTest("$query → $expected") {
            val parses = analyze(query)
            val groups = KoreanAnalyzer.group(parses)
            val message = "for $query expected $expected\n${Fixtures.dump(parses)}"
            if (any) {
                val found = groups.any { g -> g.best.summary == expected || g.alternatives.any { it.summary == expected } }
                assertTrue(found, message)
            } else {
                assertEquals(expected, groups.firstOrNull()?.best?.summary, message)
                assertEquals(query.length, groups.first().best.end, "whole query not covered\n$message")
            }
        }
    }

    @TestFactory
    fun flagged(): List<DynamicTest> = Fixtures.tsv("ko/flagged.tsv").map { (query, lemma, flag) ->
        DynamicTest.dynamicTest("$query → $lemma [$flag]") {
            val parses = analyze(query)
            val hit = parses.any { it.lemma == lemma && it.end == query.length && it.flags.any { f -> f.label == flag } }
            assertTrue(hit, "for $query expected $lemma flagged $flag\n${Fixtures.dump(parses)}")
        }
    }

    @TestFactory
    fun rejects(): List<DynamicTest> = Fixtures.tsv("ko/rejects.tsv").map { cols ->
        val (query, lemma) = cols
        val standardOnly = cols.getOrElse(2) { "" } == "standard"
        DynamicTest.dynamicTest("$query ✗ $lemma") {
            val parses = analyze(query)
            val bad = parses.filter { it.lemma == lemma && it.end == query.length && (!standardOnly || it.flags.isEmpty()) }
            assertTrue(bad.isEmpty(), "for $query $lemma must not be read\n${Fixtures.dump(bad)}")
        }
    }

    @Test
    fun `fusion notes show the contraction and the 세요 fusion`() {
        val gandaedo = analyze("간대도").first()
        assertEquals("다고 해도 → 대도", gandaedo.parts.first().note)
        val gaseyo = analyze("가세요").first()
        assertEquals("시+어요 → 세요", gaseyo.parts.last().note)
    }

    @Test
    fun `show contracted keeps a contraction as one part`() {
        val base = Grammar.default
        val lines = base.lines.map { if (it.pattern == "-(ㄴ/는)다고 하다") it.copy(showContracted = true) else it }
        val contracted = KoreanAnalyzer(Grammar(lines, base.facts))
        val p = contracted.analyze("간대도", Fixtures.lexiconA).first { it.lemma == "가다" && it.end == 3 }
        assertTrue(p.labels.none { it.contains("하다") }, p.summary)
        assertTrue(p.labels.last().endsWith("대도"), p.summary)
        assertEquals("다고 해도 → 대도", p.parts.last().note)
        // The default grammar shows the full construction.
        assertEquals("가다 + -(ㄴ/는)다고 하다 + -아/어/여도", analyze("간대도").first().summary)
    }

    @Test
    fun `a lemma whose rules give no part of speech ranks after one whose rules do`() {
        // 거다 is only an archaic ending and a dialect adverb; 거 (것) is a noun by its rules.
        assertEquals("거", KoreanAnalyzer.group(analyze("거라고")).first().lemma)
        // A bare dictionary has no rules at all, so nothing changes there.
        assertTrue(KoreanAnalyzer.group(Fixtures.analyzer.analyze("거라고", Fixtures.lexiconB)).any { it.lemma == "거다" })
    }

    @Test
    fun `a noun with only 요 ranks after a predicate reading`() {
        val lexicon = Fixtures.lexiconA.with("가세" to setOf(Pos.NOUN)).with("마세" to setOf(Pos.NOUN))
        assertEquals("가다 + -(으)시- + -아/어/여요", Fixtures.analyzer.analyze("가세요", lexicon).first().summary)
        assertEquals("말다 + -(으)시- + -아/어/여요", Fixtures.analyzer.analyze("마세요", lexicon).first().summary)
        assertEquals("학교 + 요", analyze("학교요").first().summary)
    }

    @Test
    fun `each part names the allomorph the word used`() {
        fun forms(query: String, lexicon: KoreanLexicon = Fixtures.lexiconA) =
            Fixtures.analyzer.analyze(query, lexicon).first().parts.map { it.form }
        val lexicon = Fixtures.lexiconA.with("아름답다" to setOf(Pos.ADJ))
        assertEquals(listOf("-었-", "-다고 하다", "-더-", "-ㄴ데"), forms("아름다웠다던데", lexicon))
        assertEquals(listOf("-ㄴ다고 하다", "-여도"), forms("간대도"))
        assertEquals(listOf("-시-", "-어요"), forms("가세요"))
        assertEquals(listOf("-어 버리다", "-었-", "-습니다"), forms("먹어버렸습니다"))
        assertEquals(listOf("-어만 가다"), forms("잊어만 가다"))
        assertEquals(listOf("(이)", "-ㄴ데"), forms("친군데"))
        assertEquals(listOf("에서", "도"), forms("학교에서도"))
        assertEquals(listOf("-으면"), forms("먹으면"))
        assertEquals(listOf("-여서"), forms("해서"))
        assertEquals(listOf("가"), forms("내가"))
        assertEquals(listOf("-아요"), forms("마요"))
    }

    @Test
    fun `the allomorph follows the stem as the dictionary spells it`() {
        fun forms(query: String, lemma: String) =
            Fixtures.analyzer.analyze(query, Fixtures.lexiconA).first { it.lemma == lemma }.parts.map { it.form }
        assertEquals(listOf("-으면"), forms("누우면", "눕다"))
        assertEquals(listOf("-은"), forms("고운", "곱다"))
        assertEquals(listOf("-으면"), forms("빨가면", "빨갛다"))
        assertEquals(listOf("-은"), forms("하얀", "하얗다"))
        assertEquals(listOf("-으면"), forms("들으면", "듣다"))
        assertEquals(listOf("-으면"), forms("나으면", "낫다"))
        assertEquals(listOf("-면"), forms("알면", "알다"))
    }

    @Test
    fun `a spelling contraction is noted where it starts and maps back onto the written text`() {
        val p = analyze("먹죠").first { it.lemma == "먹다" }
        assertEquals("먹다 + -지 + 요", p.summary)
        assertEquals(listOf("지요 → 죠", null), p.parts.map { it.note })
        assertEquals(2, p.end)
        assertEquals(2, p.parts.last().end)
    }

    @Test
    fun `the match length is the span of the longest card`() {
        val lexicon = Fixtures.lexiconA
        val dictionary = { term: String ->
            if (lexicon.has(term)) arrayOf(TermResult(term, term, "", emptyArray(), emptyArray(), emptyArray())) else emptyArray()
        }
        for (query in listOf("먹어버렸습니다 그리고", "친군데", "었습니다", "학교에서도 갔다", "간대도", "잊어만 가다")) {
            val input = Normalized.of(query, KoreanMorphologyLookup.MAX_CHARS)
            val groups = KoreanAnalyzer.group(analyze(query))
            val cards = KoreanMorphologyLookup.results(groups, input, query, lexicon, 20, dictionary)
            val end = KoreanMorphologyLookup.matchEnd(groups, lexicon)
            assertEquals(cards.maxOfOrNull { it.matched.length } ?: 0, end?.let(input::originalEnd) ?: 0, query)
        }
    }

    @Test
    fun `the breakdown carries the analyzer's own labels`() {
        val breakdown = KoreanMorphologyLookup.breakdown(analyze("친군데").first(), emptyList(), Fixtures.lexiconA)
        assertEquals("친구", breakdown.lemma)
        val copula = breakdown.parts.first()
        assertEquals("(이)", copula.form)
        assertTrue(copula.unwritten)
        assertTrue("not written after a vowel" in copula.notes, copula.notes.toString())
        assertTrue(breakdown.tags.any { it.label == "colloquial" && it.category == "style" }, breakdown.tags.toString())
    }

    @Test
    fun `a contraction is spelled out in full and nothing else is`() {
        fun full(query: String, lexicon: KoreanLexicon = Fixtures.lexiconA) = Fixtures.analyzer.analyze(query, lexicon).first().full
        val lexicon = Fixtures.lexiconA.with("아름답다" to setOf(Pos.ADJ))
        assertEquals("아름다웠다고 하던데", full("아름다웠다던데", lexicon))
        assertEquals("간다고 해도", full("간대도"))
        assertEquals("간다고 하지", full("간다 하지"))
        assertEquals(null, full("먹어버렸습니다"))
        assertEquals(null, full("간다고 해도"))
        val parse = Fixtures.analyzer.analyze("간대도", Fixtures.lexiconA).first()
        val breakdown = KoreanMorphologyLookup.breakdown(parse, emptyList(), Fixtures.lexiconA)
        assertEquals("간다고 해도", breakdown.fullForm)
        assertEquals(listOf("-ㄴ다고 하다", "-여도"), breakdown.parts.map { it.form })
    }

    @Test
    fun `a stem whose vowel fused with the ending counts as written`() {
        // The dictionary may hold a noun spelled like the conjugated form (봐, a song title; 해, the sun).
        val lexicon = Fixtures.lexiconA.with("봐" to setOf(Pos.NOUN)).with("해" to setOf(Pos.NOUN))
        assertEquals("보다 + -아/어/여도", Fixtures.analyzer.analyze("봐도", lexicon).first().summary)
        assertEquals("하다 + -아/어/여서", Fixtures.analyzer.analyze("해서", lexicon).first().summary)
        // Or spelled like the stem and the ending's first syllable (없어, a song title).
        val withNoun = Fixtures.lexiconA.with("없어" to setOf(Pos.NOUN))
        assertEquals("없다 + -아/어/여서", Fixtures.analyzer.analyze("없어서", withNoun).first().summary)
        // A stem that changed its own consonant still ranks after one written as is: 들다 before 듣다.
        val lemmas = KoreanAnalyzer.group(analyze("들어서").filter { it.end == 3 }).map { it.lemma }
        assertTrue(lemmas.indexOf("들다") < lemmas.indexOf("듣다"), lemmas.toString())
    }

    @Test
    fun `a headword the evidence says is no predicate starts no predicate`() {
        // 아다 is only an ending and a place name in OPENDICT; 아는 is 알다 + -는.
        val parses = Fixtures.analyzer.analyze("아는", Fixtures.lexiconA.with("아다" to setOf(Pos.NOUN)))
        assertTrue(parses.none { it.root == RootType.PREDICATE && it.lemma == "아다" }, Fixtures.dump(parses))
        assertEquals("알다 + -는", parses.first { it.root == RootType.PREDICATE }.summary)
    }

    @Test
    fun `a stem written as is ranks before one a sound change rewrote`() {
        // 가는: 가다 + -는 before 가늘다 / 갈다 + -(으)ㄴ/-는, whose ㄹ dropped.
        assertEquals("가다 + -는", analyze("가는").first().summary)
        // 들어서: the compound 들어서다 is written whole; 들다 before 듣다, whose ㄷ became ㄹ.
        val lemmas = KoreanAnalyzer.group(analyze("들어서").filter { it.end == 3 }).map { it.lemma }
        assertTrue(lemmas.indexOf("들다") < lemmas.indexOf("듣다"), lemmas.toString())
    }

    @Test
    fun `a predicate's dictionary form takes no particle`() {
        val lexicon = Fixtures.lexiconA.with("있다" to setOf(Pos.ADJ, Pos.VERB))
        val parses = Fixtures.analyzer.analyze("있다는", lexicon)
        assertTrue(parses.none { it.root == RootType.NOUN && it.lemma == "있다" }, Fixtures.dump(parses))
        assertEquals("있다 + -(ㄴ/는)다고 하다 + -는", parses.first { it.end == 3 }.summary)
    }

    @Test
    fun `the hidden copula is marked unwritten`() {
        val p = analyze("친군데").first { it.lemma == "친구" }
        val copula = p.parts.single { it.isCopula }
        assertTrue(copula.unwritten)
    }

    @Test
    fun `a compound headword ranks before its decomposition`() {
        val groups = KoreanAnalyzer.group(analyze("높아지셨더군요"))
        assertEquals("높아지다", groups.first().lemma)
        assertTrue(groups.any { it.lemma == "높다" })
    }

    @Test
    fun `the derived reading appears only when no headword covers the word`() {
        val withHeadword = analyze("마음껏")
        assertTrue(withHeadword.first().exact)
        val derived = analyze("마음껏", Fixtures.lexiconA.without("마음껏"))
        assertEquals("마음 + -껏", derived.first().summary)
        assertTrue(Flag.DERIVED in derived.first().flags)
    }

    @Test
    fun `an exact headword match carries no breakdown`() {
        val groups = KoreanAnalyzer.group(analyze("먹다"))
        assertTrue(groups.first().best.exact)
    }
}
