package eu.kanade.tachiyomi.ui.dictionary

import android.content.Context
import chimahon.KanjiEntry
import chimahon.LookupResult
import chimahon.anki.AnkiProfile
import chimahon.dictionary.findDictionaryFolder
import chimahon.dictionary.readDictionaryIndex
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

/** Represents one entry in the scrollable lookup-history tab bar. */
data class TabInfo(val label: String, val active: Boolean)

internal fun orderLookupResultsForDisplay(
    results: List<LookupResult>,
    profile: AnkiProfile,
    context: Context,
): List<LookupResult> {
    val snapshot = createDictionaryTitleSnapshot(context)
    val priorityMap = dictionaryPriorityMap(profile, snapshot)
    if (priorityMap.isEmpty()) return results
    if (results.size <= 1) return results.map { it.withOrderedDictionaries(priorityMap) }

    // An analyzer has already ranked its readings: dictionary priority only orders the entries of one word.
    val readingRank = if (results.any { it.breakdown != null }) {
        results.map { it.deinflected }.distinct().withIndex().associate { it.value to it.index }
    } else {
        emptyMap()
    }
    return results
        .map { it.withOrderedDictionaries(priorityMap) }
        .withIndex()
        .sortedWith(
            compareByDescending<IndexedValue<LookupResult>> { it.value.matched.length }
                .thenBy { readingRank[it.value.deinflected] ?: 0 }
                .thenBy { dictionaryPriority(priorityMap, it.value.term.glossaries.firstOrNull()?.dictName) }
                .thenBy { it.index },
        )
        .map { it.value }
}

private val dictionaryTitleCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, String>>()

/** Per-lookup snapshot avoiding repeated File.lastModified() and JSONObject parses in inner loops. */
internal class DictionaryTitleSnapshot(
    private val dictionariesDir: File,
    private val revision: Long,
    private val displayNames: Map<String, String>,
) {
    fun sourceTitle(dirName: String): String {
        dictionaryTitleCache[dirName]?.takeIf { it.first == revision }?.let { return it.second }
        val title = findDictionaryFolder(dictionariesDir, dirName)
            ?.let(::readDictionaryIndex)?.title?.takeIf { it.isNotBlank() } ?: dirName
        dictionaryTitleCache[dirName] = revision to title
        return title
    }

    fun title(dirName: String): String = displayNames[dirName] ?: sourceTitle(dirName)
}

internal fun createDictionaryTitleSnapshot(context: Context): DictionaryTitleSnapshot {
    val dictionariesDir = File(context.getExternalFilesDir(null), "dictionaries")
    val revision = dictionariesDir.lastModified()
    val displayNames = Injekt.get<DictionaryPreferences>().getDisplayNamesMap()
    return DictionaryTitleSnapshot(dictionariesDir, revision, displayNames)
}

/**
 * Returns the set of dictionary names initially expanded for media preloading, or `null` if all
 * dictionaries should be scanned (`expand_all`). Avoids walking 99 collapsed glossaries on tap.
 */
internal fun initiallyExpandedDictionariesForMedia(
    results: List<LookupResult>,
    profile: AnkiProfile,
): Set<String>? {
    if (profile.dictionaryCollapseMode == AnkiProfile.DICTIONARY_COLLAPSE_EXPAND_ALL) return null
    if (results.isEmpty()) return emptySet()
    return when (profile.dictionaryCollapseMode) {
        AnkiProfile.DICTIONARY_COLLAPSE_EXPAND_FIRST_AVAILABLE ->
            results.take(3).mapNotNull { it.term.glossaries.firstOrNull()?.dictName }.toSet()
        AnkiProfile.DICTIONARY_COLLAPSE_CUSTOM -> {
            val out = LinkedHashSet<String>()
            val explicitlyOpen = profile.dictionaryDisplayModes
                .filterValues { it != "collapsed" }
                .keys
            for (result in results.take(3)) {
                val glossaries = result.term.glossaries
                var matchedAny = false
                for (g in glossaries) {
                    if (g.dictName in explicitlyOpen) {
                        out.add(g.dictName)
                        matchedAny = true
                    }
                }
                if (!matchedAny) {
                    glossaries.firstOrNull()?.dictName?.let(out::add)
                }
            }
            out
        }
        else -> emptySet()
    }
}

/** Invalidate the cached title for a single directory. Call when display name or index.json title changes. */
internal fun invalidateDictionaryTitle(dirName: String) {
    dictionaryTitleCache.remove(dirName)
}

internal fun getDictionaryTitle(context: Context, dirName: String): String {
    return Injekt.get<DictionaryPreferences>().getDisplayName(dirName)
        ?: getDictionarySourceTitle(context, dirName)
}

/** Native lookup, CSS, media and Anki all use the index title, never the display label. */
internal fun getDictionarySourceTitle(context: Context, dirName: String): String {
    val dictionariesDir = File(context.getExternalFilesDir(null), "dictionaries")
    // Imports, updates and removals already touch this directory to refresh lookup paths.
    val revision = dictionariesDir.lastModified()
    dictionaryTitleCache[dirName]?.takeIf { it.first == revision }?.let { return it.second }
    val title = findDictionaryFolder(dictionariesDir, dirName)
        ?.let(::readDictionaryIndex)?.title?.takeIf { it.isNotBlank() } ?: dirName
    dictionaryTitleCache[dirName] = revision to title
    return title
}

private fun dictionaryPriorityMap(profile: AnkiProfile, snapshot: DictionaryTitleSnapshot): Map<String, Int> =
    buildMap(profile.dictionaryOrder.size * 2) {
        profile.dictionaryOrder.forEachIndexed { index, dirName ->
            val title = snapshot.sourceTitle(dirName)
            putIfAbsent(title, index)
            putIfAbsent(dirName, index)
        }
    }

private fun dictionaryPriority(priorityMap: Map<String, Int>, dictName: String?): Int =
    dictName?.let { priorityMap[it] } ?: Int.MAX_VALUE

private fun LookupResult.withOrderedDictionaries(priorityMap: Map<String, Int>): LookupResult {
    if (priorityMap.isEmpty()) return this
    return copy(
        term = term.copy(
            glossaries = term.glossaries.sortedByDictionaryPriority(priorityMap) { it.dictName }.toTypedArray(),
            frequencies = term.frequencies.sortedByDictionaryPriority(priorityMap) { it.dictName }.toTypedArray(),
            pitches = term.pitches.sortedByDictionaryPriority(priorityMap) { it.dictName }.toTypedArray(),
        ),
    )
}

private inline fun <T> Array<T>.sortedByDictionaryPriority(
    priorityMap: Map<String, Int>,
    crossinline dictName: (T) -> String,
): List<T> {
    if (priorityMap.isEmpty() || size <= 1) return toList()
    return withIndex()
        .sortedWith(
            compareBy<IndexedValue<T>> { dictionaryPriority(priorityMap, dictName(it.value)) }
                .thenBy { it.index },
        )
        .map { it.value }
}

internal fun buildKanjiEntryJson(character: String, entry: KanjiEntry): JsonObject = buildJsonObject {
    put("matched", character)
    put("deinflected", character)
    put("kanji", buildJsonObject {
        put("character", character)
        put("dictName", entry.dictName)
        putJsonArray("onyomi") {
            for (reading in entry.onyomi.split(",").map { it.trim() }.filter { it.isNotEmpty() }) {
                add(JsonPrimitive(reading))
            }
        }
        putJsonArray("kunyomi") {
            for (reading in entry.kunyomi.split(",").map { it.trim() }.filter { it.isNotEmpty() }) {
                add(JsonPrimitive(reading))
            }
        }
        put("tags", entry.tags)
        putJsonArray("definitions") {
            for (def in entry.definitions) {
                add(JsonPrimitive(decodeKanjiDefinition(def)))
            }
        }
        put("stats", buildJsonObject {
            for ((key, value) in entry.stats) put(key, value)
        })
    })
}
