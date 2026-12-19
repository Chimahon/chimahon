package chimahon.dictionary.ko.morph

import chimahon.dictionary.ko.morph.Hangul.NONE

/** What a grammar line is. */
internal enum class Kind(val code: String, val label: String) {
    PREFINAL("prefinal", "pre-final ending"),
    FINAL("final", "final ending"),
    CONN("conn", "connective ending"),
    ADN("adn", "adnominal ending"),
    NOM("nom", "nominalizer"),
    PARTICLE("particle", "particle"),
    QUOTE("quote", "quotation marker"),
    CONS("cons", "construction"),
    DERIV("deriv", "derivational suffix"),
    ;

    companion object {
        private val byCode = entries.associateBy { it.code }
        fun fromCode(code: String): Kind? = byCode[code]
    }
}

/** Speech levels. 요 may follow 해-level finals and connectives unless a line says otherwise. */
internal enum class Level(val code: String) {
    HAERA("해라"), HAE("해"), HAEYO("해요"), HAGE("하게"), HAO("하오"), HASIPSIO("하십시오");

    companion object {
        private val byCode = entries.associateBy { it.code }
        fun fromCode(code: String): Level? = byCode[code]
    }
}

/** Particle categories, which decide stacking. */
internal enum class ParticleCat(val code: String, val label: String) {
    CASE("case", "case particle"),
    GEN("gen", "possessive particle"),
    ADV("adv", "adverbial particle"),
    CONJ("conj", "conjunctive particle"),
    AUX("aux", "auxiliary particle (보조사)"),
    YO("yo", "politeness particle"),
    VOC("voc", "vocative particle"),
    ;

    companion object {
        private val byCode = entries.associateBy { it.code }
        fun fromCode(code: String): ParticleCat? = byCode[code]
    }
}

/** Word categories used by soft host conditions. */
internal enum class Cat(val code: String) {
    VERB("verb"), ADJ("adj"), EXIST("exist"), ADV("adv"), NOUN("noun");

    companion object {
        private val byCode = entries.associateBy { it.code }
        fun fromCode(code: String): Cat? = byCode[code]
    }
}

/**
 * The verb-present markers and allomorph pairs, resolved against the host at analysis time.
 *
 * - `(ㄴ/는)X`: 는X after a consonant, ㄴX as a final after a vowel or ㄹ, for a present verb; X otherwise.
 * - `(는)X`, `(느)X`: 는X / 느X for a present verb; X otherwise.
 * - `(느/으)X`: 느X (or X) for a present verb; (으)X (or X) otherwise.
 * - `(으)ㄴ/는X`: 는X for a present verb; (으)ㄴX otherwise.
 * - `(이)X`: 이X after a consonant, X after a vowel.
 * - `X/Y`: X after a consonant, Y after a vowel (`vc` reverses the order, as in 와/과).
 */
internal enum class Marker { NONE, NEUN_N, NEUN, NEU, NEU_EU, EU_N_NEUN, I, PAIR }

/** The first piece of a line: the ending that attaches to what comes before. */
internal data class Head(
    val marker: Marker,
    val piece: Piece,
    /** For [Marker.PAIR]: the form after a consonant and after a vowel. */
    val pair: Pair<String, String>? = null,
)

/** One step of a line after its head. */
internal sealed interface Segment {
    /**
     * A space that may be dropped, with licensed particles before it. One written `~` (the standard
     * spelling joins the words) is shown without a space but behaves the same.
     */
    data object Junction : Segment

    /** A fixed word: the bound noun 수, 거, the second half of 말락. */
    data class Literal(val text: String) : Segment

    /** The predicate a construction ends in; the word inflects from here like that predicate. */
    data class Pred(val lemma: String) : Segment {
        val stem: String get() = lemma.dropLast(1)
    }

    /** A construction that ends in the copula: `-고 난리(이)다`. */
    data object Copula : Segment
}

/** One spelling of a line after `{a|b}` groups are chosen. */
internal data class Variant(
    /** The pattern with the chosen alternatives: what the breakdown shows. */
    val label: String,
    val register: Register?,
    val head: Head,
    val rest: List<Segment>,
) {
    /** The label as the breakdown shows it (`~` joins words). */
    val display: String = label.replace("~", "")
}

/** One line of a `.kg` file. */
internal data class GrammarLine(
    val source: String,
    val lineNumber: Int,
    val pattern: String,
    val kind: Kind,
    val gloss: String,
    val level: Level?,
    val moods: Set<String>,
    /** Soft host conditions (verb / adj / exist); empty means any. `cop` is hard. */
    val hostCats: Set<Cat>,
    val copulaOnly: Boolean,
    /** Morphemes allowed immediately before: pre-final keys, `stem`, or lemmas; null = any. */
    val after: Set<String>?,
    val not: Set<String>,
    /** C / V: the host must end in a consonant / vowel. */
    val shape: Char?,
    val register: Register?,
    val yo: Boolean?,
    /** `는+:었,겠`: use the 는 form after these pre-finals. */
    val neunAfter: Set<String>,
    val contract: Boolean,
    val showContracted: Boolean,
    /** A particle that may also follow a sentence ender (했다만, 합니다만). */
    val ender: Boolean,
    val order: Int,
    val particleCat: ParticleCat?,
    val vowelFirst: Boolean,
    val minHostSyllables: Int,
    // Derivation
    val derivTo: Set<Cat>,
    val derivClass: StemClass?,
    val prefer: String?,
    val variants: List<Variant>,
) {
    /** The identity used by `after:` / `not:`: 었 for -았/었/였-, 시 for -(으)시-. */
    val key: String = variants.first().head.piece.written

    /** 요 may follow: 해-level finals and connectives by default. */
    val takesYo: Boolean = yo ?: when (kind) {
        Kind.CONN -> true
        Kind.FINAL -> level == Level.HAE
        else -> false
    }

    override fun toString(): String = "$source:$lineNumber $pattern"
}

internal class GrammarParseException(message: String) : RuntimeException(message)

/**
 * Parser for the learner notation (see `resources/ko/grammar/README.md`). One line per morpheme:
 *
 * ```
 * <pattern>   <kind> [attributes…]   "gloss"
 * ```
 */
internal object GrammarFile {

    /** The `after:` value for "directly after the stem" (or a construction's predicate). */
    const val STEM = "stem"

    fun parse(source: String, text: String): List<GrammarLine> {
        val out = ArrayList<GrammarLine>()
        text.lineSequence().forEachIndexed { index, raw ->
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return@forEachIndexed
            try {
                out += parseLine(source, index + 1, line)
            } catch (e: GrammarParseException) {
                throw GrammarParseException("$source:${index + 1}: ${e.message} in `$raw`")
            }
        }
        return out
    }

    private val kindWords = Kind.entries.map { it.code }.toSet()
    private val spaces = Regex("\\s+")
    private val moodList = Regex("[a-z]+(\\|[a-z]+)*")
    private val moods = setOf("decl", "q", "imp", "prop", "excl", "promise", "warn")
    private val groupRegex = Regex("\\{([^\\{\\}]*)\\}") // every brace escaped: Android's ICU rejects a bare }

    fun parseLine(source: String, lineNumber: Int, line: String): GrammarLine {
        val quote = line.indexOf('"')
        if (quote < 0 || !line.endsWith("\"") || quote == line.length - 1) throw GrammarParseException("missing \"gloss\"")
        val gloss = line.substring(quote + 1, line.length - 1)
        val tokens = line.substring(0, quote).trim().split(spaces)
        val kindIndex = tokens.indexOfFirst { it in kindWords }
        if (kindIndex <= 0) throw GrammarParseException("missing pattern or kind")
        val pattern = tokens.subList(0, kindIndex).joinToString(" ")
        val kind = Kind.fromCode(tokens[kindIndex])!!

        var level: Level? = null
        val moods = HashSet<String>()
        val hostCats = HashSet<Cat>()
        var copulaOnly = false
        var after: MutableSet<String>? = null
        var afterGiven = false
        val not = HashSet<String>()
        var shape: Char? = null
        var register: Register? = null
        var yo: Boolean? = null
        val neunAfter = HashSet<String>()
        var contract = false
        var showContracted = false
        var ender = false
        var order = 0
        var particleCat: ParticleCat? = null
        var vowelFirst = false
        var minHost = 0
        val derivTo = HashSet<Cat>()
        var derivClass: StemClass? = null
        var prefer: String? = null

        val given = HashSet<String>()
        for (attr in tokens.drop(kindIndex + 1)) {
            // Each attribute once, and only on the kinds it applies to.
            val (name, kinds) = attributeOf(attr)
            if (!given.add(name)) throw GrammarParseException("`$name` given twice")
            if (kinds != null && kind !in kinds) throw GrammarParseException("`$attr` does not apply to ${kind.code}")
            when {
                Level.fromCode(attr) != null -> level = Level.fromCode(attr)
                attr == "verb" || attr == "adj" || attr == "exist" -> hostCats += Cat.fromCode(attr)!!
                attr == "cop" -> copulaOnly = true
                attr.startsWith("after:") -> for (v in values(attr)) {
                    when (v) {
                        "C" -> shape = 'C'
                        "V" -> shape = 'V'
                        "any" -> afterGiven = true
                        else -> {
                            afterGiven = true
                            (after ?: HashSet<String>().also { after = it }).add(v)
                        }
                    }
                }
                attr.startsWith("not:") -> not += values(attr)
                attr.startsWith("reg:") -> register = Register.fromCode(attr.removePrefix("reg:"))
                    ?: throw GrammarParseException("unknown register $attr")
                attr == "+요" -> yo = true
                attr == "-요" -> yo = false
                attr.startsWith("는+:") -> neunAfter += values(attr)
                attr == "contract:고하" -> contract = true
                attr == "show:contracted" -> showContracted = true
                attr == "ender" -> ender = true
                attr.startsWith("order:") -> order = attr.removePrefix("order:").toIntOrNull()
                    ?: throw GrammarParseException("bad $attr")
                attr == "vc" -> vowelFirst = true
                attr.startsWith("min:") -> minHost = attr.removePrefix("min:").toIntOrNull()
                    ?: throw GrammarParseException("bad $attr")
                ParticleCat.fromCode(attr) != null -> particleCat = ParticleCat.fromCode(attr)
                attr.startsWith("noun→") -> for (v in attr.removePrefix("noun→").split('|')) {
                    derivTo += Cat.fromCode(v)?.takeIf { it in DERIVED } ?: throw GrammarParseException("bad $attr")
                }
                attr.startsWith("class=") -> derivClass = when (val c = attr.removePrefix("class=")) {
                    "하" -> StemClass.HA
                    "regular" -> StemClass.REGULAR
                    "ㅂ" -> StemClass.B_WU
                    else -> StemClass.fromCode(c) ?: throw GrammarParseException("bad $attr")
                }
                attr.startsWith("prefer:") -> prefer = attr.removePrefix("prefer:")
                else -> moods += attr.split('|')
            }
        }
        if (kind == Kind.PARTICLE && particleCat == null) throw GrammarParseException("particle without a category")
        if (!afterGiven) {
            // Constructions attach to the bare stem or -(으)시- unless they say otherwise
            // (quotatives and -(으)ㄹ 거다 also follow 었); copula endings follow 이 / 아니 directly.
            if (kind == Kind.CONS) after = hashSetOf(STEM, "시")
            if (copulaOnly) after = hashSetOf(STEM)
        }

        val variants = expand(pattern).map { (label, reg) -> compileVariant(label, reg, kind) }
        return GrammarLine(
            source = source, lineNumber = lineNumber, pattern = pattern, kind = kind, gloss = gloss,
            level = level, moods = moods, hostCats = hostCats, copulaOnly = copulaOnly, after = after, not = not,
            shape = shape, register = register, yo = yo, neunAfter = neunAfter, contract = contract,
            showContracted = showContracted, ender = ender, order = order, particleCat = particleCat,
            vowelFirst = vowelFirst, minHostSyllables = minHost, derivTo = derivTo, derivClass = derivClass,
            prefer = prefer, variants = variants,
        )
    }

    /** What a `noun→` derivation may make. */
    private val DERIVED = setOf(Cat.VERB, Cat.ADJ, Cat.ADV, Cat.NOUN)

    /**
     * An attribute's name (for the once-only check) and the kinds it applies to (null: any), or
     * an error for a word that is no attribute.
     */
    private fun attributeOf(attr: String): Pair<String, Set<Kind>?> = when {
        Level.fromCode(attr) != null -> "level" to setOf(Kind.FINAL)
        attr == "verb" || attr == "adj" || attr == "exist" || attr == "cop" -> attr to null
        attr == "+요" || attr == "-요" -> "요" to null
        attr == "contract:고하" || attr == "show:contracted" -> attr to setOf(Kind.CONS)
        attr.startsWith("order:") -> "order" to setOf(Kind.PREFINAL)
        attr == "ender" || attr == "vc" || attr.startsWith("min:") -> attr.substringBefore(':') to setOf(Kind.PARTICLE)
        ParticleCat.fromCode(attr) != null -> "category" to setOf(Kind.PARTICLE)
        attr.startsWith("noun→") -> "noun→" to setOf(Kind.DERIV)
        attr.startsWith("class=") -> "class" to setOf(Kind.DERIV)
        attr.startsWith("prefer:") -> "prefer" to setOf(Kind.DERIV)
        attr.startsWith("after:") || attr.startsWith("not:") || attr.startsWith("는+:") || attr.startsWith("reg:") ->
            attr.substringBefore(':') to null
        attr.matches(moodList) && attr.split('|').all { it in moods } -> "mood" to setOf(Kind.FINAL)
        else -> throw GrammarParseException("unknown attribute `$attr`")
    }

    private fun values(attr: String): List<String> {
        val values = attr.substringAfter(':').split(',')
        if (values.any { it.isEmpty() }) throw GrammarParseException("empty value in `$attr`")
        return values
    }

    /**
     * Expands `{a|b}` groups. Groups with the same options agree: `-(으)ㄹ{락|랑} 말{락|랑} 하다`
     * yields the 락…락 and 랑…랑 spellings, never 락…랑. `{a|b:tag}` gives b the register tag.
     */
    fun expand(pattern: String): List<Pair<String, Register?>> {
        val groups = groupRegex.findAll(pattern).toList()
        if (groups.isEmpty()) return listOf(pattern to null)
        val distinct = LinkedHashMap<String, List<String>>()
        for (g in groups) distinct.getOrPut(g.groupValues[1]) { g.groupValues[1].split('|') }
        val keys = distinct.keys.toList()
        val out = ArrayList<Pair<String, Register?>>()
        fun rec(i: Int, choice: Map<String, String>) {
            if (i == keys.size) {
                var reg: Register? = null
                val label = groupRegex.replace(pattern) { m ->
                    val option = choice.getValue(m.groupValues[1])
                    val tag = option.substringAfter(':', "")
                    if (tag.isNotEmpty()) {
                        val r = Register.fromCode(tag) ?: throw GrammarParseException("unknown register `$tag`")
                        if (reg == null || r.penalty > reg!!.penalty) reg = r
                    }
                    option.substringBefore(':')
                }
                out += label to reg
                return
            }
            for (option in distinct.getValue(keys[i])) rec(i + 1, choice + (keys[i] to option))
        }
        rec(0, emptyMap())
        return out
    }

    private fun compileVariant(label: String, register: Register?, kind: Kind): Variant {
        // Split on junctions: a space, or `~` where the standard spelling joins the words.
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        for (c in label) {
            if (c == ' ' || c == '~') {
                if (current.isEmpty()) throw GrammarParseException("empty token")
                tokens += current.toString()
                current.clear()
            } else {
                current.append(c)
            }
        }
        tokens += current.toString()

        var first = tokens.first()
        if (kind != Kind.PARTICLE && kind != Kind.QUOTE) {
            if (!first.startsWith("-")) throw GrammarParseException("an ending must start with -")
            first = first.removePrefix("-")
            if (kind == Kind.PREFINAL) {
                if (!first.endsWith("-")) throw GrammarParseException("a pre-final must end with -")
                first = first.removeSuffix("-")
            }
        }

        val rest = ArrayList<Segment>()
        val head: Head
        if (kind == Kind.CONS && tokens.size == 1) {
            // -아/어/여지다: the predicate is written straight after the ending.
            val (h, body) = parseHead(first, kind, splitBody = true)
            head = h
            rest += predOrCopula(body)
        } else if (kind == Kind.DERIV) {
            if (tokens.size != 1) throw GrammarParseException("a suffix is one token")
            head = Head(Marker.NONE, Piece(Lead.PLAIN, first))
        } else {
            head = parseHead(first, kind, splitBody = false).first
        }
        for (i in 1 until tokens.size) {
            rest += Segment.Junction
            val token = tokens[i]
            val last = i == tokens.size - 1
            if (last && kind == Kind.CONS) rest += predOrCopula(token) else rest += literalOrCopula(token)
        }
        if (kind == Kind.CONS && rest.none { it is Segment.Pred || it is Segment.Copula }) {
            throw GrammarParseException("a construction must end in a predicate or (이)다")
        }
        return Variant(label, register, head, rest)
    }

    private fun predOrCopula(token: String): List<Segment> {
        if (token.endsWith("(이)다")) return literalOrCopula(token)
        if (!token.endsWith("다") || !Hangul.allSyllables(token)) throw GrammarParseException("`$token` is not a predicate")
        return listOf(Segment.Pred(token))
    }

    private fun literalOrCopula(token: String): List<Segment> {
        if (token.endsWith("(이)다")) {
            val noun = token.removeSuffix("(이)다")
            if (!Hangul.allSyllables(noun)) throw GrammarParseException("bad noun `$noun`")
            return listOf(Segment.Literal(noun), Segment.Copula)
        }
        if (!Hangul.allSyllables(token)) throw GrammarParseException("bad word `$token`")
        return listOf(Segment.Literal(token))
    }

    private val vowelHeads = listOf(
        "았었/었었/였었" to "었",
        "았/었/였" to "",
        "아/어/여" to "",
    )

    /** Parses the head token; with [splitBody] the body is returned separately (it is a predicate). */
    private fun parseHead(token: String, kind: Kind, splitBody: Boolean): Pair<Head, String> {
        fun body(s: String): String {
            if (!splitBody && s.isNotEmpty() && !s.all { Hangul.isSyllable(it) || Hangul.isJamo(it) }) {
                throw GrammarParseException("bad body `$s`")
            }
            return s
        }
        for ((prefix, extra) in vowelHeads) {
            if (token.startsWith(prefix)) {
                val jong = if (prefix == "아/어/여") NONE else 'ㅆ'
                val rest = token.removePrefix(prefix)
                return if (splitBody) {
                    Head(Marker.NONE, Piece(Lead.VOWEL, extra, jong)) to rest
                } else {
                    Head(Marker.NONE, Piece(Lead.VOWEL, extra + body(rest), jong)) to ""
                }
            }
        }
        if (splitBody) throw GrammarParseException("a one-word construction must start with 아/어/여")
        val markers = listOf(
            "(으)ㄴ/는" to Marker.EU_N_NEUN,
            "(ㄴ/는)" to Marker.NEUN_N,
            "(느/으)" to Marker.NEU_EU,
            "(는)" to Marker.NEUN,
            "(느)" to Marker.NEU,
            "(이)" to Marker.I,
        )
        for ((prefix, marker) in markers) {
            if (token.startsWith(prefix)) {
                val rest = body(token.removePrefix(prefix))
                if (rest.isEmpty()) throw GrammarParseException("nothing after $prefix")
                return Head(marker, Piece(Lead.PLAIN, rest)) to ""
            }
        }
        if (token.startsWith("(스)")) {
            val rest = body(token.removePrefix("(스)"))
            if (rest.firstOrNull() != 'ㅂ') throw GrammarParseException("(스) must be followed by ㅂ")
            return Head(Marker.NONE, Piece(Lead.SEU, rest)) to ""
        }
        if (token.startsWith("(으)")) {
            val rest = body(token.removePrefix("(으)"))
            if (rest.isEmpty()) throw GrammarParseException("nothing after (으)")
            return Head(Marker.NONE, Piece(Lead.EPEN, rest)) to ""
        }
        if (kind == Kind.PARTICLE && '/' in token) {
            val (a, b) = token.split('/').also { if (it.size != 2) throw GrammarParseException("bad pair `$token`") }
            if (!Hangul.allSyllables(a) || !Hangul.allSyllables(b)) throw GrammarParseException("bad pair `$token`")
            return Head(Marker.PAIR, Piece(Lead.PLAIN, a), a to b) to ""
        }
        val rest = body(token)
        if (rest.isEmpty()) throw GrammarParseException("empty ending")
        if (Hangul.isJamo(rest[0])) return Head(Marker.NONE, Piece(Lead.CODA, rest)) to ""
        return Head(Marker.NONE, Piece(Lead.PLAIN, rest)) to ""
    }
}
