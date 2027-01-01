package chimahon.dictionary.ko.morph

// How to edit the endings. They are in Prefinals.kt, Finals.kt, Connectives.kt, Adnominals.kt, Copula.kt, Particles.kt,
// Quotatives.kt, Constructions.kt, Phrases.kt and Suffixes.kt, one line each: its pattern, its meaning, then what is
// special about it.
//
//   Add      copy a line and change it; the order does not matter. Add a word that uses it to ko/cases.tsv.
//   Refuse   notAfter = setOf(겠) refuses it after -겠-; onlyAfter = setOf(었) refuses it after anything else.
//            usedWith does not refuse: with another kind of word it is flagged and ranked lower.
//   Allow    delete the name, or the whole argument, and the word's row in ko/rejects.tsv if it has one.
//   Why not? WhyTest says which argument refuses a word.
//
// The names conditions use are in Prefinals.kt, the marks patterns use in Pattern.kt.

// For usedWith and makes; add them up for several: VERBS + EXIST.
internal val VERBS = setOf(Cat.VERB)
internal val ADJECTIVES = setOf(Cat.ADJ)
internal val EXIST = setOf(Cat.EXIST) // 있다, 없다
internal val NOUNS = setOf(Cat.NOUN)
internal val ADVERBS = setOf(Cat.ADV)

/** One entry of the lists. Each kind below has the arguments that kind of ending can take. */
internal sealed class GrammarLine(val kind: Kind) {
    /** The ending as the breakdown shows it. Pattern.kt explains the marks: (으), 아/어/여, a space, ~. */
    abstract val pattern: String

    abstract val meaning: String

    /** What it normally goes on. Another kind of word is still read, but flagged and ranked lower. */
    open val usedWith: Set<Cat> get() = emptySet()

    /** The only things it may directly follow; null is anything. */
    open val onlyAfter: Set<String>? get() = null

    /** What it may never directly follow. */
    open val notAfter: Set<String> get() = emptySet()

    /** Accepted after these too, but labelled colloquial: 먹었어서. */
    open val colloquialAfter: Set<String> get() = emptySet()

    /** Only after a consonant: 먹소. */
    open val onlyAfterConsonant: Boolean get() = false

    /** Marks the whole ending as COLLOQUIAL, NORTH, ARCHAIC or NONSTANDARD: accepted, labelled, ranked lower. */
    open val register: Register? get() = null

    open val level: Level? get() = null

    /** 해체 or 해요체, which 만 does not follow: 먹지만 is -지만. */
    val casual: Boolean get() = level == Level.HAE || level == Level.HAEYO

    /** 요 may follow: 먹지요. */
    open val takesYo: Boolean get() = false

    /** 하 may contract before it: 생각지, 흔치, 간편케. */
    open val contractsHa: Boolean get() = false

    /** Its last word is a noun, which particles and the copula may follow: 갈 때도, 갈 때다. */
    open val endsInNoun: Boolean get() = false

    /** The whole clause may be used as a noun: 하는지를, 좋아서였다. */
    open val actsAsNoun: Boolean get() = false

    /** 보조사 may follow: 먹고만. */
    open val takesParticles: Boolean get() = true

    open val particleCat: ParticleCat? get() = null

    /** The pair is written vowel form first: 와/과. */
    open val vowelFirst: Boolean get() = false

    /** The particle this one is a contraction of: ㄹ for 을/를. */
    open val shortFor: String? get() = null

    /** Spellings as good as the pattern, each shown as written: -(으)ㄴ 후 beside -(으)ㄴ 후에. */
    open val otherForms: Set<String> get() = emptySet()

    /** Labelled colloquial, and shown as the pattern with a note: 깐 for 까. */
    open val colloquialForms: Set<String> get() = emptySet()

    /** The same, labelled nonstandard: 께 for 게. */
    open val misspellings: Set<String> get() = emptySet()

    /** Every spelling. Read when [Grammar] loads, which reports each one it cannot read. */
    val variants: List<Variant> by lazy { variants(kind, pattern, otherForms, colloquialForms, misspellings) }

    final override fun toString(): String = "${kind.label} $pattern"
}

/** 선어말 어미. */
internal data class Prefinal(
    override val pattern: String,
    override val meaning: String,
    /** They stack in increasing order, each at most once. */
    val order: Int,
    override val onlyAfter: Set<String>? = null,
    override val notAfter: Set<String> = emptySet(),
    override val onlyAfterConsonant: Boolean = false,
    /** Conditions that name this pre-final cover the new one too: 었었 counts as 었. */
    val countsAs: String? = null,
    override val register: Register? = null,
    override val misspellings: Set<String> = emptySet(),
) : GrammarLine(Kind.PREFINAL) {
    /** What conditions call it: 었 for -았/었/였-. */
    val name: String get() = variants.first().head.piece.written
}

/** 종결 어미. */
internal data class Final(
    override val pattern: String,
    override val meaning: String,
    override val level: Level,
    override val usedWith: Set<Cat> = emptySet(),
    override val onlyAfter: Set<String>? = null,
    override val notAfter: Set<String> = emptySet(),
    override val colloquialAfter: Set<String> = emptySet(),
    override val onlyAfterConsonant: Boolean = false,
    override val takesYo: Boolean = level == Level.HAE,
    /** Only ever a question: 갈 테니. is -(으)니, 갔니? is -니. */
    val asks: Boolean = false,
    override val actsAsNoun: Boolean = false,
    override val register: Register? = null,
    override val otherForms: Set<String> = emptySet(),
    override val colloquialForms: Set<String> = emptySet(),
    override val misspellings: Set<String> = emptySet(),
) : GrammarLine(Kind.FINAL)

/** 연결 어미. */
internal data class Connective(
    override val pattern: String,
    override val meaning: String,
    override val usedWith: Set<Cat> = emptySet(),
    override val onlyAfter: Set<String>? = null,
    override val notAfter: Set<String> = emptySet(),
    override val colloquialAfter: Set<String> = emptySet(),
    override val takesYo: Boolean = true,
    override val takesParticles: Boolean = true,
    override val contractsHa: Boolean = false,
    override val endsInNoun: Boolean = false,
    override val actsAsNoun: Boolean = false,
    override val register: Register? = null,
    override val otherForms: Set<String> = emptySet(),
    override val colloquialForms: Set<String> = emptySet(),
    override val misspellings: Set<String> = emptySet(),
) : GrammarLine(Kind.CONN)

/** 관형사형 어미. */
internal data class Adnominal(
    override val pattern: String,
    override val meaning: String,
    override val usedWith: Set<Cat> = emptySet(),
    override val notAfter: Set<String> = emptySet(),
    override val colloquialAfter: Set<String> = emptySet(),
) : GrammarLine(Kind.ADN)

/** 명사형 어미. */
internal data class Nominalizer(
    override val pattern: String,
    override val meaning: String,
    override val notAfter: Set<String> = emptySet(),
) : GrammarLine(Kind.NOM)

/** An auxiliary, bound-noun pattern or other grammar that ends in a predicate or (이)다. It follows the stem or -(으)시-. */
internal data class Construction(
    override val pattern: String,
    override val meaning: String,
    override val usedWith: Set<Cat> = emptySet(),
    /** More than the stem and -(으)시-: 었 for 갔을 수도 있다. */
    val alsoAfter: Set<String> = emptySet(),
    override val notAfter: Set<String> = emptySet(),
    override val colloquialAfter: Set<String> = emptySet(),
    /** What the endings on its verb start with, if it takes only a few: 해 달라, 해 다오. */
    val takesOnly: Set<String> = emptySet(),
    /** Its verb is an adjective after an adjective: 예쁘지 않다고, but 먹지 않는다고. */
    val sameCategory: Boolean = false,
    override val contractsHa: Boolean = false,
    override val register: Register? = null,
    override val otherForms: Set<String> = emptySet(),
    override val colloquialForms: Set<String> = emptySet(),
    override val misspellings: Set<String> = emptySet(),
) : GrammarLine(Kind.CONS) {
    override val onlyAfter: Set<String> = setOf(STEM, 시) + alsoAfter
}

/** A construction in -고 하다 whose 고 may drop and 하 may then fuse: 간다고 해도, 간다 해도, 간대도. */
internal data class Quotative(
    override val pattern: String,
    override val meaning: String,
    override val usedWith: Set<Cat> = emptySet(),
    override val onlyAfter: Set<String>? = null,
    override val notAfter: Set<String> = emptySet(),
    override val colloquialAfter: Set<String> = emptySet(),
    override val register: Register? = null,
    override val otherForms: Set<String> = emptySet(),
    override val colloquialForms: Set<String> = emptySet(),
    override val misspellings: Set<String> = emptySet(),
) : GrammarLine(Kind.CONS)

/** Grammar that starts with a particle: 에 대하다, 을/를 위하다, 에도 불구하고. It ends in a predicate, (이)다 or a fixed word. */
internal data class Phrase(
    override val pattern: String,
    override val meaning: String,
    override val vowelFirst: Boolean = false,
    override val register: Register? = null,
    override val otherForms: Set<String> = emptySet(),
    override val colloquialForms: Set<String> = emptySet(),
    override val misspellings: Set<String> = emptySet(),
) : GrammarLine(Kind.PHRASE)

/** After a whole quoted sentence. */
internal data class QuoteMarker(
    override val pattern: String,
    override val meaning: String,
) : GrammarLine(Kind.QUOTE)

/** 조사. */
internal data class Particle(
    override val pattern: String,
    override val meaning: String,
    override val particleCat: ParticleCat,
    override val onlyAfterConsonant: Boolean = false,
    val onlyAfterVowel: Boolean = false,
    /** The noun it follows has at least this many syllables. */
    val minSyllables: Int = 0,
    /** May also follow a finished sentence: 했다만. */
    val afterSentence: Boolean = false,
    /** Follows nothing but a finished sentence: 했네그려. */
    val onlyAfterSentence: Boolean = false,
    /** Nothing follows it: 사랑이란. */
    val endsWord: Boolean = false,
    /** Connectives it may follow inside a construction, where otherwise only 보조사 stand: 먹지를 않다. */
    val afterConnectives: Set<String> = emptySet(),
    override val vowelFirst: Boolean = false,
    override val shortFor: String? = null,
    override val register: Register? = null,
    override val otherForms: Set<String> = emptySet(),
    override val colloquialForms: Set<String> = emptySet(),
    override val misspellings: Set<String> = emptySet(),
) : GrammarLine(Kind.PARTICLE)

/** 파생 접미사. */
internal data class Suffix(
    override val pattern: String,
    override val meaning: String,
    /** What the derived word is. */
    val makes: Set<Cat>,
    /** The derived word is flagged when the noun has no word in this: 시키다 where there is no 하다. */
    val expects: String? = null,
    /** Whether 이다 follows: 유진이다 is 유진 + 이다, not 유진 + -이 + 이다. */
    val takesCopula: Boolean = true,
    override val onlyAfterConsonant: Boolean = false,
) : GrammarLine(Kind.DERIV) {
    /** A derived predicate conjugates as its suffix's shape usually does: -답다 like other ㅂ stems. */
    val conjugation: StemClass? by lazy {
        if (pattern.endsWith("다")) StemClasses.shapeReadings(pattern.removePrefix("-").dropLast(1)).first().cls else null
    }
}

internal enum class Kind(val label: String) {
    PREFINAL("pre-final ending"),
    FINAL("final ending"),
    CONN("connective ending"),
    ADN("adnominal ending"),
    NOM("nominalizer"),
    PARTICLE("particle"),
    QUOTE("quotation marker"),
    CONS("construction"),
    DERIV("derivational suffix"),
    PHRASE("particle phrase"),
}

/** Speech levels (상대 높임법). */
internal enum class Level {
    HAERA, // 해라체
    HAE, // 해체
    HAEYO, // 해요체
    HAGE, // 하게체
    HAO, // 하오체
    HASIPSIO, // 하십시오체
}

/** Particle categories, which decide stacking. */
internal enum class ParticleCat(val label: String) {
    CASE("case particle"),
    GEN("possessive particle"),
    ADV("adverbial particle"),
    CONJ("conjunctive particle"),
    AUX("auxiliary particle (보조사)"),
    YO("politeness particle"),
    VOC("vocative particle"),
}

internal enum class Cat { VERB, ADJ, EXIST, ADV, NOUN }
