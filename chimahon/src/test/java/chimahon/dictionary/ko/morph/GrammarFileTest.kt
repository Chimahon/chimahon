package chimahon.dictionary.ko.morph

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The `.kg` notation: every bundled line parses, and each notation unit compiles as documented. */
class GrammarFileTest {

    private fun line(text: String): GrammarLine = GrammarFile.parseLine("test.kg", 1, text)

    @Test
    fun `every bundled grammar file parses`() {
        val grammar = Grammar.fromResources()
        for (file in Grammar.FILES) {
            assertTrue(grammar.lines.any { it.source == file }, "no lines from $file")
        }
        // A cheap guard against a file silently emptied by a bad edit.
        assertTrue(grammar.lines.size > 250, "only ${grammar.lines.size} lines")
        assertTrue(grammar.facts.honSi.containsAll(listOf("계시다", "주무시다", "잡수시다")))
    }

    @Test
    fun `identical groups agree`() {
        val labels = GrammarFile.expand("-(으)ㄹ{락|랑} 말{락|랑} 하다").map { it.first }
        assertEquals(listOf("-(으)ㄹ락 말락 하다", "-(으)ㄹ랑 말랑 하다"), labels)
    }

    @Test
    fun `different groups multiply`() {
        val labels = GrammarFile.expand("-{a|b} {c|d}").map { it.first }
        assertEquals(listOf("-a c", "-a d", "-b c", "-b d"), labels)
    }

    @Test
    fun `an alternative carries its register`() {
        val variants = GrammarFile.expand("-(으)ㄹ{게|께:nonstd}")
        assertEquals(listOf("-(으)ㄹ게" to null, "-(으)ㄹ께" to Register.NONSTANDARD), variants)
    }

    @Test
    fun `an empty alternative is allowed`() {
        val labels = GrammarFile.expand("-다{가|}").map { it.first }
        assertEquals(listOf("-다가", "-다"), labels)
    }

    @Test
    fun `락 말락 하다 compiles to two variants with two open junctions each`() {
        val l = line("-(으)ㄹ{락|랑} 말{락|랑} 하다  cons  \"almost\"")
        assertEquals(2, l.variants.size)
        for (v in l.variants) {
            val junctions = v.rest.filterIsInstance<Segment.Junction>()
            // Each space may be written or not: 2 junctions × 2 spellings = 4 spacings per variant.
            assertEquals(2, junctions.size, v.label)
            assertEquals(Segment.Pred("하다"), v.rest.last(), v.label)
        }
    }

    @Test
    fun `a tilde is a junction shown without a space`() {
        val v = line("-아/어/여~빠지다  cons  \"utterly\"").variants.single()
        assertEquals(listOf(Segment.Junction, Segment.Pred("빠지다")), v.rest)
        assertEquals("-아/어/여빠지다", v.display)
    }

    @Test
    fun `a construction may end in the copula`() {
        val v = line("-고 난리(이)다  cons  \"fuss\"").variants.single()
        assertTrue(v.rest.any { it is Segment.Literal && it.text == "난리" }, v.rest.toString())
    }

    @Test
    fun `heads compile to their leads`() {
        fun piece(pattern: String) = line("$pattern  final 해 decl  \"x\"").variants.single().head.piece
        assertEquals(Piece(Lead.VOWEL, "서"), piece("-아/어/여서"))
        assertEquals(Lead.EPEN, piece("-(으)면").lead)
        assertEquals(Lead.SEU, piece("-(스)ㅂ니다").lead)
        assertEquals(Lead.PLAIN, piece("-고").lead)
        val past = line("-았/었/였-  prefinal order:2  \"past\"").variants.single().head.piece
        assertEquals(Piece(Lead.VOWEL, "", 'ㅆ'), past)
    }

    @Test
    fun `는 markers set the head marker`() {
        assertEquals(Marker.EU_N_NEUN, line("-(으)ㄴ/는데  conn 는+:었,겠  \"but\"").variants.single().head.marker)
        assertEquals(Marker.NEUN, line("-(는)군  final 해 excl  \"I see\"").variants.single().head.marker)
        assertEquals(Marker.NEUN_N, line("-(ㄴ/는)다  final 해라 decl  \"plain\"").variants.single().head.marker)
    }

    @Test
    fun `attributes parse`() {
        val l = line("-(으)오  final 하오 decl|q|imp after:었,겠 reg:archaic  \"하오체\"")
        assertEquals(Level.fromCode("하오"), l.level)
        assertEquals(setOf("decl", "q", "imp"), l.moods)
        assertEquals(Register.ARCHAIC, l.register)
        assertTrue(l.after!!.containsAll(listOf("었", "겠")))
        assertEquals("하오체", l.gloss)

        val q = line("-(ㄴ/는)다고 하다  cons contract:고하  \"says\"")
        assertTrue(q.contract)
        assertFalse(q.showContracted)
        assertTrue(line("-(ㄴ/는)다고 하다  cons contract:고하 show:contracted  \"says\"").showContracted)
    }

    @Test
    fun `요 follows the level`() {
        assertTrue(line("-아/어/여  final 해 decl  \"casual\"").takesYo)
        assertFalse(line("-(ㄴ/는)다  final 해라 decl  \"plain\"").takesYo)
        assertTrue(line("-고  conn  \"and\"").takesYo)
        assertFalse(line("-야  final 해 decl cop -요  \"casual\"").takesYo)
        assertTrue(line("-는가  final 하게 q +요  \"question\"").takesYo)
    }

    @Test
    fun `bad lines are rejected with their place`() {
        val unknown = assertThrows(GrammarParseException::class.java) { GrammarFile.parse("x.kg", "-고  conn bogus:1  \"and\"") }
        assertTrue(unknown.message!!.contains("x.kg"), unknown.message)
        assertThrows(GrammarParseException::class.java) { line("-고  conn  no closing quote") }
        assertThrows(GrammarParseException::class.java) { GrammarFile.expand("-(으)ㄹ{게|께:bogus}") }
    }

    @Test
    fun `attributes are checked against the kind and given once`() {
        val bad = listOf(
            "-고  conn decl  \"and\"", // a mood on a connective
            "-지  final 해 decl|maybe  \"right?\"", // an unknown mood
            "-고  conn 해  \"and\"", // a level on a connective
            "-지  final 해 ender  \"right?\"", // a particle attribute
            "-고  conn order:2  \"and\"", // a pre-final attribute
            "-고  conn reg:archaic reg:colloq  \"and\"", // twice
            "-고  conn after:  \"and\"", // an empty value
            "-게  final 해 noun→verb  \"do\"", // a derivation attribute
        )
        for (text in bad) assertThrows(GrammarParseException::class.java, { line(text) }, text)
    }

    @Test
    fun `a shape alone keeps a construction's default host`() {
        assertEquals(setOf(GrammarFile.STEM, "시"), line("-고 싶다  cons after:C  \"want\"").after)
        assertEquals('C', line("-고 싶다  cons after:C  \"want\"").shape)
        assertNull(line("-고 싶다  cons after:any  \"want\"").after)
    }

    @Test
    fun `after and not name a stem, a pre-final or a predicate`() {
        val base = Grammar.fromResources()
        val typo = GrammarFile.parse("x.kg", "-고  conn not:엇  \"and\"")
        assertThrows(GrammarParseException::class.java) { Grammar(base.lines + typo, base.facts) }
        val form = LexiconFile.parse("form 마 = 말다 -아/어/여요요")
        assertThrows(GrammarParseException::class.java) { Grammar(base.lines, form) }
    }

    @Test
    fun `lexicon facts parse`() {
        val facts = LexiconFile.parse(
            """
            hon-si   계시다
            class ㅂ오  *돕다 *곱다
            class ㅎ애  그렇다
            contract 지요 → 죠
            form 마 = 말다 -아/어/여
            """.trimIndent(),
        )
        assertEquals(setOf("계시다"), facts.honSi)
        assertEquals(listOf("*돕다", "*곱다"), facts.classes[StemClass.B_O])
        assertEquals(listOf(Contraction("지요", "죠")), facts.contractions)
        assertEquals(FormFact("마", "말다", listOf("-아/어/여")), facts.forms.single())
        val bad = listOf(
            "class ㄷ 듣다", // a class the shape already offers
            "class ㅂ오", // no lemmas
            "class ㅂ오 돕기", // not a predicate
            "class ㅂ오 돕다\nclass 놓 돕다", // two classes
            "exist 있", // not a predicate
            "contract 지요 죠", // no arrow
            "bogus 있다",
        )
        for (text in bad) assertThrows(GrammarParseException::class.java, { LexiconFile.parse(text) }, text)
    }

    @Test
    fun `comments and blank lines are skipped`() {
        val lines = GrammarFile.parse("x.kg", "# heading\n\n-고  conn  \"and\"  # trailing\n")
        assertEquals(1, lines.size)
        assertNull(lines.single().register)
    }
}
