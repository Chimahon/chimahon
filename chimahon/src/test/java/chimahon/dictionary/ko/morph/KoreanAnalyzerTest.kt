package chimahon.dictionary.ko.morph

import chimahon.MorphemeAlternative
import chimahon.MorphemeBreakdown
import chimahon.MorphemePart
import chimahon.dictionary.morph.Lexicon
import chimahon.dictionary.morph.Pos
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

/**
 * Table-driven analyzer tests (`resources/ko/cases.tsv`, `flagged.tsv`, `rejects.tsv`) over the
 * fixture dictionary. Adding an ending to the grammar means adding a row here.
 */
class KoreanAnalyzerTest {

    private val analyzer = Fixtures.analyzer

    private fun analyze(query: String, lexicon: Lexicon = Fixtures.lexiconA): List<KoreanParse> =
        analyzer.analyze(Normalized.of(query).text, lexicon)

    @ParameterizedTest
    @MethodSource("cases")
    fun `cases read as expected`(row: List<String>) {
        val (query, expected) = row
        val parses = analyze(query)
        val groups = KoreanAnalyzer.group(parses)
        val message = "for $query expected $expected\n${Fixtures.dump(parses)}"
        if (row.getOrNull(2) == "any") {
            val found = groups.any { g -> g.best.summary == expected || g.alternatives.any { it.summary == expected } }
            assertTrue(found, message)
        } else {
            assertEquals(expected, groups.firstOrNull()?.best?.summary, message)
            assertEquals(query.length, groups.first().best.end, "whole query not covered\n$message")
        }
    }

    @ParameterizedTest
    @MethodSource("flagged")
    fun `unusual readings are flagged`(row: List<String>) {
        val (query, lemma, flag) = row
        val parses = analyze(query)
        val hit = parses.any { it.lemma == lemma && it.end == query.length && Flag.valueOf(flag) in it.flags }
        assertTrue(hit, "for $query expected $lemma flagged $flag\n${Fixtures.dump(parses)}")
    }

    @ParameterizedTest
    @MethodSource("rejects")
    fun `wrong readings are rejected`(row: List<String>) {
        val (query, lemma) = row
        val standardOnly = row.getOrNull(2) == "standard"
        val bad = analyze(query)
            .filter { it.lemma == lemma && it.end == query.length && (!standardOnly || it.flags.isEmpty()) }
        assertTrue(bad.isEmpty(), "for $query $lemma must not be read\n${Fixtures.dump(bad)}")
    }

    @Test
    fun `an ending of two kinds keeps both readings, the more common first`() {
        // -게: the connective "so that" before the 하게체 command; -자: "let's" and "as soon as".
        for ((query, first) in listOf("먹게" to Kind.CONN, "가자" to Kind.FINAL)) {
            val kinds = analyze(query).filter { it.end == query.length && it.parts.size == 1 }.map { it.parts.single().kind }
            assertEquals(first, kinds.first(), query)
            assertEquals(setOf(Kind.CONN, Kind.FINAL), kinds.toSet(), query)
        }
    }

    @Test
    fun `the card lists the other kind of an ending as an alternative`() {
        for (query in listOf("먹게", "가자")) {
            val group = KoreanAnalyzer.group(analyze(query)).first { it.best.end == query.length }
            val kinds = (listOf(group.best) + group.alternatives).filter { it.parts.size == 1 }.map { it.parts.single().kind }
            assertEquals(setOf(Kind.CONN, Kind.FINAL), kinds.toSet(), query)
        }
    }

    @Test
    fun `an alternative written like the first reading says what it is`() {
        fun told(query: String): List<List<String>> {
            val group = KoreanAnalyzer.group(analyze(query)).first { it.best.end == query.length }
            val breakdown = KoreanMorphologyLookup.breakdown(group.best, group.alternatives, Fixtures.lexiconA)
            return breakdown.alternatives.map { alt -> breakdown.sameFormOtherPart(alt).map { it.kind } }
        }
        assertEquals(listOf("final ending"), told("먹게").first { it.isNotEmpty() })
        assertEquals(listOf("connective ending"), told("가자").first { it.isNotEmpty() })
        // Spelled apart, the forms already tell the readings apart.
        val best = MorphemeBreakdown("먹다", listOf(MorphemePart("-게", kind = "connective ending", gloss = "so that")), emptyList())
        val other = MorphemeAlternative(listOf(MorphemePart("-거라", kind = "final ending", gloss = "do …")), emptyList())
        assertEquals(emptyList<MorphemePart>(), best.sameFormOtherPart(other))
    }

    @Test
    fun `the first word outweighs a reading that needs the next one`() {
        val firstWords = listOf(
            "비가 오는" to "비 + 이/가",
            "내가 할" to "나 + 이/가",
            "때도 있고" to "때 + 도",
            "나는 한 번도" to "나 + 은/는",
            "세 가지" to "세",
            "왜 내가" to "왜",
            "막걸리가 없다" to "막걸리 + 이/가",
            "얘기 시작해" to "얘기",
            "보러 왔다" to "보다 + -(으)러",
            "떠도는 대기" to "떠돌다 + -는",
            "그러다 한 번" to "그러다",
            "보다 한 층 더" to "보다",
            "가다 해가 졌다" to "가다",
        )
        for ((query, expected) in firstWords) {
            val parses = analyze(query)
            assertEquals(expected, parses.first().summary, "$query\n${Fixtures.dump(parses)}")
        }
    }

    @Test
    fun `a long headword is found past the words that are parsed`() {
        val word = "가격 상한 규제 방식"
        assertEquals(word, analyze(word, FixtureLexicon.of(word)).first().lemma)
    }

    @Test
    fun `without parts of speech a word shaped like a predicate is read as one first`() {
        fun best(query: String) = analyzer.analyze(query, FixtureLexicon.of("있다", "좋다", "아프다", "바다")).first { it.end == query.length }
        for ((query, lemma) in listOf("있다는" to "있다", "좋다는" to "좋다", "아프다는" to "아프다")) {
            assertEquals("$lemma + -(ㄴ/는)다고 하다 + -는", best(query).summary)
        }
        assertEquals("바다 + 은/는", best("바다는").summary)
    }

    @Test
    fun `a part links the spelling its card shows`() {
        val endings = arrayOf("-았-", "-었-", "-였-", "-다", "-ㄴ다", "-는다", "-아서", "-어서", "-여서").map { it to emptySet<Pos>() }.toTypedArray()
        val lexicon = Fixtures.lexiconA.with(*endings)
        fun links(query: String) = KoreanMorphologyLookup.breakdown(analyze(query, lexicon).first(), emptyList(), lexicon).parts.map { it.lookup }
        assertEquals(listOf("-였-", "-다"), links("했다"))
        assertEquals(listOf("-었-", "-다"), links("먹었다"))
        assertEquals(listOf("-ㄴ다"), links("간다"))
        assertEquals(listOf("-여서"), links("해서"))
    }

    @Test
    fun `the card says what a respelling stands for`() {
        fun notes(query: String) = KoreanMorphologyLookup.breakdown(analyze(query).first(), emptyList(), Fixtures.lexiconA).parts.flatMap { it.notes }
        assertTrue(notes("할꺼야").any { "꺼 for 거" in it }, notes("할꺼야").toString())
        assertTrue(notes("가려구").any { "구 for 고" in it }, notes("가려구").toString())
        // A standard contraction needs no remark.
        assertEquals(emptyList<String>(), notes("했다"))
    }

    @Test
    fun `a contracted particle never stands for an ending spelled the same`() {
        assertTrue(analyze("가면").none { it.parts.any { p -> p.line?.shortFor != null } }, Fixtures.dump(analyze("가면")))
        // It stays where nothing else reads the word: 먹곤 is 먹고 + ㄴ.
        assertTrue(analyze("먹곤").any { it.end == 2 && it.parts.last().line?.shortFor != null })
    }

    @Test
    fun `laughter after a word is not read into its last syllable`() {
        // ㅋ after 좋아 stays a letter of its own; 좋앜 is 좋아 with an expressive ㅋ.
        assertEquals("좋다 + -아/어/여", analyze("좋아ㅋㅋ").first().summary)
        assertEquals(2, analyze("좋아ㅋㅋ").first().end)
        assertEquals("좋다 + -아/어/여", analyze("좋앜ㅋㅋ").first().summary)
    }

    @Test
    fun `a respelling is noted and shows the standard spelling`() {
        val part = analyze("할꺼야").first().parts.first()
        assertEquals("-(으)ㄹ 거(이)다", part.label)
        assertTrue(part.note?.contains("꺼 for 거") == true, part.note)
        val gu = analyze("가려구").first().parts.single()
        assertEquals("-(으)려고", gu.label)
        assertTrue(gu.note?.contains("구 for 고") == true, gu.note)
    }

    @Test
    fun `fusion notes show the contraction and the 세요 fusion`() {
        val gandaedo = analyze("간대도").first()
        assertEquals("다고 해도 → 대도", gandaedo.parts.first().note)
        val gaseyo = analyze("가세요").first()
        assertEquals("시+어요 → 세요", gaseyo.parts.last().note)
    }

    @Test
    fun `a contraction is shown as the full construction`() {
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
        fun forms(query: String, lexicon: Lexicon = Fixtures.lexiconA) =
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
        fun full(query: String, lexicon: Lexicon = Fixtures.lexiconA) = Fixtures.analyzer.analyze(query, lexicon).first().full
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
    fun `게 says it is 것이, and 걸로 has its own form of 로`() {
        fun breakdown(query: String) =
            KoreanMorphologyLookup.breakdown(analyze(query).first(), emptyList(), Fixtures.lexiconA)
        for ((query, full) in listOf("게" to "것이", "이게" to "이것이", "하는 게 아니야" to "하는 것이 아니야")) {
            val breakdown = breakdown(query)
            assertTrue("special contraction of 것이" in breakdown.parts.first().notes, breakdown.toString())
            assertEquals(full, breakdown.fullForm)
        }
        for ((query, form) in listOf("걸로" to "ㄹ로", "이걸로" to "ㄹ로", "뭘로" to "ㄹ로", "걸로서" to "ㄹ로서")) {
            val breakdown = breakdown(query)
            assertEquals(form, breakdown.parts.first().form)
            assertTrue("form of 로 after 거, 뭐, 무어" in breakdown.parts.first().notes, breakdown.toString())
            assertEquals(null, breakdown.fullForm)
        }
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
        assertTrue(lemmas.containsAll(listOf("들다", "듣다")), lemmas.toString())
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

    companion object {
        @JvmStatic
        fun cases() = Fixtures.tsv("ko/cases.tsv")

        @JvmStatic
        fun flagged() = Fixtures.tsv("ko/flagged.tsv")

        @JvmStatic
        fun rejects() = Fixtures.tsv("ko/rejects.tsv")
    }

    // ---- dictionaries of a few words -----------------------------------------------------------

    private val verb = setOf(Pos.VERB)
    private val noun = setOf(Pos.NOUN)

    private fun best(query: String, lexicon: Lexicon) = Fixtures.analyzer.analyze(query, lexicon).firstOrNull()?.summary

    @Test
    fun `only an ending or particle is respelled, never the word itself`() {
        val lexicon = FixtureLexicon.of("입고", "고두", "투고", "고역")
        for (query in listOf("입구에", "구두를", "투구를", "구역")) assertEquals(null, best(query, lexicon), query)
        // 입구는 is 입고는 only where the dictionary has no 입구.
        assertEquals("입다 + -고 + 은/는", best("입구는", FixtureLexicon.of("입다")))
        assertEquals("입구 + 은/는", best("입구는", FixtureLexicon.of("입다", "입구")))
        // 두 개: a word of its own is no 도.
        assertEquals("두", best("두 개", FixtureLexicon.of("두")))
    }

    @Test
    fun `께 is a particle after a person and a misspelled 게 after a verb`() {
        val lexicon = FixtureLexicon.of("하다", "할", "어머니")
        assertEquals("어머니 + 께 + 요", best("어머니께요", lexicon))
        val readings = Fixtures.analyzer.analyze("할께요", lexicon).filter { it.end == 3 }.map { it.summary }
        assertEquals("하다 + -(으)ㄹ게 + 요", readings.first())
        assertTrue("할 + 께 + 요" in readings, readings.toString())
    }

    @Test
    fun `게 after 거 and its compounds needs no 것 in the dictionary`() {
        for ((query, word) in listOf("게" to "거", "이게" to "이거", "그게" to "그거", "저게" to "저거")) {
            assertEquals("$word + 이/가", best(query, FixtureLexicon.of(word)), query)
        }
        assertEquals("이것 + 이/가", best("이게", FixtureLexicon.of("이것")))
        // 거 and 것 are two words: 이건 is 이거 + ㄴ, whatever 이것 is.
        assertEquals(null, best("이건", FixtureLexicon.of("이것")))
        assertEquals(null, best("제게", FixtureLexicon.of("제거")))
    }

    @Test
    fun `파란 and 파래 are forms of 파랗다`() {
        val lexicon = FixtureLexicon.of("파랗다", "퍼렇다")
        for ((query, lemma) in listOf("파란" to "파랗다", "파래" to "파랗다", "퍼런" to "퍼렇다", "퍼레" to "퍼렇다")) {
            assertEquals(lemma, Fixtures.analyzer.analyze(query, lexicon).first().lemma, query)
        }
    }

    @Test
    fun `않다 is as much a verb as the word before it`() {
        for (query in listOf("예쁘지 않다고 했다", "먹고 싶지 않다고 했다", "먹지 않는다고 했다", "예쁘기는 하다고")) {
            assertEquals(emptySet<Flag>(), analyze(query).first().flags, query)
        }
        assertEquals(setOf(Flag.CROSS_CATEGORY), analyze("예쁘지 않는다고 했다").first().flags)
    }

    @Test
    fun `a text may start inside an ending`() {
        val lexicon = FixtureLexicon.of("먹다")
        val endings = listOf(
            "았어요" to "-았/었/였- + -아/어/여요",
            "었습니다" to "-았/었/였- + -(스)ㅂ니다",
            "습니다" to "-(스)ㅂ니다",
            "으면" to "-(으)면",
            "면" to "-(으)면",
            "을까" to "-(으)ㄹ까",
            "은데" to "-(으)ㄴ/는데",
            "은" to "은/는",
            "을" to "을/를",
        )
        for ((query, expected) in endings) assertEquals(expected, best(query, lexicon), query)
        // A word the dictionary lacks does not start with one.
        for (query in listOf("아기가", "여전히", "여기", "이상한", "요정이")) assertEquals(null, best(query, lexicon), query)
    }

    @Test
    fun `a noun written whole comes before a verb whose stem changed`() {
        val lexicon = FixtureLexicon.of("발", "길").with("받다" to verb, "긷다" to verb)
        assertEquals("발 + 을/를", best("발을", lexicon))
        assertEquals("길 + 은/는", best("길은", lexicon))
        // ㄹ drops from every stem that ends in it, so 아는 has all of 알다, where the dictionary says it is a verb.
        assertEquals("알다 + -는", best("아는", FixtureLexicon.of("아").with("알다" to verb)))
        assertEquals("더 + 은/는", best("더는", FixtureLexicon.of("더", "덜다")))
    }

    @Test
    fun `a word the dictionary marks as no noun comes after one it does`() {
        assertEquals("안 + 에서", best("안에서", FixtureLexicon.of("안에").with("안" to noun)))
        // A phrase without a part of speech is still the better reading.
        val lexicon = FixtureLexicon.of("어쩔 수 없다").with("어쩌다" to verb, "하다" to verb)
        assertEquals("어쩔 수 없다 + -았/었/였- + -(ㄴ/는)다", best("어쩔 수 없었다", lexicon))
    }

    // ---- frequency lists -----------------------------------------------------------------------

    private fun Lexicon.ranking(vararg lists: List<String>): Lexicon = object : Lexicon by this {
        override fun frequency(term: String) = lists.map { list -> list.indexOf(term).takeIf { it >= 0 } ?: Lexicon.UNLISTED }
    }

    @Test
    fun `frequency lists choose between verbs, and between nouns`() {
        val lexicon = FixtureLexicon.of("물다", "묻다", "사다", "살다", "전", "전이")
        assertEquals("물다", Fixtures.analyzer.analyze("물었다", lexicon).first().lemma)
        val ranked = lexicon.ranking(listOf("묻다", "물다", "살다", "전"))
        for ((query, lemma) in listOf("물었다" to "묻다", "사는" to "살다", "전이나" to "전")) {
            val parses = Fixtures.analyzer.analyze(query, ranked)
            assertEquals(lemma, parses.first().lemma, query)
            // Nothing is lost, only moved.
            assertEquals(Fixtures.analyzer.analyze(query, lexicon).map { it.summary }.sorted(), parses.map { it.summary }.sorted())
        }
        // The first list that tells the words apart decides.
        assertEquals("물다", Fixtures.analyzer.analyze("물었다", lexicon.ranking(listOf("밥"), listOf("물다"), listOf("묻다"))).first().lemma)
    }

    @Test
    fun `frequency lists never choose between a noun and a verb, nor over a better reading`() {
        // A list that counts words as written has 해 and 가 far above 하다 and 가다.
        val lexicon = Fixtures.lexiconA.with("해" to noun, "가" to noun)
        val ranked = lexicon.ranking(listOf("해", "가", "그러다", "높다"))
        for (query in listOf("해도", "가는", "높아지셨더군요", "그래서")) {
            assertEquals(best(query, lexicon), best(query, ranked), query)
        }
    }
}
