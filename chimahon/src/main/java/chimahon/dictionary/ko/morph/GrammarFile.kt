package chimahon.dictionary.ko.morph

import chimahon.dictionary.ko.morph.Hangul.NONE

/** What a grammar line is; [tag] is how a `.kg` file names it. */
internal enum class Kind(val tag: String, val label: String) {
    PREFINAL("pre-final", "pre-final ending"),
    FINAL("final", "final ending"),
    CONN("connective", "connective ending"),
    ADN("adnominal", "adnominal ending"),
    NOM("nominalizer", "nominalizer"),
    PARTICLE("particle", "particle"),
    QUOTE("quote marker", "quotation marker"),
    CONS("construction", "construction"),
    DERIV("suffix", "derivational suffix"),
}

/** Speech levels. 요 may follow 해체 finals and connectives unless a line says otherwise. */
internal enum class Level(val tag: String) {
    HAERA("해라체"), HAE("해체"), HAEYO("해요체"), HAGE("하게체"), HAO("하오체"), HASIPSIO("하십시오체"),
}

/** Particle categories, which decide stacking. */
internal enum class ParticleCat(val tag: String, val label: String) {
    CASE("case", "case particle"),
    GEN("possessive", "possessive particle"),
    ADV("adverbial", "adverbial particle"),
    CONJ("conjunctive", "conjunctive particle"),
    AUX("보조사", "auxiliary particle (보조사)"),
    YO("요", "politeness particle"),
    VOC("vocative", "vocative particle"),
}

/** Word categories used by soft host conditions and by derivation. */
internal enum class Cat { VERB, ADJ, EXIST, ADV, NOUN }

/**
 * The verb-present markers and allomorph pairs, resolved against the host at analysis time.
 *
 * - `(ㄴ/는)X`: 는X after a consonant, ㄴX as a final after a vowel or ㄹ, for a present verb; X otherwise.
 * - `(는)X`, `(느)X`: 는X / 느X for a present verb; X otherwise.
 * - `(느/으)X`: 느X (or X) for a present verb; (으)X (or X) otherwise.
 * - `(으)ㄴ/는X`: 는X for a present verb; (으)ㄴX otherwise.
 * - `(이)X`: 이X after a consonant, X after a vowel.
 * - `X/Y`: X after a consonant, Y after a vowel (`[vowel form first]` reverses it, as in 와/과).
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
    /**
     * The pattern with the chosen alternatives: what the breakdown shows. An option with a
     * register is a spelling of its group's first option and shows that one (할꺼야 shows
     * `-(으)ㄹ 거(이)다`), with [spelling] saying so.
     */
    val label: String,
    val register: Register?,
    val head: Head,
    val rest: List<Segment>,
    /** How this spelling differs from the label: `꺼 for 거`. */
    val spelling: String? = null,
) {
    /** The label as the breakdown shows it (`~` joins words). */
    val display: String = label.replace("~", "")
}

/** One entry of a `.kg` file, with the tags of its section and its own. */
internal data class GrammarLine(
    val source: String,
    val lineNumber: Int,
    val pattern: String,
    val kind: Kind,
    val gloss: String,
    val level: Level?,
    /** Soft host conditions (`[verbs]`, `[adjectives]`, `[있다/없다]`); empty means any. */
    val hostCats: Set<Cat>,
    /** `[copula only]`: only after 이다 / 아니다 (a hard condition). */
    val copulaOnly: Boolean,
    /** Morphemes allowed immediately before: pre-final keys, `stem`, or lemmas; null = any. */
    val after: Set<String>?,
    val not: Set<String>,
    /** `[colloquial after …]`: also allowed after these, whatever [after] and [not] say, as colloquial. */
    val spokenAfter: Set<String>,
    /** `[like -었-]`: conditions that name that pre-final cover this one too. */
    val like: String?,
    /** `[also after -지]`: inside a construction these connectives take this particle too, not only 보조사. */
    val alsoAfter: Set<String>,
    /** C / V: the host must end in a consonant / vowel. */
    val shape: Char?,
    val register: Register?,
    val yo: Boolean?,
    /** `[는 form after -었- -겠-]`: use the 는 form after these pre-finals. */
    val neunAfter: Set<String>,
    /** `[quotative]`: 고 may drop and 하 may then fuse (간다 하지, 간대도). */
    val contract: Boolean,
    /** `[하 may contract]`: after a stem in 하, 하 may drop or fuse into the ending (생각지, 흔치, 간편케). */
    val haContracts: Boolean,
    /** `[ends in a noun]`: the shortest spelling ends in a noun that particles and the copula may follow (갈 때야). */
    val endsInNoun: Boolean,
    /** `[no particles]`: no 보조사 follows (학생이라는 is -라고 하는, never -라 + 는). */
    val noParticles: Boolean,
    /** `[used as a noun]`: the clause takes case particles and the copula (하는지를, 좋아서였다). */
    val asNoun: Boolean,
    /** `[short for 을/를]`: a particle that is a contraction of another (ㄹ for 를). */
    val shortFor: String?,
    val showContracted: Boolean,
    /** A particle that may also follow a sentence ender (했다만, 합니다만). */
    val ender: Boolean,
    val order: Int,
    val particleCat: ParticleCat?,
    val vowelFirst: Boolean,
    val minHostSyllables: Int,
    // Derivation
    val derivTo: Set<Cat>,
    /** How a derived predicate conjugates: as its suffix's shape usually does (-답다 like ㅂ stems). */
    val derivClass: StemClass?,
    /** `[expects X하다]`: the derived reading is flagged when the base lacks this form. */
    val prefer: String?,
    val variants: List<Variant>,
) {
    /** The identity used by `[after …]` / `[not after …]`: 었 for -았/었/였-, 시 for -(으)시-. */
    val key: String = variants.first().head.piece.written

    /** 요 may follow: 해체 finals and connectives by default. */
    val takesYo: Boolean = yo ?: when (kind) {
        Kind.CONN -> true
        Kind.FINAL -> level == Level.HAE
        else -> false
    }

    override fun toString(): String = "$source:$lineNumber $pattern"
}

internal class GrammarParseException(message: String) : RuntimeException(message)

/**
 * Parser for the grammar files (see `chimahon/KOREAN_GRAMMAR.md`). A line made only of
 * `[tags]` starts a section; every entry below it has those tags as well as its own:
 *
 * ```
 * [final] [해체]
 * -(으)ㄹ까          shall (I/we) …?; I wonder
 * -(으)ㄹ{게|께:nonstandard}  I'll … (for you)  [verbs]
 * ```
 */
internal object GrammarFile {

    /** The kinds that attach to a predicate. */
    private val PREDICATE_KINDS = setOf(Kind.PREFINAL, Kind.FINAL, Kind.CONN, Kind.ADN, Kind.NOM, Kind.CONS)

    /** The `[after …]` value for "directly after the stem" (or a construction's predicate). */
    const val STEM = "stem"

    fun parse(source: String, text: String): List<GrammarLine> {
        val out = ArrayList<GrammarLine>()
        var section: Tags? = null
        text.lineSequence().forEachIndexed { index, raw ->
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return@forEachIndexed
            try {
                if (line.startsWith("[")) {
                    val (rest, tags) = trailingTags(line)
                    if (rest.isNotEmpty()) throw GrammarParseException("a section header is only [tags]")
                    section = Tags().apply { applyAll(tags) }
                } else {
                    val tags = section ?: throw GrammarParseException("an entry before the first [section]")
                    out += parseEntry(source, index + 1, line, tags)
                }
            } catch (e: GrammarParseException) {
                throw GrammarParseException("$source:${index + 1}: ${e.message} in `$raw`")
            }
        }
        return out
    }

    private val gap = Regex("\\t|\\s{2,}")
    private val spaces = Regex("[\\s,]+")
    private val groupRegex = Regex("\\{([^\\{\\}]*)\\}") // every brace escaped: Android's ICU rejects a bare }

    /** Splits `text [a] [b]` into the text and its trailing bracketed tags. */
    fun trailingTags(line: String): Pair<String, List<String>> {
        var rest = line.trimEnd()
        val tags = ArrayList<String>()
        while (rest.endsWith("]")) {
            val open = rest.lastIndexOf('[')
            if (open < 0) throw GrammarParseException("unmatched ]")
            tags.add(0, rest.substring(open + 1, rest.length - 1).trim())
            rest = rest.substring(0, open).trimEnd()
        }
        if ('[' in rest || ']' in rest) throw GrammarParseException("tags go in [brackets] at the end of the line")
        return rest to tags
    }

    /** An entry: `pattern  gloss  [tags]`, the pattern and the gloss two spaces apart. */
    fun parseEntry(source: String, lineNumber: Int, line: String, section: Tags): GrammarLine {
        val (body, own) = trailingTags(line)
        val cut = gap.find(body) ?: throw GrammarParseException("put two spaces between the pattern and its gloss")
        val pattern = body.substring(0, cut.range.first)
        val gloss = body.substring(cut.range.last + 1).trim()
        if (gloss.isEmpty()) throw GrammarParseException("no gloss")
        val t = section.copy().apply { applyAll(own) }
        return t.build(source, lineNumber, pattern, gloss)
    }

    /**
     * The tags in force for one entry: its section's, then its own, which replace a section tag
     * of the same kind (`[no 요]` over `[takes 요]`, `[adjectives]` over `[verbs]`).
     */
    class Tags {
        private var kind: Kind? = null
        private var level: Level? = null
        private var category: ParticleCat? = null
        private var hostCats: Set<Cat> = emptySet()
        private var copulaOnly = false
        private var after: Set<String>? = null
        private var afterGiven = false
        private var shape: Char? = null
        private var not: Set<String> = emptySet()
        private var spokenAfter: Set<String> = emptySet()
        private var like: String? = null
        private var alsoAfter: Set<String> = emptySet()
        private var neunAfter: Set<String> = emptySet()
        private var register: Register? = null
        private var yo: Boolean? = null
        private var contract = false
        private var haContracts = false
        private var endsInNoun = false
        private var noParticles = false
        private var asNoun = false
        private var shortFor: String? = null
        private var showContracted = false
        private var ender = false
        private var order: Int? = null
        private var vowelFirst = false
        private var minHost = 0
        private var derivTo: Set<Cat> = emptySet()
        private var prefer: String? = null

        /** Which tags each kind takes, beyond those any kind may have. */
        private val given = HashMap<String, Set<Kind>?>()

        fun copy(): Tags = Tags().also { c ->
            c.kind = kind; c.level = level; c.category = category; c.hostCats = hostCats
            c.copulaOnly = copulaOnly; c.after = after; c.afterGiven = afterGiven; c.shape = shape
            c.not = not; c.neunAfter = neunAfter; c.register = register; c.yo = yo; c.contract = contract
            c.haContracts = haContracts; c.endsInNoun = endsInNoun; c.noParticles = noParticles; c.asNoun = asNoun; c.shortFor = shortFor
            c.showContracted = showContracted; c.ender = ender; c.order = order; c.vowelFirst = vowelFirst
            c.spokenAfter = spokenAfter; c.like = like; c.alsoAfter = alsoAfter
            c.minHost = minHost; c.derivTo = derivTo; c.prefer = prefer
            c.given.putAll(given)
        }

        fun applyAll(tags: List<String>) {
            val touched = HashSet<String>()
            for (tag in tags) apply(tag, touched)
        }

        private fun apply(tag: String, touched: MutableSet<String>) {
            val lower = tag.lowercase()
            /** Marks [slot] set by this line: once per line, and only on [kinds] (null: any). */
            fun slot(slot: String, kinds: Set<Kind>? = null) {
                if (!touched.add(slot)) throw GrammarParseException("[$tag]: $slot given twice")
                given[slot] = kinds
            }
            fun host(cat: Cat) {
                slot(lower)
                // The first host tag of a line replaces the section's.
                if (touched.add("host")) hostCats = emptySet()
                hostCats = hostCats + cat
            }
            val kindTag = Kind.entries.firstOrNull { it.tag == lower }
            val levelTag = Level.entries.firstOrNull { it.tag == tag }
            val categoryTag = ParticleCat.entries.firstOrNull { it.tag == lower }
            val registerTag = Register.fromTag(tag)
            val orderTag = Regex("order (\\d+)").matchEntire(lower)
            val minTag = Regex("nouns of (\\d+)\\+ syllables").matchEntire(lower)
            when {
                kindTag != null -> { slot("kind"); kind = kindTag }
                levelTag != null -> { slot("speech level", setOf(Kind.FINAL)); level = levelTag }
                categoryTag != null -> { slot("particle category", setOf(Kind.PARTICLE)); category = categoryTag }
                registerTag != null -> { slot("register"); register = registerTag }
                lower == "verbs" -> host(Cat.VERB)
                lower == "adjectives" -> host(Cat.ADJ)
                lower == "있다/없다" -> host(Cat.EXIST)
                lower == "copula only" -> { slot(lower); copulaOnly = true }
                lower == "after a consonant" || lower == "after a vowel" -> {
                    slot("consonant / vowel")
                    shape = if (lower.endsWith("consonant")) 'C' else 'V'
                }
                lower == "after sentence enders" -> { slot(lower, setOf(Kind.PARTICLE)); ender = true }
                lower == "after anything" -> { slot("after"); afterGiven = true; after = null }
                lower.startsWith("colloquial after ") -> { slot("colloquial after"); spokenAfter = values(tag.substring(17)) }
                lower.startsWith("like ") -> {
                    slot("like", setOf(Kind.PREFINAL))
                    like = values(tag.substring(5)).singleOrNull() ?: throw GrammarParseException("[$tag]: like one pre-final")
                }
                lower.startsWith("also after ") -> {
                    slot("also after", setOf(Kind.PARTICLE))
                    alsoAfter = tag.substring(11).trim().split(spaces).map {
                        if (!it.startsWith("-") || it.length < 2) throw GrammarParseException("`$it` is not a connective such as -지")
                        it.substring(1)
                    }.toSet()
                }
                lower.startsWith("not after ") -> { slot("not after"); not = values(tag.substring(10)) }
                lower.startsWith("는 form after ") -> { slot("는 form after"); neunAfter = values(tag.substring(13)) }
                lower.startsWith("after ") -> { slot("after"); afterGiven = true; after = values(tag.substring(6)) }
                lower == "takes 요" || lower == "no 요" -> { slot("요"); yo = lower == "takes 요" }
                lower == "quotative" -> { slot(lower, setOf(Kind.CONS)); contract = true }
                lower == "하 may contract" -> { slot(lower, PREDICATE_KINDS); haContracts = true }
                lower == "used as a noun" -> { slot(lower, setOf(Kind.CONN, Kind.FINAL)); asNoun = true }
                lower == "ends in a noun" -> { slot(lower, setOf(Kind.CONN)); endsInNoun = true }
                lower == "no particles" -> { slot(lower, setOf(Kind.CONN)); noParticles = true }
                lower.startsWith("short for ") -> { slot("short for", setOf(Kind.PARTICLE)); shortFor = tag.substring(10).trim() }
                lower == "show contracted" -> { slot(lower, setOf(Kind.CONS)); showContracted = true }
                orderTag != null -> { slot("order", setOf(Kind.PREFINAL)); order = orderTag.groupValues[1].toInt() }
                lower == "vowel form first" -> { slot(lower, setOf(Kind.PARTICLE)); vowelFirst = true }
                minTag != null -> { slot("noun length", setOf(Kind.PARTICLE)); minHost = minTag.groupValues[1].toInt() }
                lower.startsWith("makes ") -> {
                    slot("makes", setOf(Kind.DERIV))
                    derivTo = tag.substring(6).split(Regex(",|\\s+or\\s+|\\s+and\\s+")).map {
                        when (it.trim().lowercase()) {
                            "verbs" -> Cat.VERB
                            "adjectives" -> Cat.ADJ
                            "adverbs" -> Cat.ADV
                            "nouns" -> Cat.NOUN
                            else -> throw GrammarParseException("[$tag]: makes verbs, adjectives, adverbs or nouns")
                        }
                    }.toSet()
                }
                lower.startsWith("expects x") -> {
                    slot("expects", setOf(Kind.DERIV))
                    val form = tag.substring(9)
                    if (!form.endsWith("다") || !Hangul.allSyllables(form)) throw GrammarParseException("[$tag]: expects X<predicate>, as in X하다")
                    prefer = form
                }
                else -> throw GrammarParseException("unknown tag [$tag]")
            }
        }

        /**
         * `[after …]` values: `stem`, a pre-final in its short form (`-었-`, `-시-`), or a
         * predicate (`있다`, `이다`).
         */
        private fun values(text: String): Set<String> {
            val out = LinkedHashSet<String>()
            for (v in text.trim().split(spaces)) {
                out += when {
                    v == STEM -> STEM
                    v.length > 2 && v.startsWith("-") && v.endsWith("-") -> v.substring(1, v.length - 1)
                    v.length >= 2 && v.endsWith("다") && Hangul.allSyllables(v) -> v
                    else -> throw GrammarParseException("`$v` is not stem, a pre-final such as -었- or a predicate")
                }
            }
            return out
        }

        fun build(source: String, lineNumber: Int, pattern: String, gloss: String): GrammarLine {
            val kind = kind ?: throw GrammarParseException("no [kind] for this entry or its section")
            for ((slot, kinds) in given) {
                if (kinds != null && kind !in kinds) throw GrammarParseException("[$slot] does not apply to a ${kind.tag}")
            }
            if (kind == Kind.PARTICLE && category == null) throw GrammarParseException("a particle needs a category, such as [case]")
            if (kind == Kind.PREFINAL && order == null) throw GrammarParseException("a pre-final needs an [order N]")
            if (kind == Kind.DERIV && derivTo.isEmpty()) throw GrammarParseException("a suffix needs [makes …]")
            var after = after
            if (!afterGiven) {
                // Constructions attach to the bare stem or -(으)시- unless they say otherwise
                // (quotatives and -(으)ㄹ 거다 also follow 었); copula endings follow 이 / 아니 directly.
                if (kind == Kind.CONS) after = setOf(STEM, "시")
                if (copulaOnly) after = setOf(STEM)
            }
            val variants = expand(pattern).map { compileVariant(it, kind) }
            val derivClass = if (kind == Kind.DERIV && pattern.endsWith("다")) {
                StemClasses.shapeReadings(pattern.removePrefix("-").dropLast(1)).first().cls
            } else {
                null
            }
            return GrammarLine(
                source = source, lineNumber = lineNumber, pattern = pattern, kind = kind, gloss = gloss,
                level = level, hostCats = hostCats, copulaOnly = copulaOnly, after = after, not = not,
                spokenAfter = spokenAfter, like = like, alsoAfter = alsoAfter,
                shape = shape, register = register, yo = yo, neunAfter = neunAfter, contract = contract,
                haContracts = haContracts, endsInNoun = endsInNoun, noParticles = noParticles, asNoun = asNoun, shortFor = shortFor,
                showContracted = showContracted, ender = ender, order = order ?: 0, particleCat = category,
                vowelFirst = vowelFirst, minHostSyllables = minHost, derivTo = derivTo, derivClass = derivClass,
                prefer = prefer, variants = variants,
            )
        }
    }

    /** One way to spell a pattern: its [text], and the [label] the breakdown shows for it. */
    data class Spelling(val text: String, val register: Register?, val label: String = text, val note: String? = null)

    /**
     * Expands `{a|b}` groups. Groups with the same options agree: `-(으)ㄹ{락|랑} 말{락|랑} 하다`
     * yields the 락…락 and 랑…랑 spellings, never 락…랑. `{a|b:tag}` gives b the register tag and
     * makes it a spelling of a: it is labelled with a and noted (`-(으)ㄹ{게|께:nonstandard}`:
     * 할께 shows -(으)ㄹ게, "께 for 게").
     */
    fun expand(pattern: String): List<Spelling> {
        val groups = groupRegex.findAll(pattern).toList()
        if (groups.isEmpty()) return listOf(Spelling(pattern, null))
        val distinct = LinkedHashMap<String, List<String>>()
        for (g in groups) distinct.getOrPut(g.groupValues[1]) { g.groupValues[1].split('|') }
        val keys = distinct.keys.toList()
        val out = ArrayList<Spelling>()
        fun rec(i: Int, choice: Map<String, String>) {
            if (i == keys.size) {
                var reg: Register? = null
                val notes = LinkedHashSet<String>()
                val text = StringBuilder()
                val label = StringBuilder()
                var last = 0
                for (m in groupRegex.findAll(pattern)) {
                    val prefix = pattern.substring(last, m.range.first)
                    text.append(prefix)
                    label.append(prefix)
                    last = m.range.last + 1
                    val option = choice.getValue(m.groupValues[1])
                    val written = option.substringBefore(':')
                    text.append(written)
                    val tag = option.substringAfter(':', "")
                    if (tag.isEmpty()) {
                        label.append(written)
                        continue
                    }
                    val r = Register.fromTag(tag) ?: throw GrammarParseException("unknown register `$tag`")
                    if (reg == null || r.penalty > reg!!.penalty) reg = r
                    val first = distinct.getValue(m.groupValues[1]).first()
                    if (':' in first || first.isEmpty() || junctions(first) != junctions(written)) {
                        label.append(written)
                    } else {
                        label.append(first)
                        notes += "$written for $first"
                    }
                }
                val tail = pattern.substring(last)
                text.append(tail)
                label.append(tail)
                out += Spelling(text.toString(), reg, label.toString(), notes.joinToString("; ").ifEmpty { null })
                return
            }
            for (option in distinct.getValue(keys[i])) rec(i + 1, choice + (keys[i] to option))
        }
        rec(0, emptyMap())
        return out
    }

    private fun junctions(text: String): Int = text.count { it == ' ' || it == '~' }

    fun compileVariant(spelling: Spelling, kind: Kind): Variant {
        // Split on junctions: a space, or `~` where the standard spelling joins the words.
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        for (c in spelling.text) {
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
        if (kind == Kind.DERIV) {
            if (tokens.size != 1 || !Hangul.allSyllables(first)) throw GrammarParseException("a suffix is one word of syllables")
            head = Head(Marker.NONE, Piece(Lead.PLAIN, first))
        } else {
            head = parseHead(first, kind)
        }
        for (i in 1 until tokens.size) {
            rest += Segment.Junction
            val token = tokens[i]
            val last = i == tokens.size - 1
            if (last && kind == Kind.CONS) rest += predOrCopula(token) else rest += literalOrCopula(token)
        }
        if (kind == Kind.CONS && rest.none { it is Segment.Pred || it is Segment.Copula }) {
            throw GrammarParseException("a construction must end in a predicate or (이)다; join a predicate with ~ (-아/어/여~지다)")
        }
        return Variant(spelling.label, spelling.register, head, rest, spelling.note)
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

    /** Parses the head token: the ending that attaches to what comes before. */
    private fun parseHead(token: String, kind: Kind): Head {
        fun body(s: String): String {
            if (s.isNotEmpty() && !s.all { Hangul.isSyllable(it) || Hangul.isJamo(it) }) {
                throw GrammarParseException("bad body `$s`")
            }
            return s
        }
        for ((prefix, extra) in vowelHeads) {
            if (token.startsWith(prefix)) {
                val jong = if (prefix == "아/어/여") NONE else 'ㅆ'
                return Head(Marker.NONE, Piece(Lead.VOWEL, extra + body(token.removePrefix(prefix)), jong))
            }
        }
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
                return Head(marker, Piece(Lead.PLAIN, rest))
            }
        }
        if (token.startsWith("(스)")) {
            val rest = body(token.removePrefix("(스)"))
            if (rest.firstOrNull() != 'ㅂ') throw GrammarParseException("(스) must be followed by ㅂ")
            return Head(Marker.NONE, Piece(Lead.SEU, rest))
        }
        if (token.startsWith("(으)")) {
            val rest = body(token.removePrefix("(으)"))
            if (rest.isEmpty()) throw GrammarParseException("nothing after (으)")
            return Head(Marker.NONE, Piece(Lead.EPEN, rest))
        }
        if (kind == Kind.PARTICLE && '/' in token) {
            val (a, b) = token.split('/').also { if (it.size != 2) throw GrammarParseException("bad pair `$token`") }
            if (!Hangul.allSyllables(a) || !Hangul.allSyllables(b)) throw GrammarParseException("bad pair `$token`")
            return Head(Marker.PAIR, Piece(Lead.PLAIN, a), a to b)
        }
        val rest = body(token)
        if (rest.isEmpty()) throw GrammarParseException("empty ending")
        if (Hangul.isJamo(rest[0])) return Head(Marker.NONE, Piece(Lead.CODA, rest))
        return Head(Marker.NONE, Piece(Lead.PLAIN, rest))
    }
}
