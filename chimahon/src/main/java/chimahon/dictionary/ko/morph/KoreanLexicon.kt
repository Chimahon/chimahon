package chimahon.dictionary.ko.morph

import chimahon.HoshiDicts
import chimahon.TermResult
import java.util.concurrent.ConcurrentHashMap

/** Parts of speech the analyzer can use as (soft) evidence. */
internal enum class Pos { VERB, ADJ, NOUN }

/**
 * The only thing the analyzer asks of a dictionary. Any installed dictionary works: it must say
 * which words exist; its standard Yomitan `rules` may add a part of speech. Nothing else in a
 * dictionary is read: glossaries, tags and notes differ from one dictionary to the next.
 */
internal interface KoreanLexicon {
    fun has(term: String): Boolean

    /** The parts of speech the `rules` of [term]'s entries give; empty when unknown. */
    fun pos(term: String): Set<Pos>
}

/** Reads the parts of speech of the standard Yomitan `rules` field. */
internal object LexEvidence {

    private val rulePos = mapOf("v" to Pos.VERB, "adj" to Pos.ADJ, "n" to Pos.NOUN)

    fun pos(rules: String): Set<Pos> = rules.split(' ').mapNotNullTo(HashSet()) { rulePos[it] }

    /** The parts of speech of [term]'s own entries among [results]. */
    fun pos(term: String, results: Array<TermResult>): Set<Pos> {
        val out = HashSet<Pos>()
        for (r in results) if (r.expression == term || r.reading == term) out += pos(r.rules)
        return out
    }
}

/**
 * The lexicon over the installed dictionaries of one native lookup session. Each term is queried
 * once: the results stay in a small bounded cache that parts of speech and the lookup's own cards
 * both read; existence and parts of speech are cached for the session's life. Safe to share between
 * concurrent lookups.
 */
internal class HoshiLexicon(private val session: Long) : KoreanLexicon {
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
        return posCache.getOrPut(term) { if (!has(term)) emptySet() else LexEvidence.pos(term, query(term)) }
    }

    private companion object {
        const val HAS_CACHE = 50_000
        const val QUERY_CACHE = 128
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
