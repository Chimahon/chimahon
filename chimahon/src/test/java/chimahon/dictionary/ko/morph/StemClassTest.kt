package chimahon.dictionary.ko.morph

import chimahon.dictionary.morph.Lexicon
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The conjugation classes a lemma may take: those its shape allows, the usual one first. */
class StemClassTest {

    private val grammar = Grammar.default
    private val classes = grammar.stemClasses
    private val bare = FixtureLexicon.of()

    private fun classesOf(lemma: String, lexicon: Lexicon = bare) = classes.readings(lemma, lexicon).map { it.cls }

    @Test
    fun `every class the shape allows is offered, the usual one first`() {
        assertEquals(listOf(StemClass.REGULAR, StemClass.D), classesOf("듣다"))
        assertEquals(listOf(StemClass.B_WU, StemClass.REGULAR), classesOf("덥다"))
        assertEquals(listOf(StemClass.H, StemClass.REGULAR), classesOf("누렇다"))
        assertEquals(listOf(StemClass.REGULAR), classesOf("좋다"))
        assertEquals(StemClass.REU, classesOf("모르다").first())
        assertTrue(StemClass.REO in classesOf("이르다"))
    }

    @Test
    fun `homonyms are both read, whatever the dictionary says`() {
        val lexicon = FixtureLexicon.of("물다", "묻다", "밀다", "믿다", "걸다", "걷다")
        for ((text, lemmas) in listOf("물어" to listOf("물다", "묻다"), "밀어" to listOf("밀다", "믿다"), "걸어" to listOf("걸다", "걷다"))) {
            val found = KoreanAnalyzer.group(Fixtures.analyzer.analyze(text, lexicon)).map { it.lemma }
            assertEquals(lemmas, found.filter { it in lemmas }, "$text: $found")
        }
        // 묻어 is the regular 묻다 ("bury"), from the same lemma.
        assertTrue(Fixtures.analyzer.analyze("묻어", lexicon).any { it.lemma == "묻다" })
    }

    @Test
    fun `classes no shape predicts come from the lexical facts`() {
        // ㅂ → 오 only in 돕다, 곱다 and the words that end in them; a listed word takes its class
        // alone (돕아 is no word), unless it has a regular homonym (곱다 "numb": 곱아).
        assertEquals(listOf(StemClass.B_O), classesOf("돕다"))
        assertEquals(listOf(StemClass.B_O), classesOf("곱디곱다"))
        assertEquals(listOf(StemClass.B_O, StemClass.REGULAR), classesOf("곱다"))
        // 놓다 and its compounds: 놔, and colloquial forms of a stem 노- (논다, 노니).
        for (lemma in listOf("놓다", "내려놓다")) {
            val readings = classes.readings(lemma, bare)
            assertEquals(listOf(StemClass.NOH, StemClass.NO), readings.map { it.cls })
            assertEquals(Register.COLLOQUIAL, readings[1].register)
            assertEquals(lemma.dropLast(2) + "노", readings[1].host(lemma.dropLast(1)).text)
        }
        // The 이렇다 group, whole words only: 둥그렇다 takes 둥그레, and 그렇으면 is no word.
        assertEquals(listOf(StemClass.H_AE), classesOf("그렇다"))
        assertEquals(listOf(StemClass.H, StemClass.REGULAR), classesOf("둥그렇다"))
        // ㅓ → ㅐ (이래, 어째) only in the 이러다 group and its compounds: 건너다 is regular (건너, never 건내).
        assertEquals(listOf(StemClass.IREO), classesOf("그러다"))
        assertEquals(listOf(StemClass.IREO), classesOf("어쩌다"))
        assertEquals(listOf(StemClass.REGULAR), classesOf("건너다"))
    }

    @Test
    fun `a class the stem's shape only allows is not flagged`() {
        val georeo = Fixtures.analyzer.analyze("걸어서", FixtureLexicon.of("걷다")).first()
        assertEquals("걷다", georeo.lemma)
        assertTrue(georeo.flags.isEmpty(), georeo.summary)
    }

    @Test
    fun `놓다 conjugated like 노다 is colloquial, 놔 is not`() {
        val lexicon = FixtureLexicon.of("놓다")
        assertEquals(setOf(Flag.COLLOQUIAL), Fixtures.analyzer.analyze("논다", lexicon).first { it.lemma == "놓다" }.flags)
        // The stem 노- only before ㄴ and a (으) ending written as a syllable: never 노고, 노자, 놀.
        for (text in listOf("노고", "노자", "놀")) {
            assertTrue(Fixtures.analyzer.analyze(text, lexicon).none { it.lemma == "놓다" && it.end == text.length }, text)
        }
        assertTrue(Fixtures.analyzer.analyze("놔서", lexicon).first().flags.isEmpty())
        assertTrue(Fixtures.analyzer.analyze("놓는다", lexicon).first().flags.isEmpty())
    }

    @Test
    fun `ㅎ drops from 파랗다 and its like, never from 낳다 or a word that ends in such a verb`() {
        for (lemma in listOf("빨갛다", "벌겋다", "파랗다", "퍼렇다", "까맣다", "거멓다", "하얗다", "뿌옇다")) {
            assertEquals(listOf(StemClass.H, StemClass.REGULAR), classesOf(lemma), lemma)
        }
        for (lemma in listOf("낳다", "넣다", "닿다", "쌓다", "땋다", "빻다", "집어넣다", "맞닿다", "둘러쌓다")) {
            assertEquals(listOf(StemClass.REGULAR), classesOf(lemma), lemma)
        }
        val lexicon = FixtureLexicon.of("나다", "낳다", "넣다", "맞대다", "맞닿다")
        for ((text, lemmas) in listOf("난" to listOf("나다"), "나네" to listOf("나다"), "내" to emptyList(), "네" to emptyList(), "맞대" to listOf("맞대다"))) {
            // 네 is the ending -네 too, which has no lemma.
            assertEquals(lemmas, KoreanAnalyzer.group(Fixtures.analyzer.analyze(text, lexicon)).map { it.lemma }.filter { it.isNotEmpty() }, text)
        }
        for ((text, lemma) in listOf("낳은" to "낳다", "넣어서" to "넣다", "낳네" to "낳다", "맞닿아" to "맞닿다")) {
            assertEquals(lemma, Fixtures.analyzer.analyze(text, lexicon).first().lemma, text)
        }
    }

    @Test
    fun `a real word ranks before another lemma's other class`() {
        val lexicon = FixtureLexicon.of("놀라다", "노르다", "푸다")
        assertEquals(listOf("놀라다", "노르다"), KoreanAnalyzer.group(Fixtures.analyzer.analyze("놀라서", lexicon)).map { it.lemma })
        // With no class data, a form of the shape's other class is read too.
        assertTrue(Fixtures.analyzer.analyze("푸어서", lexicon).any { it.lemma == "푸다" })
    }

    @Test
    fun `a compound of a one-syllable verb keeps its harmony`() {
        // 쓰다 takes 어, so 손써 is standard; without 쓰다 in the dictionary it is found but marked.
        fun flags(q: String, vararg words: String) =
            Fixtures.analyzer.analyze(q, FixtureLexicon.of(*words)).first { it.end == q.length && it.root == RootType.PREDICATE }.flags
        assertEquals(emptySet<Flag>(), flags("손써", "손쓰다", "쓰다"))
        assertEquals(setOf(Flag.NONSTANDARD), flags("손써", "손쓰다"))
        assertEquals(classesOf("듣다"), classesOf("알아듣다", FixtureLexicon.of("알아듣다", "듣다")))
    }

    @Test
    fun `no other headword changes how a stem conjugates`() {
        // A dictionary may list 프다 or 느다; 아프다 and 고프다 still take 아.
        for ((q, lemma) in listOf("아팠어요" to "아프다", "고파서" to "고프다", "고달파서" to "고달프다", "바빠" to "바쁘다")) {
            for (words in listOf(arrayOf(lemma), arrayOf(lemma, lemma.takeLast(2)))) {
                val p = Fixtures.analyzer.analyze(q, FixtureLexicon.of(*words)).firstOrNull { it.lemma == lemma && it.end == q.length }
                assertEquals(emptySet<Flag>(), p?.flags, "$q with ${words.toList()}")
            }
        }
    }

    @Test
    fun `lexical facts override shape`() {
        assertEquals(listOf(StemClass.DEFECTIVE), classesOf("갖다"))
        assertEquals(listOf(StemClass.HA), classesOf("공부하다"))
        assertTrue(classes.readings("계시다", bare).all { it.honSi })
        assertTrue(classes.readings("주무시다", bare).all { it.honSi })
        assertFalse(classes.readings("마시다", bare).any { it.honSi })
        assertTrue(classes.readings("이다", bare).all { it.copLike })
    }

    @Test
    fun `a 르 stem lists its shape's options in order`() {
        val options = StemClasses.shapeReadings("부르").map { it.cls }
        assertEquals(StemClass.REU, options.first())
        assertTrue(StemClass.REO in options)
    }

    @Test
    fun `non predicates have no readings`() {
        assertTrue(classes.readings("사과", bare).isEmpty())
        assertTrue(classes.readings("다", bare).isEmpty())
    }
}
