package chimahon.dictionary

import chimahon.LookupResult
import chimahon.TermResult
import chimahon.ocr.wordSearchPrefixes

/** Keep the original surface form for highlighting and Anki, even for normalized candidates. */
internal fun lookupDeinflectedTerms(
    query: String,
    language: String,
    deinflector: Deinflector,
    wholeWords: Boolean,
    queryTerms: (String) -> Array<TermResult>,
): List<LookupResult> {
    if (query.isEmpty()) return emptyList()
    val prefixes = if (wholeWords) {
        wordSearchPrefixes(query)
    } else {
        generateSequence(query.length) { end ->
            if (end > 0) query.offsetByCodePoints(end, -1) else null
        }.takeWhile { it > 0 }.map { query.substring(0, it) }
    }

    return buildList {
        for (prefix in prefixes) {
            val seen = HashSet<String>()
            for (variant in deinflector.preProcess(prefix).distinct()) {
                for (candidate in deinflector.deinflect(variant, language)) {
                    if (!seen.add(candidate.text)) continue
                    for (term in queryTerms(candidate.text)) {
                        add(
                            LookupResult(
                                matched = prefix,
                                deinflected = candidate.text,
                                process = emptyArray(),
                                term = term,
                                preprocessorSteps = 0,
                            ),
                        )
                    }
                }
            }
        }
    }
}
