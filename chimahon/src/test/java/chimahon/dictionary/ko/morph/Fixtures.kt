package chimahon.dictionary.ko.morph

import chimahon.dictionary.morph.Lexicon
import chimahon.dictionary.morph.Pos

/** A dictionary made of fixture rows: headwords and the parts of speech their `rules` give. */
internal class FixtureLexicon(private val words: Map<String, Set<Pos>>) : Lexicon {
    override fun has(term: String): Boolean = term in words
    override fun pos(term: String): Set<Pos> = words[term].orEmpty()

    fun without(vararg terms: String) = FixtureLexicon(words - terms.toSet())
    fun with(vararg terms: Pair<String, Set<Pos>>) = FixtureLexicon(words + terms)

    companion object {
        fun of(vararg words: String) = FixtureLexicon(words.associateWith { emptySet() })
    }
}

internal object Fixtures {

    private data class Row(val word: String, val pos: Set<Pos>, val onlyC: Boolean)

    private val rows: List<Row> by lazy {
        tsv("ko/lexicon.tsv").map { cols ->
            val pos = cols.getOrElse(1) { "" }.split(',').filter { it.isNotBlank() }.map {
                when (it.trim()) {
                    "verb" -> Pos.VERB
                    "adj" -> Pos.ADJ
                    "noun" -> Pos.NOUN
                    else -> error("bad pos $it")
                }
            }.toSet()
            Row(cols[0], pos, cols.getOrElse(2) { "" }.trim() == "c")
        }
    }

    /** Headwords whose `rules` give parts of speech. */
    val lexiconA: FixtureLexicon by lazy { FixtureLexicon(rows.filter { !it.onlyC }.associate { it.word to it.pos }) }

    /** A bare custom dictionary: the same headwords, no `rules`. */
    val lexiconB: FixtureLexicon by lazy { FixtureLexicon(rows.filter { !it.onlyC }.associate { it.word to emptySet() }) }

    /** KRDICT-like: lexicon A plus ending headwords (-었-, -습니다, 에서). */
    val lexiconC: FixtureLexicon by lazy { FixtureLexicon(rows.associate { it.word to it.pos }) }

    val analyzer: KoreanAnalyzer by lazy { KoreanAnalyzer() }

    /** Tab-separated rows of a test resource, comments and blank lines left out. */
    fun tsv(path: String): List<List<String>> {
        val text = Fixtures::class.java.classLoader!!.getResourceAsStream(path)!!.use { it.readBytes().toString(Charsets.UTF_8) }
        return text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .toList()
    }

    /** A readable dump of the best parses, for failure messages. */
    fun dump(parses: List<KoreanParse>, limit: Int = 8): String = parses.take(limit).joinToString("\n") { p ->
        val flags = if (p.flags.isEmpty()) "" else "  [${p.flags.joinToString { it.label }}]"
        val notes = p.parts.mapNotNull { it.note }.let { if (it.isEmpty()) "" else "  {${it.joinToString("; ")}}" }
        "    end=${p.end} pen=${p.penalty} ${p.root.name.lowercase()}  ${p.summary}$flags$notes"
    }
}
