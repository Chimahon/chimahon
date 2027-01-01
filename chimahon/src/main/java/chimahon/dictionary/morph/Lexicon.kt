package chimahon.dictionary.morph

import chimahon.HoshiDicts
import chimahon.TermResult
import chimahon.dictionary.FrequencyList
import java.util.concurrent.ConcurrentHashMap

/** Parts of speech an analyzer can use as (soft) evidence. */
internal enum class Pos { VERB, ADJ, NOUN }

/**
 * The only thing a morphological analyzer asks of a dictionary. Any installed dictionary works: it
 * must say which words exist; its standard Yomitan `rules` may add a part of speech, and the installed
 * frequency lists how common a word is. Nothing else in a dictionary is read: glossaries, tags and
 * notes differ from one dictionary to the next.
 */
internal interface Lexicon {
    fun has(term: String): Boolean

    /** The parts of speech the `rules` of [term]'s entries give; empty when unknown. */
    fun pos(term: String): Set<Pos>

    /** How common [term] is in each frequency list, lower first; [UNLISTED] where a list lacks it. */
    fun frequency(term: String): List<Int> = emptyList()

    companion object {
        const val UNLISTED = Int.MAX_VALUE
    }
}

/** Reads parts of speech from the Yomitan `rules` field, by the rule names a language's dictionaries use. */
internal class RulePos(private val names: Map<String, Pos>) {

    fun of(rules: String): Set<Pos> = rules.split(' ').mapNotNullTo(HashSet()) { names[it] }

    /** The parts of speech of [term]'s own entries among [results]. */
    fun of(term: String, results: Array<TermResult>): Set<Pos> {
        val out = HashSet<Pos>()
        for (r in results) if (r.expression == term || r.reading == term) out += of(r.rules)
        return out
    }
}

/** [Lexicon.frequency] of [term], from its own entries among [results]. */
internal fun frequencies(term: String, results: Array<TermResult>, lists: List<FrequencyList>): List<Int> {
    val entries = results.filter { it.expression == term || it.reading == term }.flatMap { it.frequencies.asList() }
    return lists.map { list ->
        val values = entries.filter { it.dictName == list.name }.flatMap { it.frequencies.asList() }.map { it.value }.filter { it >= 0 }
        (if (list.counts) values.maxOrNull()?.unaryMinus() else values.minOrNull()) ?: Lexicon.UNLISTED
    }
}

/**
 * The lexicon over the installed dictionaries of one native lookup session. A term's results stay
 * in a small bounded cache that parts of speech and the lookup's own cards both read; existence and
 * parts of speech are cached for the session's life (cleared past [HAS_CACHE] terms). Safe to share
 * between concurrent lookups.
 */
internal class HoshiLexicon(
    val session: Long,
    private val rulePos: RulePos,
    private val frequencyLists: List<FrequencyList>,
) : Lexicon {
    private val hasCache = ConcurrentHashMap<String, Boolean>()
    private val posCache = ConcurrentHashMap<String, Set<Pos>>()
    private val queryCache = BoundedCache<String, Array<TermResult>>(QUERY_CACHE)

    override fun has(term: String): Boolean {
        if (hasCache.size > HAS_CACHE) hasCache.clear()
        return hasCache.getOrPut(term) { HoshiDicts.hasTerm(session, term) }
    }

    /** The dictionary results for [term]. */
    fun query(term: String): Array<TermResult> = queryCache.getOrPut(term) { HoshiDicts.query(session, term) }

    override fun pos(term: String): Set<Pos> {
        if (posCache.size > HAS_CACHE) posCache.clear()
        return posCache.getOrPut(term) { if (!has(term)) emptySet() else rulePos.of(term, query(term)) }
    }

    override fun frequency(term: String): List<Int> = frequencies(term, query(term), frequencyLists)

    private companion object {
        const val HAS_CACHE = 50_000
        const val QUERY_CACHE = 128
    }
}

/** The [HoshiLexicon] of the latest session, for an analyzer to keep; [invalidate] when the session changes. */
internal class SessionLexicon(private val rulePos: RulePos) {
    @Volatile
    private var cached: HoshiLexicon? = null

    fun of(session: Long, frequencyLists: List<FrequencyList>): HoshiLexicon =
        cached?.takeIf { it.session == session } ?: HoshiLexicon(session, rulePos, frequencyLists).also { cached = it }

    fun invalidate() {
        cached = null
    }
}

/** A small synchronized LRU map. */
internal class BoundedCache<K : Any, V : Any>(private val capacity: Int) {
    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > capacity
    }

    fun getOrPut(key: K, compute: () -> V): V {
        synchronized(map) { map[key]?.let { return it } }
        val value = compute()
        synchronized(map) { map[key] = value }
        return value
    }
}
