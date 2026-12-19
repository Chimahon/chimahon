package chimahon.dictionary.ko.morph

import chimahon.dictionary.ko.morph.Hangul.NONE

/** One way a lemma may conjugate. */
internal data class StemReading(
    val cls: StemClass,
    /** Harmony for ㅡ stems when it does not follow the syllable before (손써, not 손싸). */
    val yang: Boolean? = null,
    val honSi: Boolean = false,
    val copLike: Boolean = false,
    /** Where the class stands among those the stem's shape allows: 0 is the usual one. */
    val rank: Int = 0,
) {
    fun host(stem: String): Host = Host(stem, cls, yang, honSi, copLike)
}

/**
 * Lexical facts that no rule predicts and no dictionary field marks (`lexicon.kg`). Each list is
 * closed and small; each has a reason in the file and a test.
 */
internal data class LexicalFacts(
    /** Stems whose final 시 behaves like the honorific -(으)시- (계세요, 주무세요). */
    val honSi: Set<String> = emptySet(),
    /** Existential predicates: take the 는 forms like verbs (있는, 없는군). */
    val exist: Set<String> = emptySet(),
    /** The copula and its negation. */
    val copula: Set<String> = emptySet(),
    /** Stems that take only consonant endings (갖다, 머물다, 서둘다). */
    val defective: Set<String> = emptySet(),
    /** Suppletive or irregular whole forms: 마 = 말다 -아/어/여. */
    val forms: List<FormFact> = emptyList(),
    /** Spelling contractions across a morpheme boundary: 지요 → 죠, 것을 → 걸. */
    val contractions: List<Contraction> = emptyList(),
)

/** `contract 지요 → 죠`: where [full] spans a morpheme boundary it may be written [short]. */
internal data class Contraction(val full: String, val short: String)

/** `form 내가 = 나 이/가`: [surface] is [lemma] followed by the morphemes [patterns]. */
internal data class FormFact(val surface: String, val lemma: String, val patterns: List<String>)

/**
 * The conjugation classes (irregular families) a lemma may belong to. No dictionary says which
 * class a homonym takes, so every class the stem's shape allows is offered, the usual one first:
 * 물어 is 물다 and 묻다 alike, and the generator keeps whichever reproduces the text.
 *
 * A compound takes the harmony of the predicate it ends in, when that is a word (손쓰다 → 쓰다:
 * 손써, not 손싸). The class rules themselves live in [Phonology]; this only lists the choices.
 */
internal class StemClasses(private val facts: LexicalFacts) {

    fun readings(lemma: String, lexicon: KoreanLexicon): List<StemReading> {
        if (!lemma.endsWith("다") || lemma.length < 2) return emptyList()
        val stem = lemma.dropLast(1)
        if (!Hangul.allSyllables(stem)) return emptyList()
        val honSi = isHonSi(lemma)
        val base = when {
            lemma in facts.copula -> listOf(StemReading(StemClass.REGULAR, copLike = true))
            lemma in facts.defective -> listOf(StemReading(StemClass.DEFECTIVE))
            stem.last() == '하' -> listOf(StemReading(StemClass.HA))
            else -> candidates(head(stem, lexicon)).mapIndexed { i, o -> StemReading(o.cls, o.yang, rank = i) }
        }
        return if (honSi) base.map { it.copy(honSi = true) } else base
    }

    private fun isHonSi(lemma: String): Boolean {
        if (lemma in facts.honSi) return true
        // Compounds of a listed stem inherit it (X계시다).
        for (k in 1 until lemma.length - 2) if (lemma.substring(k) in facts.honSi) return true
        return false
    }

    /** The longest whole-syllable predicate [stem] ends in that is a word, or [stem] itself. */
    private fun head(stem: String, lexicon: KoreanLexicon): String {
        for (k in 1 until stem.length) {
            val head = stem.substring(k)
            if (lexicon.has(head + "다")) return head
        }
        return stem
    }

    /** The standard 아/어 forms of [stem] under [option] (registers excluded). */
    fun vowelForms(stem: String, option: Option): List<String> =
        Phonology.join(Host(stem, option.cls, option.yang), Piece(Lead.VOWEL, ""))
            .filter { it.register == null }
            .map { it.text }

    companion object {
        /** A class choice; [yang] is set only where harmony is itself the question (ㅡ stems). */
        data class Option(val cls: StemClass, val yang: Boolean? = null)

        /** The classes a stem's last syllable allows, the most usual first. */
        fun candidates(stem: String): List<Option> {
            val last = stem.last()
            val v = Hangul.vowel(last)
            val f = Hangul.final(last)
            return when {
                last == '하' -> listOf(Option(StemClass.HA))
                f == 'ㄷ' -> listOf(Option(StemClass.REGULAR), Option(StemClass.D))
                f == 'ㅅ' -> listOf(Option(StemClass.S), Option(StemClass.REGULAR))
                f == 'ㅂ' -> listOf(Option(StemClass.B_WU), Option(StemClass.REGULAR), Option(StemClass.B_O))
                f == 'ㄼ' -> listOf(Option(StemClass.REGULAR), Option(StemClass.B_WU))
                f == 'ㅎ' -> listOf(Option(StemClass.H), Option(StemClass.H_AE), Option(StemClass.REGULAR), Option(StemClass.NOH))
                last == '르' -> listOf(Option(StemClass.REU), Option(StemClass.REGULAR, false), Option(StemClass.REGULAR, true), Option(StemClass.REO))
                f == NONE && v == 'ㅡ' -> {
                    val prevYang = stem.getOrNull(stem.length - 2)?.let { Hangul.isYang(Hangul.vowel(it)) } ?: false
                    listOf(Option(StemClass.REGULAR, prevYang), Option(StemClass.REGULAR, !prevYang))
                }
                f == NONE && v == 'ㅓ' && stem.length >= 2 -> listOf(Option(StemClass.REGULAR), Option(StemClass.IREO))
                last == '푸' -> listOf(Option(StemClass.PU), Option(StemClass.REGULAR))
                else -> listOf(Option(StemClass.REGULAR))
            }
        }
    }
}
