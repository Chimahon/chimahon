package chimahon.dictionary.ko.morph

import chimahon.dictionary.ko.morph.Hangul.NONE
import chimahon.dictionary.morph.Lexicon

/** One way a lemma may conjugate. */
internal data class StemReading(
    val cls: StemClass,
    /** Harmony for ㅡ stems when it does not follow the syllable before (손써, not 손싸). */
    val yang: Boolean? = null,
    val honSi: Boolean = false,
    val copLike: Boolean = false,
    /** The stem drops its final consonant (놓다's colloquial 노-: 논다, 노라). */
    val dropsFinal: Boolean = false,
    /** The register of every form this reading makes. */
    val register: Register? = null,
) {
    fun host(stem: String): Host {
        val text = if (dropsFinal) stem.dropLast(1) + Hangul.withoutFinal(stem.last()) else stem
        return Host(text, cls, yang, honSi, copLike)
    }
}

/**
 * Lexical facts that no rule predicts and no dictionary field marks ([lexicalFacts]). Each list is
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
    /**
     * The classes no shape predicts (ㅂ→오, 놓다, the 이렇다 group), each with its lemmas. `*곱다`
     * is 곱다 and every word that ends in it (곱디곱다); a plain lemma is that word only.
     */
    val classes: Map<StemClass, List<String>> = emptyMap(),
    /** Suppletive or irregular whole forms: 마 = 말다 -아/어/여. */
    val forms: List<FormFact> = emptyList(),
    /** Listed words that have a regular homonym too (곱다 "numb": 곱아). */
    val alsoRegular: Set<String> = emptySet(),
    /** Spelling contractions across a morpheme boundary: 지요 → 죠, 것을 → 걸. */
    val contractions: List<Contraction> = emptyList(),
    /** Respellings of an ending or particle: 구 for 고 (가려구, 맛있더라구요), 두 for 도 (나두). */
    val spellings: List<Respelling> = emptyList(),
    /** Words that win over a verb when only particles follow (그는, not 그느다). */
    val beforeParticles: Set<String> = emptySet(),
    /** The nouns, or their last syllables, that may take ㄹ or ㄴ before a set phrase: 날 위해, 이걸 가지고. */
    val contractedBeforePhrases: Set<String> = emptySet(),
    /** Words that win over a verb when they are the whole first word (세 가지, not 세다). */
    val standAlone: Set<String> = emptySet(),
    /** Standard stems in ㄹ르 (들르다); others are respellings of a 르 verb (불르다). */
    val doubledReu: Set<String> = emptySet(),
) {
    /** What is wrong with the lists; [Grammar] reports it. */
    fun problems(): List<String> {
        val listed = classes.values.flatten().map { it.removePrefix("*") }
        return (honSi + exist + copula + defective + doubledReu + listed)
            .filter { !it.endsWith("다") || !Hangul.allSyllables(it) }.map { "`$it` is not a verb or adjective" } +
            listed.groupBy { it }.filterValues { it.size > 1 }.keys.map { "$it is in two classes" } +
            alsoRegular.filter { it !in listed }.map { "alsoRegular: $it is in no class" }
    }
}

/**
 * `지요 → 죠`: where [full] spans a morpheme boundary it may be written [short]. A word that starts with a [preferred]
 * one is read so before any other word spelled the same.
 */
internal data class Contraction(
    val full: String,
    val short: String,
    val preferred: Boolean = false,
    /** The noun to show where [full] starts with 것: 게 is 거 + 이/가. */
    val noun: String? = null,
    /** How the particle is written: ㄹ로 for 로 in 걸로. */
    val form: String? = null,
    /** What the breakdown says about it. */
    val remark: String? = null,
)

/** `고 → 구`: [standard] in an ending may be [written] so, in [register]. */
internal data class Respelling(val standard: String, val written: String, val register: Register)

/** `form 내가 = 나 이/가`: [surface] is [lemma] followed by the morphemes [patterns]. */
internal data class FormFact(val surface: String, val lemma: String, val patterns: List<String>)

/**
 * The conjugation classes (irregular families) a lemma may belong to. No dictionary says which
 * class a homonym takes, so every class the stem's shape allows is offered, the usual one first:
 * 물어 is 물다 and 묻다 alike, and the generator keeps whichever reproduces the text. The few
 * classes no shape predicts come from [LexicalFacts.classes].
 *
 * A compound takes the harmony of the predicate it ends in, when that is a word (손쓰다 → 쓰다:
 * 손써, not 손싸). The class rules themselves live in [Phonology]; this only lists the choices.
 */
internal class StemClasses(private val facts: LexicalFacts) {

    /** A phrase (정신을 차리다) conjugates as its last word. */
    fun readings(phrase: String, lexicon: Lexicon): List<StemReading> {
        val lemma = phrase.substringAfterLast(' ')
        if (!lemma.endsWith("다") || lemma.length < 2) return emptyList()
        val stem = lemma.dropLast(1)
        if (!Hangul.allSyllables(stem)) return emptyList()
        val base = when (lemma) {
            in facts.copula -> listOf(StemReading(StemClass.REGULAR, copLike = true))
            in facts.defective -> listOf(StemReading(StemClass.DEFECTIVE))
            else -> listed(lemma)?.let { if (lemma in facts.alsoRegular) it + StemReading(StemClass.REGULAR) else it }
                ?: withCompoundHarmony(stem, shapeReadings(stem), lexicon)
        }
        return if (isHonSi(lemma)) base.map { it.copy(honSi = true) } else base
    }

    /** The readings [LexicalFacts.classes] fixes for [lemma] or a word it ends in, or null. */
    private fun listed(lemma: String): List<StemReading>? {
        for ((cls, words) in facts.classes) {
            val listed = words.any { if (it.startsWith('*')) lemma.endsWith(it.drop(1)) else lemma == it }
            if (listed) return listedReadings(cls)
        }
        return null
    }

    private fun isHonSi(lemma: String): Boolean {
        if (lemma in facts.honSi) return true
        // Compounds of a listed stem inherit it (X계시다).
        for (k in 1 until lemma.length - 2) if (lemma.substring(k) in facts.honSi) return true
        return false
    }

    /**
     * A stem in ㅡ follows the syllable before it (아파). A compound of a one-syllable verb keeps 어
     * (손쓰다 → 손써), so when that verb is a word its 어 form is standard too, beside the usual one.
     */
    private fun withCompoundHarmony(stem: String, own: List<StemReading>, lexicon: Lexicon): List<StemReading> {
        if (stem.length < 2 || !lexicon.has(stem.takeLast(1) + "다")) return own
        return own.map { if (it.yang == false && it.register == Register.NONSTANDARD) it.copy(register = null) else it }
    }

    companion object {
        /**
         * The readings of a lemma [LexicalFacts.classes] puts in [cls]: that class alone, so 그렇으면 and
         * 돕아 are no words. 놓다 also has its colloquial stem 노- (논다, 노니), which drops ㅎ.
         */
        fun listedReadings(cls: StemClass): List<StemReading> = when (cls) {
            StemClass.NOH -> listOf(
                StemReading(cls),
                StemReading(StemClass.NO, dropsFinal = true, register = Register.COLLOQUIAL),
            )
            else -> listOf(StemReading(cls))
        }

        /** The readings a stem's last syllable allows, the most usual first. */
        fun shapeReadings(stem: String): List<StemReading> {
            val last = stem.last()
            val v = Hangul.vowel(last)
            val f = Hangul.final(last)
            // Harmony from the syllable before: 아파, 바빠, 따라; a one-syllable stem takes 어 (써, 커).
            val yang = stem.getOrNull(stem.length - 2)?.let { Hangul.isYang(Hangul.vowel(it)) } ?: false
            // The other harmony (아퍼, 바뻐) is a common spoken spelling, nonstandard; a stem of one
            // syllable never takes it (싸서 is 싸다, never 쓰다).
            val otherHarmony = StemReading(StemClass.REGULAR, !yang, register = Register.NONSTANDARD)
            val classes: List<Pair<StemClass, Boolean?>> = when {
                last == '하' -> listOf(StemClass.HA to null)
                f == 'ㄷ' -> listOf(StemClass.REGULAR to null, StemClass.D to null)
                f == 'ㅅ' -> listOf(StemClass.S to null, StemClass.REGULAR to null)
                f == 'ㅂ' -> listOf(StemClass.B_WU to null, StemClass.REGULAR to null)
                f == 'ㄼ' -> listOf(StemClass.REGULAR to null, StemClass.B_WU to null)
                // 빨갛다 → 빨개, 하얗다 → 하얘, 누렇다 → 누레. 좋다 and 넣다 are regular, and so are the words that end in
                // one (집어넣다, 맞닿다): none of those last syllables starts like 갛, 렇, 맣 or 얗.
                f == 'ㅎ' && v in "ㅏㅑㅓㅕ" && stem.length > 1 && Hangul.initial(last) in "ㄱㄹㅁㅇㅎ" ->
                    listOf(StemClass.H to null, StemClass.REGULAR to null)
                last == '르' -> listOf(StemClass.REU to null, StemClass.REGULAR to yang, StemClass.REO to null)
                f == NONE && v == 'ㅡ' -> listOf(StemClass.REGULAR to yang)
                last == '푸' -> listOf(StemClass.PU to null, StemClass.REGULAR to null)
                else -> listOf(StemClass.REGULAR to null)
            }
            val readings = classes.map { (cls, harmony) -> StemReading(cls, harmony) }
            val harmonic = stem.length >= 2 && f == NONE && (v == 'ㅡ' || last == '르')
            return if (harmonic) readings + otherHarmony else readings
        }
    }
}
