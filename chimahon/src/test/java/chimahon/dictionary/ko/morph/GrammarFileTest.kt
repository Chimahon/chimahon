package chimahon.dictionary.ko.morph

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The `.kg` notation: every bundled line parses, and each notation unit compiles as documented. */
class GrammarFileTest {

    /** One entry under a section header. */
    private fun line(section: String, entry: String): GrammarLine = GrammarFile.parse("test.kg", "$section\n$entry").single()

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
        val labels = GrammarFile.expand("-(으)ㄹ{락|랑} 말{락|랑} 하다").map { it.text }
        assertEquals(listOf("-(으)ㄹ락 말락 하다", "-(으)ㄹ랑 말랑 하다"), labels)
    }

    @Test
    fun `different groups multiply`() {
        val labels = GrammarFile.expand("-{a|b} {c|d}").map { it.text }
        assertEquals(listOf("-a c", "-a d", "-b c", "-b d"), labels)
    }

    @Test
    fun `an alternative carries its register`() {
        val variants = GrammarFile.expand("-(으)ㄹ{게|께:nonstandard}")
        assertEquals(listOf("-(으)ㄹ게" to null, "-(으)ㄹ께" to Register.NONSTANDARD), variants.map { it.text to it.register })
        // A tagged option is a spelling of the first: it shows the first, with a note.
        assertEquals(listOf("-(으)ㄹ게", "-(으)ㄹ게"), variants.map { it.label })
        assertEquals("께 for 게", variants[1].note)
    }

    @Test
    fun `an empty alternative is allowed`() {
        val labels = GrammarFile.expand("-다{가|}").map { it.text }
        assertEquals(listOf("-다가", "-다"), labels)
    }

    @Test
    fun `락 말락 하다 compiles to two variants with two open junctions each`() {
        val l = line("[construction]", "-(으)ㄹ{락|랑} 말{락|랑} 하다  almost")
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
        val v = line("[construction]", "-아/어/여~빠지다  utterly").variants.single()
        assertEquals(listOf(Segment.Junction, Segment.Pred("빠지다")), v.rest)
        assertEquals("-아/어/여빠지다", v.display)
    }

    @Test
    fun `a construction may end in the copula`() {
        val v = line("[construction]", "-고 난리(이)다  fuss").variants.single()
        assertTrue(v.rest.any { it is Segment.Literal && it.text == "난리" }, v.rest.toString())
    }

    @Test
    fun `heads compile to their leads`() {
        fun piece(pattern: String) = line("[final] [해체]", "$pattern  x").variants.single().head.piece
        assertEquals(Piece(Lead.VOWEL, "서"), piece("-아/어/여서"))
        assertEquals(Lead.EPEN, piece("-(으)면").lead)
        assertEquals(Lead.SEU, piece("-(스)ㅂ니다").lead)
        assertEquals(Lead.PLAIN, piece("-고").lead)
        val past = line("[pre-final]", "-았/었/였-  past  [order 2]").variants.single().head.piece
        assertEquals(Piece(Lead.VOWEL, "", 'ㅆ'), past)
    }

    @Test
    fun `는 markers set the head marker`() {
        assertEquals(Marker.EU_N_NEUN, line("[connective]", "-(으)ㄴ/는데  but  [는 form after -었- -겠-]").variants.single().head.marker)
        assertEquals(Marker.NEUN, line("[final] [해체]", "-(는)군  I see").variants.single().head.marker)
        assertEquals(Marker.NEUN_N, line("[final] [해라체]", "-(ㄴ/는)다  plain").variants.single().head.marker)
    }

    @Test
    fun `tags parse`() {
        val l = line("[final] [하오체]", "-(으)오  하오 style, (formal)  [after -었- -겠-]  [archaic]")
        assertEquals(Level.HAO, l.level)
        assertEquals(Register.ARCHAIC, l.register)
        assertEquals(setOf("었", "겠"), l.after)
        assertEquals("하오 style, (formal)", l.gloss)

        val q = line("[construction]", "-(ㄴ/는)다고 하다  says  [quotative]")
        assertTrue(q.contract)
        assertFalse(q.showContracted)
        assertTrue(line("[construction]", "-(ㄴ/는)다고 하다  says  [quotative]  [show contracted]").showContracted)

        val p = line("[particle] [conjunctive]", "와/과  and  [vowel form first]")
        assertEquals(ParticleCat.CONJ, p.particleCat)
        assertTrue(p.vowelFirst)
        assertEquals(2, line("[particle] [vocative]", "아/야  calling  [nouns of 2+ syllables]").minHostSyllables)

        val d = line("[suffix]", "-시키다  make do  [makes verbs]  [expects X하다]")
        assertEquals(setOf(Cat.VERB), d.derivTo)
        assertEquals("하다", d.prefer)
    }

    @Test
    fun `a suffix conjugates as its shape usually does`() {
        fun cls(suffix: String) = line("[suffix]", "$suffix  x  [makes adjectives]").derivClass
        assertEquals(StemClass.HA, cls("-하다"))
        assertEquals(StemClass.HA, cls("-당하다"))
        assertEquals(StemClass.REGULAR, cls("-되다"))
        assertEquals(StemClass.B_WU, cls("-답다"))
        assertEquals(StemClass.B_WU, cls("-스럽다"))
        assertNull(cls("-껏"))
    }

    @Test
    fun `a section sets the defaults and an entry overrides them`() {
        val lines = GrammarFile.parse(
            "test.kg",
            """
            [final] [해체] [verbs]
            -지  right?
            -(으)ㄴ/는걸  you know  [adjectives]  [있다/없다]  [takes 요]
            [connective]
            -고  and
            """.trimIndent(),
        )
        assertEquals(setOf(Cat.VERB), lines[0].hostCats)
        assertEquals(setOf(Cat.ADJ, Cat.EXIST), lines[1].hostCats)
        assertEquals(Level.HAE, lines[1].level)
        // A new header replaces the whole previous one.
        assertEquals(Kind.CONN, lines[2].kind)
        assertEquals(emptySet<Cat>(), lines[2].hostCats)
        assertNull(lines[2].level)
    }

    @Test
    fun `요 follows the level`() {
        assertTrue(line("[final] [해체]", "-아/어/여  casual").takesYo)
        assertFalse(line("[final] [해라체]", "-(ㄴ/는)다  plain").takesYo)
        assertTrue(line("[connective]", "-고  and").takesYo)
        assertFalse(line("[final] [해체] [copula only]", "-야  casual  [no 요]").takesYo)
        assertTrue(line("[final] [하게체]", "-는가  question  [takes 요]").takesYo)
    }

    @Test
    fun `bad lines are rejected with their place`() {
        val unknown = assertThrows(GrammarParseException::class.java) { GrammarFile.parse("x.kg", "[connective]\n-고  and  [bogus]") }
        assertTrue(unknown.message!!.contains("x.kg:2"), unknown.message)
        assertThrows(GrammarParseException::class.java) { GrammarFile.parse("x.kg", "-고  and") } // no section
        assertThrows(GrammarParseException::class.java) { line("[connective]", "-고 and") } // one space
        assertThrows(GrammarParseException::class.java) { line("[connective]", "-고") } // no gloss
        assertThrows(GrammarParseException::class.java) { line("[connective]", "-고  and [verbs") }
        assertThrows(GrammarParseException::class.java) { GrammarFile.expand("-(으)ㄹ{게|께:bogus}") }
    }

    @Test
    fun `tags are checked against the kind and given once`() {
        val bad = listOf(
            "[connective] [해체]" to "-고  and", // a level on a connective
            "[final] [해체]" to "-지  right?  [after sentence enders]", // a particle tag
            "[connective]" to "-고  and  [order 2]", // a pre-final tag
            "[connective]" to "-고  and  [archaic]  [colloquial]", // twice
            "[connective]" to "-고  and  [after]", // no value
            "[connective]" to "-고  and  [after -엇-x]", // not a pre-final form
            "[final] [해체]" to "-게  do  [makes verbs]", // a derivation tag
            "[particle]" to "도  also", // no category
            "[pre-final]" to "-겠-  will", // no order
            "[suffix]" to "-답다  like", // no [makes …]
            "[suffix]" to "-ㅂ다  like  [makes verbs]", // not syllables
            "[final]" to "-지  right?  [verbs]  [verbs]", // twice
        )
        for ((section, entry) in bad) {
            assertThrows(GrammarParseException::class.java, { line(section, entry) }, "$section / $entry")
        }
    }

    @Test
    fun `a shape alone keeps a construction's default host`() {
        assertEquals(setOf(GrammarFile.STEM, "시"), line("[construction]", "-고 싶다  want  [after a consonant]").after)
        assertEquals('C', line("[construction]", "-고 싶다  want  [after a consonant]").shape)
        assertNull(line("[construction]", "-고 싶다  want  [after anything]").after)
    }

    @Test
    fun `after and not name a stem, a pre-final or a predicate`() {
        val base = Grammar.fromResources()
        val typo = GrammarFile.parse("x.kg", "[connective]\n-고  and  [not after -엇-]")
        assertThrows(GrammarParseException::class.java) { Grammar(base.lines + typo, base.facts) }
        val form = LexiconFile.parse("[forms]\n마 = 말다 -아/어/여요요")
        assertThrows(GrammarParseException::class.java) { Grammar(base.lines, form) }
    }

    @Test
    fun `a misspelled condition is an error, not a rule that never applies`() {
        val base = Grammar.fromResources()
        for (entry in listOf(
            "[connective]\n-고  and  [colloquial after -엇-]",
            "[pre-final]\n-았었/었었/였었-  had  [order 2]  [like -엇-]",
            "[particle] [case]\n이/가  subject  [also after -짖]",
        )) {
            assertThrows(GrammarParseException::class.java, { Grammar(base.lines + GrammarFile.parse("x.kg", entry), base.facts) }, entry)
        }
        for ((section, entry) in listOf(
            "[pre-final] [order 2]" to "-았었/었었/였었-  had  [like -었- -겠-]",
            "[particle] [case]" to "이/가  subject  [also after 지]",
            "[connective]" to "-고  and  [also after -지]",
            "[adnominal]" to "-는  that  [used as a noun]",
        )) {
            assertThrows(GrammarParseException::class.java, { line(section, entry) }, "$section / $entry")
        }
    }

    @Test
    fun `a restriction lives in its line alone`() {
        fun read(file: String) = Grammar::class.java.classLoader!!.getResourceAsStream("ko/grammar/$file")!!
            .use { it.readBytes().toString(Charsets.UTF_8) }
        fun covers(q: String, edit: (String) -> String): Boolean {
            val lines = Grammar.FILES.flatMap { f -> GrammarFile.parse(f, read(f).lineSequence().joinToString("\n", transform = edit)) }
            val analyzer = KoreanAnalyzer(Grammar(lines, Grammar.default.facts))
            return analyzer.analyze(q, Fixtures.lexiconA).any { it.lemma == "먹다" && it.end == q.length }
        }
        val notAfter = Regex("\\s*\\[not after [^]]*]")
        for ((q, pattern) in listOf("먹었으러" to "-(으)러", "먹었읍시다" to "-(으)ㅂ시다", "먹었은" to "-(으)ㄴ")) {
            assertFalse(covers(q) { it }, q)
            assertTrue(covers(q) { if (it.startsWith("$pattern ")) it.replace(notAfter, "") else it }, "$q without the tag")
        }
        // And the other way round.
        assertTrue(covers("먹었어서") { it })
        assertFalse(covers("먹었어서") { if (it.startsWith("-아/어/여서 ")) it.replace("[colloquial after", "[not after") else it })
    }

    @Test
    fun `lexicon facts parse`() {
        val facts = LexiconFile.parse(
            """
            [honorific 시]
            계시다
            [conjugates like 돕다]
            *돕다
            *곱다
            [conjugates like 이렇다]
            그렇다
            [contractions]
            지요 → 죠
            [forms]
            마 = 말다 -아/어/여
            """.trimIndent(),
        )
        assertEquals(setOf("계시다"), facts.honSi)
        assertEquals(listOf("*돕다", "*곱다"), facts.classes[StemClass.B_O])
        assertEquals(listOf("그렇다"), facts.classes[StemClass.H_AE])
        assertEquals(listOf(Contraction("지요", "죠")), facts.contractions)
        assertEquals(FormFact("마", "말다", listOf("-아/어/여")), facts.forms.single())
        val bad = listOf(
            "[conjugates like 듣다]\n듣다", // a class the shape already offers
            "[conjugates like 돕다]\n돕기", // not a predicate
            "[conjugates like 돕다]\n돕다\n[conjugates like 놓다]\n돕다", // two classes
            "[existential]\n있", // not a predicate
            "[contractions]\n지요 죠", // no arrow
            "[bogus]\n있다",
            "있다", // no section
        )
        for (text in bad) assertThrows(GrammarParseException::class.java, { LexiconFile.parse(text) }, text)
    }

    @Test
    fun `comments and blank lines are skipped`() {
        val lines = GrammarFile.parse("x.kg", "# heading\n\n[connective]  # the section\n-고  and  # trailing\n")
        assertEquals(1, lines.size)
        assertEquals("and", lines.single().gloss)
        assertNull(lines.single().register)
    }
}
