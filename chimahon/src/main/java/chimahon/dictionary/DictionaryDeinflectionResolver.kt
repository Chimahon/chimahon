package chimahon.dictionary

import chimahon.GlossaryEntry
import chimahon.LookupResult
import chimahon.TermResult
import chimahon.TransformGroup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

private const val MAX_DEINFLECTION_HOPS = 2

internal data class DictionaryDeinflection(
    val formOf: String,
    val rules: List<String>,
)

internal data class ParsedGlossaryDeinflections(
    val deinflections: List<DictionaryDeinflection>,
    val remainingGlossary: String?,
)

internal data class DictionaryDeinflectionResolution(
    val results: List<LookupResult>,
    val modified: Boolean,
)

private fun normalizeTarget(text: String): String = text.replace("\u0301", "").lowercase()

/**
 * Fast, zero-allocation scan that checks whether [json] is a JSON array containing at least one
 * direct nested array element (e.g. Yomitan v3 deinflection tuples `["formOf", ["rule"]]`).
 */
internal fun hasTopLevelArrayElement(json: String): Boolean {
    val len = json.length
    if (len < 4) return false
    var i = 0
    while (i < len && json[i].isWhitespace()) i++
    if (i >= len || json[i] != '[') return false
    i++
    // Fast SIMD-backed scan: a nested array element requires at least one more '['.
    if (json.indexOf('[', i) < 0) return false

    var depth = 0
    var inString = false
    var escaped = false
    while (i < len) {
        val c = json[i++]
        if (inString) {
            if (escaped) {
                escaped = false
            } else if (c == '\\') {
                escaped = true
            } else if (c == '"') {
                inString = false
            }
            continue
        }
        when (c) {
            '"' -> inString = true
            '[' -> {
                if (depth == 0) return true
                depth++
            }
            ']' -> {
                if (depth == 0) return false
                depth--
            }
            '{' -> depth++
            '}' -> if (depth > 0) depth--
        }
    }
    return false
}

/**
 * Parses Yomitan v3 dictionary deinflection tuples `[formOf, [rules...]]` from a serialized
 * glossary JSON array. Returns null if no deinflection tuples are present.
 */
internal fun parseGlossaryDeinflections(glossaryJson: String): ParsedGlossaryDeinflections? {
    if (!hasTopLevelArrayElement(glossaryJson)) return null
    val root = runCatching { Json.parseToJsonElement(glossaryJson) as? JsonArray }.getOrNull() ?: return null

    val deinflections = ArrayList<DictionaryDeinflection>()
    val remaining = ArrayList<JsonElement>()
    for (element in root) {
        val tuple = element as? JsonArray
        if (tuple != null && tuple.size == 2) {
            val formPrim = tuple[0] as? JsonPrimitive
            val rulesArr = tuple[1] as? JsonArray
            if (
                formPrim != null &&
                formPrim.isString &&
                rulesArr != null &&
                rulesArr.all { (it as? JsonPrimitive)?.isString == true }
            ) {
                val formOf = formPrim.content.trim()
                if (formOf.isNotEmpty()) {
                    val rules = rulesArr.mapNotNull { (it as JsonPrimitive).content.trim().takeIf(String::isNotEmpty) }
                    deinflections.add(DictionaryDeinflection(formOf, rules))
                    continue
                }
            }
        }
        remaining.add(element)
    }

    if (deinflections.isEmpty()) return null
    val remainingGlossary = if (remaining.isEmpty()) null else JsonArray(remaining).toString()
    return ParsedGlossaryDeinflections(deinflections, remainingGlossary)
}

private fun partitionGlossaries(glossaries: Array<GlossaryEntry>): Pair<List<GlossaryEntry>, List<DictionaryDeinflection>> {
    val realGlossaries = ArrayList<GlossaryEntry>(glossaries.size)
    val deinflections = ArrayList<DictionaryDeinflection>()
    for (entry in glossaries) {
        val parsed = parseGlossaryDeinflections(entry.glossary)
        if (parsed == null) {
            realGlossaries.add(entry)
        } else {
            deinflections.addAll(parsed.deinflections)
            val remaining = parsed.remainingGlossary
            if (remaining != null) {
                realGlossaries.add(entry.copy(glossary = remaining))
            }
        }
    }
    return realGlossaries to deinflections
}

/**
 * Resolves Yomitan dictionary-based deinflection entries (typically tagged `non-lemma`) into the
 * target base lemma definitions returned by [queryTerms], stripping raw `[formOf, [rules]]` stubs.
 */
internal fun resolveDictionaryDeinflections(
    rawResults: List<LookupResult>,
    queryTerms: (String) -> Array<TermResult>,
    preProcess: ((String) -> List<String>)? = null,
    maxResults: Int = 20,
): DictionaryDeinflectionResolution {
    if (rawResults.none { r -> r.term.glossaries.any { hasTopLevelArrayElement(it.glossary) } }) {
        return DictionaryDeinflectionResolution(rawResults, modified = false)
    }

    val queryCache = HashMap<String, Array<TermResult>>()
    fun cachedQuery(term: String): Array<TermResult> = queryCache.getOrPut(term) { queryTerms(term) }

    fun queryLemma(formOf: String): List<TermResult> {
        val direct = cachedQuery(formOf)
        if (direct.isNotEmpty()) return direct.toList()

        val variants = buildList {
            if (preProcess != null) addAll(preProcess(formOf))
            add(formOf.replace("\u0301", ""))
        }.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != formOf }
            .distinct()
            .toList()

        if (variants.isEmpty()) return emptyList()
        return variants.flatMap { cachedQuery(it).toList() }
    }

    val merged = LinkedHashMap<Pair<String, String>, LookupResult>()
    fun addOrMerge(candidate: LookupResult) {
        val key = candidate.term.expression to candidate.term.reading
        val existing = merged[key]
        if (existing == null) {
            merged[key] = candidate
            return
        }
        if (candidate.matched.length > existing.matched.length) {
            merged[key] = candidate
            return
        }
        if (candidate.matched.length == existing.matched.length) {
            val processList = existing.process.toMutableList()
            val seenProcess = processList.mapTo(HashSet()) { it.name to it.description }
            for (step in candidate.process) {
                if (seenProcess.add(step.name to step.description)) {
                    processList.add(step)
                }
            }

            val glossaryList = existing.term.glossaries.toMutableList()
            val seenGloss = glossaryList.mapTo(HashSet()) { Triple(it.dictName, it.glossary, it.definitionTags) }
            for (g in candidate.term.glossaries) {
                if (seenGloss.add(Triple(g.dictName, g.glossary, g.definitionTags))) {
                    glossaryList.add(g)
                }
            }

            // 갔어도 reaches 가다 both as the entry 갔어 + 도 and as 가다 + -았- + -어도: the word's own breakdown says more.
            val breakdowns = listOfNotNull(existing.breakdown, candidate.breakdown)
            merged[key] = existing.copy(
                breakdown = breakdowns.firstOrNull { it.lemma == existing.term.expression } ?: breakdowns.firstOrNull(),
                process = processList.toTypedArray(),
                term = existing.term.copy(glossaries = glossaryList.toTypedArray()),
            )
        }
    }

    fun followDeinflection(
        raw: LookupResult,
        deinf: DictionaryDeinflection,
        parentRuleLabel: String?,
        hop: Int,
        visitedTargets: Set<String>,
    ) {
        val currentRule = deinf.rules.joinToString(" ")
        val combinedRule = listOfNotNull(
            parentRuleLabel?.takeIf(String::isNotEmpty),
            currentRule.takeIf(String::isNotEmpty),
        ).joinToString(" \u00b7 ")
        val processSteps = if (combinedRule.isNotEmpty()) {
            raw.process + TransformGroup(name = combinedRule, description = "")
        } else {
            raw.process
        }

        val targets = queryLemma(deinf.formOf)
        for (targetTerm in targets) {
            val (realGlossaries, nestedDeinflections) = partitionGlossaries(targetTerm.glossaries)
            if (realGlossaries.isNotEmpty()) {
                val cleanedTerm = if (nestedDeinflections.isEmpty()) {
                    targetTerm
                } else {
                    targetTerm.copy(glossaries = realGlossaries.toTypedArray())
                }
                addOrMerge(
                    LookupResult(
                        matched = raw.matched,
                        deinflected = cleanedTerm.expression,
                        process = processSteps,
                        term = cleanedTerm,
                        preprocessorSteps = raw.preprocessorSteps,
                        breakdown = raw.breakdown,
                    ),
                )
            } else if (nestedDeinflections.isNotEmpty() && hop < MAX_DEINFLECTION_HOPS) {
                val nextVisited = HashSet<String>(visitedTargets.size + 2).apply {
                    addAll(visitedTargets)
                    add(normalizeTarget(deinf.formOf))
                    add(normalizeTarget(targetTerm.expression))
                }
                for (nested in nestedDeinflections) {
                    if (normalizeTarget(nested.formOf) !in nextVisited) {
                        followDeinflection(raw, nested, combinedRule, hop + 1, nextVisited)
                    }
                }
            }
        }
    }

    var anyModified = false
    for (raw in rawResults) {
        val (keptGlossaries, extracted) = partitionGlossaries(raw.term.glossaries)
        if (extracted.isNotEmpty()) {
            anyModified = true
        }

        if (keptGlossaries.isNotEmpty()) {
            val cleanedRaw = if (extracted.isEmpty()) {
                raw
            } else {
                raw.copy(term = raw.term.copy(glossaries = keptGlossaries.toTypedArray()))
            }
            addOrMerge(cleanedRaw)
        }

        val visitedTargets = buildSet {
            add(normalizeTarget(raw.term.expression))
            if (raw.term.reading.isNotEmpty()) add(normalizeTarget(raw.term.reading))
        }
        for (deinf in extracted) {
            followDeinflection(
                raw = raw,
                deinf = deinf,
                parentRuleLabel = null,
                hop = 1,
                visitedTargets = visitedTargets,
            )
        }
    }

    if (!anyModified) {
        return DictionaryDeinflectionResolution(rawResults, modified = false)
    }
    return DictionaryDeinflectionResolution(merged.values.take(maxResults), modified = true)
}
