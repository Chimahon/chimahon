package chimahon.dictionary

import chimahon.LookupResult

/**
 * A lookup that analyzes the start of the text into a lemma and its morphemes instead of
 * deinflecting it, for languages where suffixes stack (Korean, Turkish). Each result carries a
 * [chimahon.MorphemeBreakdown]. An analyzer reads the installed dictionaries only through the
 * native session it is given; it is chosen per language by [AnalyzerRegistry] and [ParserMode].
 */
interface MorphologicalAnalyzer {
    /** The profile language this analyzer serves, as in [DeinflectorRegistry]. */
    val languageCode: String

    /** Loads its grammar ahead of the first lookup. Cheap after the first call. */
    fun warmUp()

    /** Drops anything cached from the dictionaries; called whenever the session changes or closes. */
    fun invalidate()

    /** The entries for the start of [query], best first, at most [maxResults]. */
    fun lookup(session: Long, query: String, maxResults: Int, profilingId: Long = 0): List<LookupResult>

    /** The span [lookup] would match at the start of [query], in code points, at most [scanLength]. */
    fun matchLength(session: Long, query: String, scanLength: Int): Int
}
