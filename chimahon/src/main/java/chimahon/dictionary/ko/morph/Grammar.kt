package chimahon.dictionary.ko.morph

/** Every ending and lexical fact, indexed by what the analyzer asks for. */
internal class Grammar(
    val lines: List<GrammarLine>,
    val facts: LexicalFacts,
) {
    init {
        // Everything that cannot be read, at once.
        val problems = lines.mapNotNull { line -> runCatching { line.variants }.exceptionOrNull()?.message } + facts.problems()
        if (problems.isNotEmpty()) throw GrammarException(problems.joinToString("\n"))
    }

    val stemClasses = StemClasses(facts)

    /** Lines that attach to a predicate (stem, pre-final, copula, construction predicate). */
    val predLines: List<GrammarLine> = lines.filter {
        it.kind == Kind.PREFINAL || it.kind == Kind.FINAL || it.kind == Kind.CONN ||
            it.kind == Kind.ADN || it.kind == Kind.NOM || it.kind == Kind.CONS
    }
    val particles: List<Particle> = lines.filterIsInstance<Particle>()
    val phrases: List<Phrase> = lines.filterIsInstance<Phrase>()
    val quotes: List<QuoteMarker> = lines.filterIsInstance<QuoteMarker>()
    val suffixes: List<Suffix> = lines.filterIsInstance<Suffix>()
    val yo: Particle = particles.first { it.particleCat == ParticleCat.YO }

    private val prefinals = lines.filterIsInstance<Prefinal>()

    /** Pre-finals that mark tense or mood (order 2 and up): after them 는 forms do not apply. */
    val tense: Set<String> = prefinals.filter { it.order >= 2 }.map { it.name }.toSet()

    /** The pre-final whose conditions also cover this one (었었 → 었). */
    val countsAs: Map<String, String> = prefinals.mapNotNull { p -> p.countsAs?.let { p.name to it } }.toMap()

    private val particleByPattern = particles.associateBy { it.pattern }

    /**
     * The particles a clause does not take as a noun (`actsAsNoun`): 보조사 and 요 follow its ending
     * already, and a contracted 를 or 는 would hide in the ending (는지 + ㄹ → 는질).
     */
    val notAfterClause: Set<GrammarLine> = particles.filterTo(HashSet()) {
        it.particleCat == ParticleCat.AUX || it.particleCat == ParticleCat.YO || it.shortFor != null
    }

    /** `afterConnectives` of [particle]; a contracted form follows what its full form does (먹질 = 먹지를). */
    fun afterConnectives(particle: Particle): Set<String> =
        (particle.shortFor?.let(particleByPattern::get) ?: particle).afterConnectives.mapTo(HashSet(), ::headOf)

    /** -아/어/여 as [Piece.written] has it. */
    private fun headOf(connective: String): String = connective.replace("아/어/여", "어")

    private val byPattern: Map<String, List<GrammarLine>> = lines.groupBy { it.pattern }

    /** The line written exactly as [pattern] (used by `forms` facts); a final wins over a connective. */
    fun line(pattern: String): GrammarLine? = byPattern[pattern]?.minByOrNull { if (it.kind == Kind.FINAL) 0 else 1 }

    init {
        // A misspelled condition would silently never match.
        val names = prefinals.map { it.name } + STEM
        val heads = lines.filter { it.kind == Kind.CONS || it.kind == Kind.CONN }
            .flatMap { l -> l.variants.map { "-" + it.head.piece.written } }.toSet()
        val problems = lines.flatMap { line ->
            (line.onlyAfter.orEmpty() + line.notAfter + line.colloquialAfter + listOfNotNull((line as? Prefinal)?.countsAs))
                .filter { it !in names && !(it.endsWith("다") && Hangul.allSyllables(it)) }
                .map { "$line: `$it` is not STEM, a pre-final (${prefinals.joinToString { p -> p.name }}) or a word in -다" } +
                (line as? Particle)?.afterConnectives.orEmpty().filter { headOf(it) !in heads }.map { "$line: there is no connective $it" }
        } + facts.forms.flatMap { form -> form.patterns.filter { line(it) == null }.map { "${form.surface}: there is no ending $it" } }
        if (problems.isNotEmpty()) throw GrammarException(problems.joinToString("\n"))
    }

    companion object {
        val default: Grammar by lazy {
            Grammar(
                prefinals + finals + connectives + adnominals + copulaEndings + particles + quotatives + constructions + suffixes + phrases,
                lexicalFacts,
            )
        }
    }
}
