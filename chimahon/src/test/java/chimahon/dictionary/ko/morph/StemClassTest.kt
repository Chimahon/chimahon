package chimahon.dictionary.ko.morph

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The conjugation classes a lemma may take: those its shape allows, the usual one first. */
class StemClassTest {

    private val grammar = Grammar.default
    private val classes = grammar.stemClasses
    private val bare = FixtureLexicon.of()

    private fun classesOf(lemma: String, lexicon: KoreanLexicon = bare) = classes.readings(lemma, lexicon).map { it.cls }

    @Test
    fun `every class the shape allows is offered, the usual one first`() {
        assertEquals(listOf(StemClass.REGULAR, StemClass.D), classesOf("듣다"))
        assertEquals(listOf(StemClass.B_WU, StemClass.REGULAR, StemClass.B_O), classesOf("돕다"))
        assertEquals(StemClass.REU, classesOf("모르다").first())
        assertTrue(StemClass.REO in classesOf("이르다"))
        assertEquals(listOf(0, 1), classes.readings("묻다", bare).map { it.rank })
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
    fun `a rarer class ranks lower but is not flagged`() {
        val dowa = Fixtures.analyzer.analyze("도와서", FixtureLexicon.of("돕다")).first()
        assertEquals("돕다", dowa.lemma)
        assertTrue(dowa.flags.isEmpty(), dowa.summary)
        assertEquals(2, dowa.rarer)
    }

    @Test
    fun `a real word ranks before another lemma's other class`() {
        val lexicon = FixtureLexicon.of("놀라다", "노르다", "나다", "낳다", "돕다")
        for ((text, lemmas) in listOf("놀라서" to listOf("놀라다", "노르다"), "나네" to listOf("나다", "낳다"))) {
            val found = KoreanAnalyzer.group(Fixtures.analyzer.analyze(text, lexicon)).map { it.lemma }
            assertEquals(lemmas, found.filter { it in lemmas }, "$text: $found")
        }
        // With no class data, a form of the shape's other class is read too.
        assertTrue(Fixtures.analyzer.analyze("도워서", lexicon).any { it.lemma == "돕다" })
    }

    @Test
    fun `a compound takes the harmony of the predicate it ends in`() {
        // 손쓰다 alone would follow 손 (손싸); 쓰다 takes 어, so 손쓰다 does too (손써).
        assertEquals(false, classes.readings("손쓰다", FixtureLexicon.of("손쓰다", "쓰다")).first().yang)
        assertEquals(true, classes.readings("손쓰다", FixtureLexicon.of("손쓰다")).first().yang)
        assertEquals(classesOf("듣다"), classesOf("알아듣다", FixtureLexicon.of("알아듣다", "듣다")))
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
        val options = StemClasses.candidates("부르").map { it.cls }
        assertEquals(StemClass.REU, options.first())
        assertTrue(StemClass.REO in options)
    }

    @Test
    fun `non predicates have no readings`() {
        assertTrue(classes.readings("사과", bare).isEmpty())
        assertTrue(classes.readings("다", bare).isEmpty())
    }
}
