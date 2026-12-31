package chimahon.dictionary.ko.morph

/**
 * The bundled grammar: every `.kg` line and the lexical facts, loaded once from
 * `resources/ko/grammar/` and indexed by what the analyzer asks for.
 */
internal class Grammar(
    val lines: List<GrammarLine>,
    val facts: LexicalFacts,
) {
    val stemClasses = StemClasses(facts)

    /** Lines that attach to a predicate (stem, pre-final, copula, construction predicate). */
    val predLines: List<GrammarLine> = lines.filter {
        it.kind == Kind.PREFINAL || it.kind == Kind.FINAL || it.kind == Kind.CONN ||
            it.kind == Kind.ADN || it.kind == Kind.NOM || it.kind == Kind.CONS
    }
    val particles: List<GrammarLine> = lines.filter { it.kind == Kind.PARTICLE }
    val quotes: List<GrammarLine> = lines.filter { it.kind == Kind.QUOTE }
    val derivations: List<GrammarLine> = lines.filter { it.kind == Kind.DERIV }
    val yo: GrammarLine = particles.first { it.particleCat == ParticleCat.YO }

    /** Pre-final keys that mark tense or mood (order 2 and up): after them 는 forms do not apply. */
    val tenseKeys: Set<String> = lines.filter { it.kind == Kind.PREFINAL && it.order >= 2 }.map { it.key }.toSet()

    /** `[like -었-]`: the pre-final whose conditions also cover this one (었었 → 었). */
    val likes: Map<String, String> = lines.mapNotNull { l -> l.like?.let { l.key to it } }.toMap()

    private val particleByPattern = particles.associateBy { it.pattern }

    /**
     * The particles a clause does not take as a noun (`[used as a noun]`): 보조사 and 요 follow its
     * ending already, and a contracted 를 or 는 would hide in the ending (는지 + ㄹ → 는질).
     */
    val notAfterClause: Set<GrammarLine> = particles.filterTo(HashSet()) {
        it.particleCat == ParticleCat.AUX || it.particleCat == ParticleCat.YO || it.shortFor != null
    }

    /** `[also after …]` of [particle]; a contracted form follows what its full form does (먹질 = 먹지를). */
    fun alsoAfter(particle: GrammarLine): Set<String> =
        (particle.shortFor?.let(particleByPattern::get) ?: particle).alsoAfter

    private val byPattern: Map<String, List<GrammarLine>> = lines.groupBy { it.pattern }

    /** The line written exactly as [pattern] (used by `form` facts); a final wins over a connective. */
    fun line(pattern: String): GrammarLine? = byPattern[pattern]?.minByOrNull { if (it.kind == Kind.FINAL) 0 else 1 }

    init {
        // Conditions name pre-finals and connectives by their short form; a typo would silently
        // never match.
        val prefinals = lines.filter { it.kind == Kind.PREFINAL }.map { it.key }.toSet()
        val junctionHeads = lines.filter { it.kind == Kind.CONS || it.kind == Kind.CONN }
            .flatMap { l -> l.variants.map { it.head.piece.written } }.toSet()
        for (line in lines) {
            for (v in line.after.orEmpty() + line.not + line.neunAfter + line.spokenAfter) {
                if (v != GrammarFile.STEM && v !in prefinals && !v.endsWith("다")) {
                    throw GrammarParseException("$line: no pre-final -$v-")
                }
            }
            line.like?.let { if (it !in prefinals) throw GrammarParseException("$line: no pre-final -$it-") }
            for (v in line.alsoAfter) if (v !in junctionHeads) throw GrammarParseException("$line: no connective -$v")
        }
        for (form in facts.forms) {
            for (pattern in form.patterns) {
                if (line(pattern) == null) {
                    throw GrammarParseException("lexicon.kg: [forms] ${form.surface}: no line `$pattern`")
                }
            }
        }
    }

    companion object {
        val FILES = listOf(
            "prefinals.kg", "finals.kg", "connectives.kg", "adnominals.kg", "copula.kg",
            "particles.kg", "quotatives.kg", "constructions.kg", "derivation.kg",
        )

        val default: Grammar by lazy { fromResources() }

        fun fromResources(loader: ClassLoader = Grammar::class.java.classLoader!!): Grammar {
            fun read(path: String): String = loader.getResourceAsStream(path)?.use { it.readBytes().toString(Charsets.UTF_8) }
                ?: error("missing resource $path")
            val lines = FILES.flatMap { GrammarFile.parse(it, read("ko/grammar/$it")) }
            val facts = LexiconFile.parse(read("ko/grammar/lexicon.kg"))
            return Grammar(lines, facts)
        }
    }
}

/**
 * Parser for `lexicon.kg` (see `chimahon/KOREAN_GRAMMAR.md`): sections of words, forms,
 * contractions and spellings, each under a `[header]`.
 */
internal object LexiconFile {

    fun parse(text: String): LexicalFacts {
        val honSi = HashSet<String>()
        val exist = HashSet<String>()
        val copula = HashSet<String>()
        val defective = HashSet<String>()
        val classes = LinkedHashMap<StemClass, MutableList<String>>()
        val forms = ArrayList<FormFact>()
        val contractions = ArrayList<Contraction>()
        val spellings = ArrayList<Respelling>()
        val alsoRegular = HashSet<String>()
        val beforeParticles = HashSet<String>()
        val standAlone = HashSet<String>()
        val doubledReu = HashSet<String>()
        var section: String? = null
        text.lineSequence().forEachIndexed { index, raw ->
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return@forEachIndexed
            fun fail(why: String): Nothing = throw GrammarParseException("lexicon.kg:${index + 1}: $why in `$raw`")
            if (line.startsWith("[")) {
                if (!line.endsWith("]") || line.count { it == '[' } != 1) fail("a section header is one [name]")
                section = line.substring(1, line.length - 1).trim()
                return@forEachIndexed
            }
            val tokens = line.split(Regex("\\s+"))
            when (val name = section ?: fail("a line before the first [section]")) {
                "honorific 시" -> honSi += tokens
                "existential" -> exist += tokens
                "copula" -> copula += tokens
                "consonant endings only" -> defective += tokens
                "also regular" -> alsoRegular += tokens
                "words before particles" -> beforeParticles += tokens
                "words on their own" -> standAlone += tokens
                "standard stems in ㄹ르" -> doubledReu += tokens
                "forms" -> {
                    // <surface> = <lemma> <morphemes…>
                    if (tokens.size < 4 || tokens[1] != "=") fail("expected `<surface> = <lemma> <morphemes…>`")
                    forms += FormFact(tokens[0], tokens[2], tokens.drop(3))
                }
                "contractions" -> {
                    // The full form may have a space: 야 하겠 → 야겠.
                    val (full, short) = line.split("→").map { it.trim() }.takeIf { it.size == 2 && "" !in it } ?: fail("expected `<full> → <short>`")
                    contractions += Contraction(full, short)
                }
                else -> if (name.endsWith(SPELLINGS)) {
                    val register = Register.fromTag(name.removeSuffix(SPELLINGS)) ?: fail("unknown register in [$name]")
                    if (tokens.size != 3 || tokens[1] != "→") fail("expected `<standard> → <written>`")
                    if (!Hangul.allSyllables(tokens[0]) || !Hangul.allSyllables(tokens[2])) fail("a spelling is written in syllables")
                    spellings += Respelling(tokens[0], tokens[2], register)
                } else {
                    val cls = if (name.startsWith(LIKE)) StemClasses.LISTED[name.removePrefix(LIKE)] else null
                    cls ?: fail("unknown section [$name]")
                    classes.getOrPut(cls) { ArrayList() } += tokens
                }
            }
        }
        val listed = classes.values.flatten().map { it.removePrefix("*") }
        for (l in alsoRegular) if (l !in listed) throw GrammarParseException("lexicon.kg: [also regular] `$l` is in no class")
        for (lemmas in listOf(honSi, exist, copula, defective, listed, doubledReu)) {
            for (l in lemmas) if (!l.endsWith("다") || l.length < 2 || !Hangul.allSyllables(l)) {
                throw GrammarParseException("lexicon.kg: `$l` is not a predicate lemma")
            }
        }
        listed.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.firstOrNull()?.let {
            throw GrammarParseException("lexicon.kg: `$it` is in two classes")
        }
        return LexicalFacts(
            honSi, exist, copula, defective, classes, forms, alsoRegular, contractions, spellings,
            beforeParticles, standAlone, doubledReu,
        )
    }

    /** `[conjugates like 돕다]`: the class of the lemma named, from [StemClasses.LISTED]. */
    private const val LIKE = "conjugates like "

    /** `[colloquial spellings]`: respellings in that register. */
    private const val SPELLINGS = " spellings"
}
