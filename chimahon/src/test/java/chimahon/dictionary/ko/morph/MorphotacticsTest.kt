package chimahon.dictionary.ko.morph

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What may follow what: pre-final order, 요, particle stacking, junctions and the copula. */
class MorphotacticsTest {

    private val analyzer = Fixtures.analyzer
    private val lexicon = Fixtures.lexiconA

    private fun analyze(q: String) = analyzer.analyze(q, lexicon)

    /** Readings of [lemma] that cover all of [q]. */
    private fun whole(q: String, lemma: String) = analyze(q).filter { it.lemma == lemma && it.end == q.length }

    private fun has(q: String, summary: String) = analyze(q).any { it.end == q.length && it.summary == summary }

    @Test
    fun `pre-finals keep their order`() {
        assertTrue(has("먹었겠다", "먹다 + -았/었/였- + -겠- + -(ㄴ/는)다"), Fixtures.dump(analyze("먹었겠다")))
        assertTrue(has("가셨다", "가다 + -(으)시- + -았/었/였- + -(ㄴ/는)다"), Fixtures.dump(analyze("가셨다")))
        assertTrue(whole("먹겠었다", "먹다").isEmpty())
        assertTrue(whole("가시시다", "가다").isEmpty())
    }

    @Test
    fun `요 follows 해 forms and connectives only`() {
        assertTrue(has("먹고요", "먹다 + -고 + 요"), Fixtures.dump(analyze("먹고요")))
        assertTrue(has("먹지요", "먹다 + -지 + 요"), Fixtures.dump(analyze("먹지요")))
        assertTrue(whole("먹는다요", "먹다").isEmpty())
        assertTrue(whole("먹습니다요", "먹다").isEmpty())
    }

    @Test
    fun `particles stack in order`() {
        assertTrue(has("학교에서도", "학교 + 에서 + 도"), Fixtures.dump(analyze("학교에서도")))
        assertTrue(has("학교까지만", "학교 + 까지 + 만"), Fixtures.dump(analyze("학교까지만")))
        // Structural case ends a stack (학교를도), and so does 의 (학교의를).
        assertTrue(whole("학교를도", "학교").isEmpty(), Fixtures.dump(analyze("학교를도")))
        assertTrue(whole("학교의를", "학교").isEmpty(), Fixtures.dump(analyze("학교의를")))
        assertTrue(whole("학교가를", "학교").isEmpty(), Fixtures.dump(analyze("학교가를")))
    }

    @Test
    fun `particle allomorphs follow the host's last sound`() {
        assertTrue(has("학교를", "학교 + 을/를"), Fixtures.dump(analyze("학교를")))
        assertTrue(whole("학교을", "학교").isEmpty())
        assertTrue(has("선생님이", "선생님 + 이/가"), Fixtures.dump(analyze("선생님이")))
    }

    @Test
    fun `junctions allow a space and auxiliary particles, nothing else`() {
        assertTrue(has("잊어만 가다", "잊다 + -아/어/여만 가다"), Fixtures.dump(analyze("잊어만 가다")))
        assertTrue(has("먹지는 않았다", "먹다 + -지는 않다 + -았/었/였- + -(ㄴ/는)다"), Fixtures.dump(analyze("먹지는 않았다")))
        // After -지 the subject and object particles may stand there too; after other connectives no case particle may.
        assertTrue(has("먹지를 않았다", "먹다 + -지를 않다 + -았/었/였- + -(ㄴ/는)다"), Fixtures.dump(analyze("먹지를 않았다")))
        assertTrue(has("먹지가 않았다", "먹다 + -지가 않다 + -았/었/였- + -(ㄴ/는)다"), Fixtures.dump(analyze("먹지가 않았다")))
        assertTrue(whole("먹지에 않았다", "먹다").isEmpty())
        assertFalse(analyze("잊어를 가다").any { it.lemma == "잊다" && it.end == "잊어를 가다".length })
        // No junction joins a noun to the next word.
        assertTrue(analyze("사과 먹고").none { it.end == "사과 먹고".length }, Fixtures.dump(analyze("사과 먹고")))
        // A word followed by an unrelated one is matched only up to the space.
        assertEquals("먹고".length, analyze("먹고 가다").filter { it.lemma == "먹다" }.maxOf { it.end })
    }

    @Test
    fun `a construction's own word is not cut out of a longer one`() {
        fun longest(q: String, lemma: String) = q.take(analyze(q).filter { it.lemma == lemma }.maxOf { it.end })
        for ((q, matched) in listOf(
            "먹는 한약" to "먹는", // not -는 한
            "먹은 이상한" to "먹은", // not -(으)ㄴ 이상
            "크게 한숨을" to "크게", // not -게 하다 + -(으)ㄴ
            "먹고 말했다" to "먹고", // not -고 말다 + -(으)ㄹ
            "먹은 훈남" to "먹은", // not -(으)ㄴ 후 + ㄴ
        )) {
            assertEquals(matched, longest(q, q.take(1) + "다"), q)
        }
        // An ending of the auxiliary's own may be followed by an unspaced word, and particles by anything.
        assertEquals("먹고 싶은", longest("먹고 싶은것", "먹다"))
        assertEquals("먹는 한", longest("먹는 한", "먹다"))
        assertEquals("먹은 후에도", longest("먹은 후에도", "먹다"))
        assertEquals("먹는한", longest("먹는한약", "먹다"), "written without a space there is no boundary to respect")
    }

    @Test
    fun `the copula is always shown`() {
        val written = whole("학생이다", "학생").first()
        assertTrue(written.parts.first().isCopula && !written.parts.first().unwritten)
        val hidden = whole("사과다", "사과").firstOrNull { it.unwrittenCopula }
        assertTrue(hidden != null, Fixtures.dump(analyze("사과다")))
        assertEquals("사과 + -이- + -(ㄴ/는)다", hidden!!.summary)
    }

    @Test
    fun `a construction may end in the copula`() {
        assertTrue(has("하고 난리야", "하다 + -고 난리(이)다 + -야"), Fixtures.dump(analyze("하고 난리야")))
    }
}
