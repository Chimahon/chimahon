package chimahon.dictionary.ko.morph

import chimahon.LookupResult
import chimahon.MorphemeAlternative
import chimahon.MorphemeBreakdown
import chimahon.MorphemePart
import chimahon.MorphemeTag
import chimahon.TermResult
import chimahon.diagnostics.LookupProfiler
import chimahon.dictionary.MorphologicalAnalyzer
import chimahon.dictionary.morph.HoshiLexicon
import chimahon.dictionary.morph.Lexicon
import chimahon.dictionary.morph.Pos
import chimahon.dictionary.morph.RulePos
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Korean lookups in Analyzer mode: analyzes the start of the query, then returns the dictionary
 * entries of each lemma it found, best reading first, each with its morpheme breakdown.
 */
internal object KoreanMorphologyLookup : MorphologicalAnalyzer {

    override val languageCode = "ko"

    /** The analyzer reads at most this many characters, and at most [MAX_WORDS] words. */
    const val MAX_CHARS = 24
    const val MAX_WORDS = 3

    /** The `rules` names Korean dictionaries mark parts of speech with. */
    val rulePos = RulePos(mapOf("v" to Pos.VERB, "adj" to Pos.ADJ, "n" to Pos.NOUN))

    private val analyzer by lazy { KoreanAnalyzer() }
    private val warm = AtomicBoolean(false)

    @Volatile
    private var cached: Pair<Long, HoshiLexicon>? = null

    /** Loads the grammar and builds the stem index, so the first lookup does not wait for them. */
    override fun warmUp() {
        if (warm.compareAndSet(false, true)) analyzer.analyze("가요", NoWords)
    }

    private object NoWords : Lexicon {
        override fun has(term: String) = false
        override fun pos(term: String) = emptySet<Pos>()
    }

    override fun invalidate() {
        cached = null
    }

    private fun lexicon(session: Long): HoshiLexicon {
        cached?.let { (s, lexicon) -> if (s == session) return lexicon }
        return HoshiLexicon(session, rulePos).also { cached = session to it }
    }

    private fun analyze(lexicon: Lexicon, text: String): List<LemmaGroup> = KoreanAnalyzer.group(analyzer.analyze(text, lexicon))

    override fun lookup(session: Long, query: String, maxResults: Int, profilingId: Long): List<LookupResult> {
        val input = Normalized.of(query, MAX_CHARS)
        if (input.text.isEmpty()) return emptyList()
        val lexicon = lexicon(session)
        val groups = LookupProfiler.section(profilingId, "analyzer.parse") { analyze(lexicon, input.text) }
        return LookupProfiler.section(profilingId, "analyzer.entries") {
            results(groups, input, query, lexicon, maxResults, lexicon::query)
        }
    }

    /** The span of the longest card [lookup] gives for [query], in code points, at most [scanLength]. */
    override fun matchLength(session: Long, query: String, scanLength: Int): Int {
        val input = Normalized.of(query, MAX_CHARS)
        if (input.text.isEmpty()) return 0
        val lexicon = lexicon(session)
        val end = matchEnd(analyze(lexicon, input.text), lexicon) ?: return 0
        val matched = query.substring(0, input.originalEnd(end))
        return minOf(scanLength, matched.codePointCount(0, matched.length))
    }

    /** Where the longest group that makes a card ends, in the analyzed text. */
    internal fun matchEnd(groups: List<LemmaGroup>, lexicon: Lexicon): Int? =
        groups.filter { term(it, lexicon)?.let(lexicon::has) == true }.maxOfOrNull { it.best.end }

    /** The headword a group's card shows: its lemma, or the ending a text starts with. */
    private fun term(group: LemmaGroup, lexicon: Lexicon): String? {
        val best = group.best
        return if (best.root == RootType.NONE) best.parts.firstOrNull()?.let { lookupTerm(it, lexicon) } else best.lemma
    }

    /** Builds the results; [entries] gives a term's dictionary entries (tests pass a fixture). */
    internal fun results(
        groups: List<LemmaGroup>,
        input: Normalized,
        original: String,
        lexicon: Lexicon,
        maxResults: Int,
        entries: (String) -> Array<TermResult>,
    ): List<LookupResult> {
        val out = ArrayList<LookupResult>()
        val seen = HashSet<String>()
        for (group in groups) {
            if (out.size >= maxResults) break
            val best = group.best
            val term = term(group, lexicon) ?: continue
            if (!seen.add(term)) continue
            val terms = senses(best, entries(term))
            if (terms.isEmpty()) continue
            val breakdown = if (best.exact) null else breakdown(best, group.alternatives, lexicon)
            val matched = original.substring(0, input.originalEnd(best.end))
            for (t in terms) {
                if (out.size >= maxResults) break
                out += LookupResult(matched, term, emptyArray(), t, 0, breakdown)
            }
        }
        return out
    }

    /**
     * The entries whose part of speech (by their `rules`) fits the root; entries without one stay.
     * Never filters down to nothing.
     */
    private fun senses(parse: Parse, results: Array<TermResult>): List<TermResult> {
        val out = results.toList()
        val fits: Set<Pos> = when (parse.root) {
            RootType.PREDICATE -> setOf(Pos.VERB, Pos.ADJ)
            RootType.NOUN -> setOf(Pos.NOUN)
            else -> return out
        }
        return out.filter { r -> rulePos.of(r.rules).let { it.isEmpty() || it.any(fits::contains) } }.ifEmpty { out }
    }

    // ---- breakdown --------------------------------------------------------------------------

    internal fun breakdown(best: Parse, alternatives: List<Parse>, lexicon: Lexicon): MorphemeBreakdown =
        MorphemeBreakdown(
            lemma = best.lemma,
            parts = best.parts.map { part(it, lexicon) },
            tags = tags(best),
            alternatives = alternatives.map { alt -> MorphemeAlternative(alt.parts.map { part(it, lexicon) }, tags(alt)) },
            fullForm = best.full,
        )

    private fun tags(p: Parse): List<MorphemeTag> = p.flags.sortedBy { it.ordinal }.map { MorphemeTag(it.label, category(it)) }

    /** The dictionary tag category whose colour a flag takes. */
    private fun category(flag: Flag): String? = when (flag) {
        Flag.COLLOQUIAL, Flag.NORTH -> "style"
        Flag.ARCHAIC -> "archaism"
        Flag.NONSTANDARD -> "dialect"
        else -> null
    }

    private fun part(p: Part, lexicon: Lexicon): MorphemePart = MorphemePart(
        pattern = p.label,
        form = p.form ?: p.label,
        kind = p.line?.particleCat?.label ?: p.kind?.label ?: COPULA_KIND,
        gloss = p.line?.gloss ?: COPULA_GLOSS,
        notes = listOfNotNull(p.register?.label, UNWRITTEN_NOTE.takeIf { p.unwritten }),
        unwritten = p.unwritten,
        lookup = lookupTerm(p, lexicon),
        inner = p.inner.map { part(it, lexicon) },
    )

    /** A headword for [p] in the installed dictionaries: its predicate, or a spelling of the ending. */
    private fun lookupTerm(p: Part, lexicon: Lexicon): String? {
        p.lookup.firstOrNull(lexicon::has)?.let { return it }
        if (p.kind == null || p.kind == Kind.CONS) return null
        val label = p.label.substringBefore(' ')
        val core = label.removePrefix("-").removeSuffix("-")
        val forms: List<(String) -> String> = when (p.kind) {
            Kind.PREFINAL -> listOf({ "-$it-" }, { it }, { "-$it" })
            Kind.PARTICLE, Kind.QUOTE -> listOf({ it }, { "-$it" })
            else -> listOf({ "-$it" }, { it })
        }
        // The allomorph the text used first: 는데 in 했는데, not ㄴ데.
        val all = spellings(core)
        val ordered = if (p.realized in all) listOf(p.realized) + (all - p.realized) else all
        for (spelling in ordered) {
            for (form in forms) {
                val term = form(spelling)
                if (lexicon.has(term)) return term
            }
        }
        return null
    }

    /**
     * The spellings a dictionary might use for a pattern: `아/어/여요` → 아요, 어요, 여요;
     * `(으)ㄴ/는데` → 은데, ㄴ데, 는데, …; `(스)ㅂ니다` → 습니다, ㅂ니다.
     */
    internal fun spellings(pattern: String): List<String> {
        // Split into choice sets: optional `(X)` / `(X/Y)` groups and `A/B/C` runs.
        val choices = ArrayList<List<String>>()
        var i = 0
        val text = StringBuilder()
        fun flush() {
            if (text.isNotEmpty()) choices += listOf(text.toString())
            text.clear()
        }
        while (i < pattern.length) {
            val c = pattern[i]
            if (c == '(') {
                val close = pattern.indexOf(')', i)
                if (close < 0) break
                flush()
                choices += listOf("") + pattern.substring(i + 1, close).split('/')
                i = close + 1
                continue
            }
            if (c == '/' && text.isNotEmpty()) {
                // A run of alternatives as long as the first: 아/어/여, 았었/었었/였었, ㄴ/는.
                val first = text.toString()
                val width = first.length
                val alts = arrayListOf(first)
                var j = i
                while (j < pattern.length && pattern[j] == '/') {
                    val alt = pattern.substring(j + 1, minOf(pattern.length, j + 1 + width))
                    alts += alt
                    j += 1 + alt.length
                }
                text.clear()
                choices += alts
                i = j
                continue
            }
            if (c == '{' || c == '}' || c == '|' || c == '~') {
                i++
                continue
            }
            text.append(c)
            i++
        }
        flush()
        var out = listOf("")
        for (set in choices) {
            out = out.flatMap { prefix -> set.map { prefix + it } }
            if (out.size > MAX_SPELLINGS) out = out.take(MAX_SPELLINGS)
        }
        return out.map(::composeFinals).filter { it.isNotEmpty() }.distinct()
    }

    /** 으ㄴ → 은, 스ㅂ → 습: a final jamo after a syllable joins it. */
    private fun composeFinals(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            val prev = sb.lastOrNull()
            if (prev != null && Hangul.isJamo(c) && !Hangul.isVowelJamo(c) && Hangul.isSyllable(prev) && !Hangul.hasFinal(prev)) {
                val joined = Hangul.addFinal(prev, c)
                if (joined != null) {
                    sb.setCharAt(sb.length - 1, joined)
                    continue
                }
            }
            sb.append(c)
        }
        return sb.toString()
    }

    private const val MAX_SPELLINGS = 24

    // The copula -이- is not a grammar line (it has no ending of its own to attach): how its row reads.
    private const val COPULA_KIND = "copula"
    private const val COPULA_GLOSS = "is (the copula 이다)"
    private const val UNWRITTEN_NOTE = "not written after a vowel"
}

/**
 * The query as the analyzer reads it: jamo composed, spaces collapsed to one, cut after
 * [KoreanMorphologyLookup.MAX_WORDS] words; [originalEnd] maps an end back to the query.
 */
internal class Normalized private constructor(val text: String, private val ends: IntArray) {

    /** The index in the original query just after the first [end] analyzed characters. */
    fun originalEnd(end: Int): Int = if (end <= 0) 0 else ends[minOf(end, ends.size) - 1]

    companion object {
        fun of(query: String, maxChars: Int): Normalized {
            val (composed, map) = Hangul.compose(query)
            val sb = StringBuilder()
            val ends = ArrayList<Int>()
            var words = 1
            for (i in composed.indices) {
                if (sb.length >= maxChars) break
                val c = composed[i]
                if (c.isWhitespace()) { // Kotlin counts the no-break space too
                    if (sb.isEmpty() || sb.last() == ' ') continue
                    if (++words > KoreanMorphologyLookup.MAX_WORDS) break
                    sb.append(' ')
                } else {
                    sb.append(c)
                }
                ends += map[i + 1]
            }
            while (sb.isNotEmpty() && sb.last() == ' ') {
                sb.setLength(sb.length - 1)
                ends.removeAt(ends.size - 1)
            }
            return Normalized(sb.toString(), ends.toIntArray())
        }
    }
}
