package chimahon.dictionary.ko.morph

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Forward realization: the only place sound changes live. Analysis is checked against it elsewhere. */
class PhonologyTest {

    private fun piece(pattern: String): Piece =
        GrammarFile.parse("test.kg", "[final] [해체]\n$pattern  x").single().variants.single().head.piece

    private val eoseo = piece("-아/어/여서")
    private val eoyo = piece("-아/어/여요")
    private val eo = piece("-아/어/여")
    private val eumyeon = piece("-(으)면")
    private val eunikka = piece("-(으)니까")
    private val seumnida = piece("-(스)ㅂ니다")
    private val eulkka = piece("-(으)ㄹ까")
    private val past = GrammarFile.parse("test.kg", "[pre-final]\n-았/었/였-  past  [order 2]").single().variants.single().head.piece

    private fun join(stem: String, cls: StemClass, p: Piece, honSi: Boolean = false, yang: Boolean? = null) =
        Phonology.join(Host(stem, cls, yang = yang, honSi = honSi), p)

    /** The standard spellings (no register). */
    private fun standard(stem: String, cls: StemClass, p: Piece, honSi: Boolean = false, yang: Boolean? = null) =
        join(stem, cls, p, honSi, yang).filter { it.register == null }.map { it.text }.toSet()

    private fun all(stem: String, cls: StemClass, p: Piece, honSi: Boolean = false) =
        join(stem, cls, p, honSi).map { it.text }.toSet()

    @Test
    fun `vowel harmony and contraction`() {
        assertEquals(setOf("가서"), standard("가", StemClass.REGULAR, eoseo))
        assertEquals(setOf("먹어서"), standard("먹", StemClass.REGULAR, eoseo))
        assertEquals(setOf("잡아서"), standard("잡", StemClass.REGULAR, eoseo))
        // 오 + 아 must fuse; 주 + 어 may.
        assertEquals(setOf("와서"), standard("오", StemClass.REGULAR, eoseo))
        assertEquals(setOf("주어서", "줘서"), standard("주", StemClass.REGULAR, eoseo))
        assertEquals(setOf("마시어서", "마셔서"), standard("마시", StemClass.REGULAR, eoseo))
        assertEquals(setOf("되어서", "돼서"), standard("되", StemClass.REGULAR, eoseo))
        assertTrue("개서" in standard("개", StemClass.REGULAR, eoseo))
        // ㅟ and ㅢ never fuse.
        assertEquals(setOf("쉬어서"), standard("쉬", StemClass.REGULAR, eoseo))
        assertEquals(setOf("띄어서"), standard("띄", StemClass.REGULAR, eoseo))
    }

    @Test
    fun `으 drops and takes harmony from the syllable before`() {
        assertEquals(setOf("써서"), standard("쓰", StemClass.REGULAR, eoseo))
        assertEquals(setOf("바빠서"), standard("바쁘", StemClass.REGULAR, eoseo))
        assertEquals(setOf("예뻐서"), standard("예쁘", StemClass.REGULAR, eoseo))
        // Compounds keep the head's harmony when told to (손써, not 손싸).
        assertEquals(setOf("손써서"), standard("손쓰", StemClass.REGULAR, eoseo, yang = false))
    }

    @Test
    fun `하 takes 여`() {
        assertEquals(setOf("하여서", "해서"), standard("하", StemClass.HA, eoseo))
        assertEquals(setOf("공부하였", "공부했"), standard("공부하", StemClass.HA, past))
    }

    @Test
    fun `irregular families`() {
        assertEquals(setOf("들어서"), standard("듣", StemClass.D, eoseo))
        assertEquals(setOf("나아서"), standard("낫", StemClass.S, eoseo))
        assertEquals(setOf("누워서"), standard("눕", StemClass.B_WU, eoseo))
        assertEquals(setOf("도와서"), standard("돕", StemClass.B_O, eoseo))
        assertEquals(setOf("몰라서"), standard("모르", StemClass.REU, eoseo))
        assertEquals(setOf("이르러서"), standard("이르", StemClass.REO, eoseo))
        assertEquals(setOf("빨개서"), standard("빨갛", StemClass.H, eoseo))
        assertEquals(setOf("하얘서"), standard("하얗", StemClass.H, eoseo))
        assertEquals(setOf("이래서"), standard("이렇", StemClass.H_AE, eoseo))
        assertEquals(setOf("퍼서"), standard("푸", StemClass.PU, eoseo))
        assertEquals(setOf("이래서"), standard("이러", StemClass.IREO, eoseo))
        assertTrue("놔서" in standard("놓", StemClass.NOH, eoseo))
        assertTrue("놓아서" in standard("놓", StemClass.NOH, eoseo))
    }

    @Test
    fun `defective stems take only consonant endings`() {
        assertTrue(join("갖", StemClass.DEFECTIVE, eoseo).isEmpty())
        assertEquals(setOf("갖고"), standard("갖", StemClass.DEFECTIVE, piece("-고")))
    }

    @Test
    fun `ㄹ stems drop ㄹ before ㄴ ㅂ ㅅ 오 and codas`() {
        assertEquals(setOf("아니까"), standard("알", StemClass.REGULAR, eunikka))
        assertEquals(setOf("압니다"), standard("알", StemClass.REGULAR, seumnida))
        assertEquals(setOf("알까"), standard("알", StemClass.REGULAR, eulkka))
        assertEquals(setOf("알면"), standard("알", StemClass.REGULAR, eumyeon))
        assertEquals(setOf("먹으면"), standard("먹", StemClass.REGULAR, eumyeon))
        assertEquals(setOf("먹습니다"), standard("먹", StemClass.REGULAR, seumnida))
        assertEquals(setOf("갑니다"), standard("가", StemClass.REGULAR, seumnida))
    }

    @Test
    fun `세요 fuses only after an honorific 시`() {
        val honorific = join("계시", StemClass.REGULAR, eoyo, honSi = true)
        val seyo = honorific.single { it.text == "계세요" }
        assertEquals("시+어요 → 세요", seyo.note)
        assertTrue(honorific.any { it.text == "계셔요" })

        val plain = all("마시", StemClass.REGULAR, eoyo)
        assertFalse("마세요" in plain, plain.toString())
        assertTrue("마셔요" in plain, plain.toString())
        // 세 is only for 어요: the casual form stays 셔.
        assertFalse(join("계시", StemClass.REGULAR, eo, honSi = true).any { it.text == "계세" })
    }

    @Test
    fun `여 after an ㅣ-type vowel is North Korean or colloquial`() {
        for ((stem, expected) in listOf("되" to "되여서", "개" to "개여서", "쉬" to "쉬여서", "헤" to "헤여서")) {
            val found = join(stem, StemClass.REGULAR, eoseo).firstOrNull { it.text == expected }
            assertTrue(found != null, "$stem: ${join(stem, StemClass.REGULAR, eoseo)}")
            assertEquals(Register.NORTH, found!!.register, expected)
        }
        val honorific = join("하시", StemClass.REGULAR, past, honSi = true).firstOrNull { it.text == "하시였" }
        assertEquals(Register.NORTH, honorific?.register)
    }

    @Test
    fun `nonstandard spellings carry their register`() {
        val doeyo = join("되", StemClass.REGULAR, eoyo).firstOrNull { it.text == "되요" }
        assertEquals(Register.NONSTANDARD, doeyo?.register)
        val dwaetda = join("되", StemClass.REGULAR, past).firstOrNull { it.text == "됬" }
        assertEquals(Register.NONSTANDARD, dwaetda?.register)
    }

    @Test
    fun `epenthetic 으 depends on the host's last consonant`() {
        assertEquals(setOf("먹으면"), standard("먹", StemClass.REGULAR, eumyeon))
        assertEquals(setOf("가면"), standard("가", StemClass.REGULAR, eumyeon))
        assertEquals(setOf("알면"), standard("알", StemClass.REGULAR, eumyeon))
        // 듣다 → 들으면, 낫다 → 나으면, 눕다 → 누우면.
        assertEquals(setOf("들으면"), standard("듣", StemClass.D, eumyeon))
        assertEquals(setOf("나으면"), standard("낫", StemClass.S, eumyeon))
        assertEquals(setOf("누우면"), standard("눕", StemClass.B_WU, eumyeon))
    }

    @Test
    fun `the verb-present marker follows the stem as written`() {
        assertTrue(Phonology.takesNeun(Host("먹", StemClass.REGULAR)))
        assertTrue(Phonology.takesNeun(Host("갖", StemClass.DEFECTIVE)))
        assertTrue(Phonology.takesNeun(Host("듣", StemClass.D)))
        assertFalse(Phonology.takesNeun(Host("가", StemClass.REGULAR)))
        assertFalse(Phonology.takesNeun(Host("알", StemClass.REGULAR)))
    }

    @Test
    fun `하 drops after a voiceless final and aspirates the ending otherwise`() {
        val ji = Piece(Lead.PLAIN, "지")
        val contracted = { stem: String, piece: Piece -> join(stem, StemClass.HA, piece).filter { it.haContracted }.map { it.text } }
        assertEquals(listOf("생각지"), contracted("생각하", ji))
        assertEquals(listOf("생각건대"), contracted("생각하", Piece(Lead.PLAIN, "건대")))
        assertEquals(listOf("깨끗지"), contracted("깨끗하", ji))
        assertEquals(listOf("흔치"), contracted("흔하", ji))
        assertEquals(listOf("간편케"), contracted("간편하", Piece(Lead.PLAIN, "게")))
        assertTrue(contracted("하", ji).isEmpty())
    }
}
