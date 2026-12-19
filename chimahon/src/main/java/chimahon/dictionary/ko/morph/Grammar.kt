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

    private val byPattern: Map<String, List<GrammarLine>> = lines.groupBy { it.pattern }

    /** The line written exactly as [pattern] (used by `form` facts); a final wins over a connective. */
    fun line(pattern: String): GrammarLine? = byPattern[pattern]?.minByOrNull { if (it.kind == Kind.FINAL) 0 else 1 }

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

/** Parser for `lexicon.kg` (see `resources/ko/grammar/README.md`). */
internal object LexiconFile {

    fun parse(text: String): LexicalFacts {
        val honSi = HashSet<String>()
        val exist = HashSet<String>()
        val copula = HashSet<String>()
        val defective = HashSet<String>()
        val forms = ArrayList<FormFact>()
        val contractions = ArrayList<Contraction>()
        text.lineSequence().forEachIndexed { index, raw ->
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return@forEachIndexed
            val tokens = line.split(Regex("\\s+"))
            fun fail(why: String): Nothing = throw GrammarParseException("lexicon.kg:${index + 1}: $why in `$raw`")
            when (tokens[0]) {
                "hon-si" -> honSi += tokens.drop(1)
                "exist" -> exist += tokens.drop(1)
                "copula" -> copula += tokens.drop(1)
                "defective" -> defective += tokens.drop(1)
                "form" -> {
                    // form <surface> = <lemma> <patterns…>
                    if (tokens.size < 5 || tokens[2] != "=") fail("expected `form <surface> = <lemma> <patterns…>`")
                    forms += FormFact(tokens[1], tokens[3], tokens.drop(4))
                }
                "contract" -> {
                    if (tokens.size != 4 || tokens[2] != "→") fail("expected `contract <full> → <short>`")
                    contractions += Contraction(tokens[1], tokens[3])
                }
                else -> fail("unknown fact `${tokens[0]}`")
            }
        }
        for (lemmas in listOf(honSi, exist, copula, defective)) {
            for (l in lemmas) if (!l.endsWith("다") || !Hangul.allSyllables(l)) {
                throw GrammarParseException("lexicon.kg: `$l` is not a predicate lemma")
            }
        }
        return LexicalFacts(honSi, exist, copula, defective, forms, contractions)
    }
}
