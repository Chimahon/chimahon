package chimahon

import android.util.Base64
import android.util.Log
import chimahon.anki.AnkiProfile
import chimahon.dictionary.AnalyzerRegistry
import chimahon.dictionary.DICTIONARY_TYPES_MARKER
import chimahon.dictionary.DictionaryCommitter
import chimahon.dictionary.DictionaryDeinflectionResolution
import chimahon.dictionary.DictionaryType
import chimahon.dictionary.FrequencyList
import chimahon.dictionary.MorphologicalAnalyzer
import chimahon.dictionary.ParserMode
import chimahon.dictionary.probeDictionaryTypes
import chimahon.dictionary.readDictionaryTypes
import chimahon.dictionary.readFrequencyList
import chimahon.dictionary.resolveDictionaryDeinflections
import chimahon.dictionary.touchDictionariesDir
import chimahon.dictionary.writeDictionaryTypes
import chimahon.diagnostics.LookupProfiler
import chimahon.ocr.effectiveSearchResolution
import chimahon.ocr.nextWordBoundarySubstring
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.LinkedHashMap

class DictionaryRepository(
    private val externalFilesDir: File?,
    /** The [ParserMode] chosen for a language code. */
    private val parserMode: (languageCode: String) -> String = { ParserMode.Legacy },
) {
    private var session: Long? = null
    val lookupSession: Long? get() = session
    private var configuredPaths: DictionaryPaths = DictionaryPaths()
    private var cachedStyles: List<DictionaryStyle> = emptyList()
    private var frequencyLists: List<FrequencyList> = emptyList()
    /** ID of the profile that was last used to call [warmUp].  Prevents redundant engine rebuilds. */
    private var lastWarmedProfileId: String = ""

    /**
     * Exact-match slot for the most recently completed search-resolution lookup.
     *
     * Hosts often query once for anchor/highlight geometry and the popup queries the same word
     * immediately afterward. Keeping only the latest result means the second identical call does not
     * repeat the native query, without building a long-lived dictionary cache. A hit is consumed, so
     * the slot cannot serve stale results to an unbounded sequence of later lookups.
     */
    private data class CoalescedLookupKey(
        val query: String,
        val languageCode: String,
        val profile: AnkiProfile,
        val parserMode: String,
        val paths: DictionaryPaths,
        val maxResults: Int = 20,
    )

    private data class CoalescedLookup(
        val key: CoalescedLookupKey,
        val result: LookupResult2,
    )

    private val coalescedLookupLock = Any()
    private var coalescedLookup: CoalescedLookup? = null

    private fun clearCoalescedLookup() {
        synchronized(coalescedLookupLock) {
            coalescedLookup = null
        }
    }

    /** The language's [MorphologicalAnalyzer], when its [ParserMode] is the analyzer. */
    private fun analyzerFor(languageCode: String): MorphologicalAnalyzer? =
        AnalyzerRegistry.get(languageCode)?.takeIf { parserMode(languageCode) == ParserMode.Analyzer }

    /** Analyzers cache what the dictionaries hold; call whenever the session changes. */
    private fun invalidateAnalyzers() {
        AnalyzerRegistry.all.forEach { it.invalidate() }
    }

    /**
     * Guards the native query session. Lookups take the READ lock so any number of them run
     * concurrently; anything that can invalidate the session (engine rebuild, destroy) takes the
     * WRITE lock and therefore waits for in-flight lookups to finish. This replaces
     * `@Synchronized` on every method, which serialised every lookup behind the slowest one and -
     * because the popup ran recursive lookups on the main thread - froze the UI whenever a
     * background lookup happened to be mid-query.
     *
     * `ReentrantReadWriteLock` cannot upgrade read -> write, so [lookup] warms up BEFORE taking the
     * read lock rather than calling [warmUp] from inside it.
     */
    private val sessionLock = java.util.concurrent.locks.ReentrantReadWriteLock()

    /**
     * Warm up the query engine for [paths].
     * An engine rebuild is only triggered when [paths] or [profileId] differ
     * from the last warmed state, so calling this at every reader-open is safe.
     *
     * @param profileId optional profile ID for dedup tracking (empty = legacy callers)
     * @param languageCode the language to be looked up, whose analyzer is loaded too
     */
    fun warmUp(paths: DictionaryPaths, profileId: String = "", languageCode: String = "", profilingId: Long = 0) {
        try {
            analyzerFor(languageCode.lowercase())?.warmUp()
        } catch (e: Exception) {
            Log.e("DictionaryRepo", "$languageCode analyzer failed to load", e)
        }
        // Cheap check first, under the read lock, so the common "nothing changed" case never
        // contends with concurrent lookups. rebuildQuery + getStyles are the expensive part and
        // only belong behind the write lock.
        val needsRebuild = sessionLock.readLock().run {
            LookupProfiler.section(profilingId, "lock.warmup_read.wait") { lock() }
            try {
                session == null || paths != configuredPaths ||
                    (profileId.isNotEmpty() && profileId != lastWarmedProfileId)
            } finally {
                unlock()
            }
        }
        if (!needsRebuild) return

        LookupProfiler.section(profilingId, "lock.write.wait") { sessionLock.writeLock().lock() }
        try {
            val activeSession = session ?: LookupProfiler.section(profilingId, "engine.create") { HoshiDicts.createLookupObject() }.also { session = it }
            // Re-check: another thread may have warmed it while we waited for the write lock.
            val pathsChanged = paths != configuredPaths
            val profileChanged = profileId.isNotEmpty() && profileId != lastWarmedProfileId
            if (!pathsChanged && !profileChanged) return
            LookupProfiler.section(profilingId, "engine.rebuild") { HoshiDicts.rebuildQuery(
                session = activeSession,
                termPaths = paths.termPaths.toTypedArray(),
                freqPaths = paths.freqPaths.toTypedArray(),
                pitchPaths = paths.pitchPaths.toTypedArray(),
                kanjiPaths = paths.kanjiPaths.toTypedArray(),
            ) }
            cachedStyles = LookupProfiler.section(profilingId, "engine.styles") { HoshiDicts.getStyles(activeSession).toList() }
            frequencyLists = paths.freqPaths.mapNotNull { readFrequencyList(File(it)) }
            invalidateAnalyzers()
            configuredPaths = paths
            if (profileId.isNotEmpty()) lastWarmedProfileId = profileId
            clearCoalescedLookup()
        } finally {
            sessionLock.writeLock().unlock()
        }
    }

    fun lookup(
        query: String,
        paths: DictionaryPaths,
        languageCode: String = "",
        profilingId: Long = 0,
        maxResults: Int = 20,
    ): LookupResult2 {
        val requestId = profilingId.takeIf { it != 0L } ?: LookupProfiler.start(query)

        // Warm up BEFORE taking the read lock. `ReentrantReadWriteLock` cannot upgrade a held read
        // lock to a write lock, so calling warmUp from inside readLocked would deadlock whenever a
        // rebuild turned out to be needed - which is exactly the case warmUp exists for.
        LookupProfiler.section(requestId, "repo.warmup") { warmUp(paths, languageCode = languageCode, profilingId = requestId) }

        return LookupProfiler.section(requestId, "repo.lookup") { readLocked(requestId) {
            // warmUp above always creates the session (it treats session == null as "needs
            // rebuild"), so by here it exists. Creating it here instead would be a bug: this is a
            // read lock, so two concurrent lookups could both observe null and each call
            // createLookupObject, leaking a native session. Taking the write lock to create it would
            // deadlock against the read lock already held.
            val activeSession = session ?: return@readLocked LookupResult2(
                results = emptyList(),
                styles = emptyList(),
                mediaDataUris = emptyMap(),
                error = null,
                profilingId = requestId,
            )

        val effectiveLang = languageCode.lowercase()

        fun resolve(rawResults: List<LookupResult>): DictionaryDeinflectionResolution = resolveDictionaryDeinflections(
            rawResults = rawResults,
            queryTerms = { candidate ->
                LookupProfiler.section(requestId, "jni.query") { HoshiDicts.query(activeSession, candidate) }
            },
            preProcess = null,
            maxResults = maxResults,
        )

        // The language's morphological analyzer, when it is switched on: one card per lemma, each
        // with its breakdown. If it fails or finds nothing to show (an entry may only redirect to a
        // word no dictionary has), the lookup goes on as in Legacy mode.
        val analyzed = analyzerFor(effectiveLang)?.let { analyzer ->
            try {
                resolve(analyzer.lookup(activeSession, query, maxResults, frequencyLists, requestId)).takeIf { it.results.isNotEmpty() }
            } catch (e: Exception) {
                Log.e("DictionaryRepo", "$effectiveLang analyzer failed", e)
                null
            }
        }
        val genericDeinflector = if (effectiveLang == "ja" || analyzed != null) null else LookupProfiler.section(requestId, "deinflector.init") {
            chimahon.dictionary.DeinflectorRegistry.get(effectiveLang)
        }

        val usedNativeLookup = analyzed == null && (effectiveLang == "ja" || genericDeinflector == null)

        fun nativeLookup() = LookupProfiler.section(requestId, "jni.lookup") {
            if (requestId != 0L) HoshiDicts.lookupProfiled(activeSession, query, maxResults, 16, requestId).toList()
            else HoshiDicts.lookup(activeSession, query, maxResults, 16).toList()
        }

        var dictionaryDeinflectionsApplied = false
        val results = if (analyzed != null || usedNativeLookup) {
            val resolution = analyzed ?: resolve(nativeLookup())
            dictionaryDeinflectionsApplied = resolution.modified
            resolution.results
        } else {
            val deinflector = checkNotNull(genericDeinflector)
            val finalResults = mutableListOf<chimahon.LookupResult>()
            for (i in query.length downTo 1) {
                val substring = query.substring(0, i)
                val candidates = mutableMapOf<String, chimahon.dictionary.DeinflectionResult>()
                for (preprocessed in deinflector.preProcess(substring).distinct()) {
                    for (deinflected in deinflector.deinflect(preprocessed, effectiveLang)) {
                        if (deinflected.text !in candidates) {
                            candidates[deinflected.text] = deinflected
                        }
                    }
                }
                if (candidates.isNotEmpty()) {
                    val substringResults = candidates.flatMap { (candidateText, deinflected) ->
                        LookupProfiler.section(requestId, "jni.query") { HoshiDicts.query(activeSession, candidateText) }.map { termResult ->
                            chimahon.LookupResult(
                                matched = substring,
                                deinflected = candidateText,
                                process = emptyArray(),
                                term = termResult,
                                preprocessorSteps = 0,
                            )
                        }
                    }
                    finalResults.addAll(substringResults)
                }
            }
            val resolution = resolveDictionaryDeinflections(
                rawResults = finalResults,
                queryTerms = { candidate ->
                    LookupProfiler.section(requestId, "jni.query") { HoshiDicts.query(activeSession, candidate) }
                },
                preProcess = { deinflector.preProcess(it) },
                maxResults = maxResults,
            )
            if (resolution.modified) {
                resolution.results
            } else {
                finalResults.distinctBy { it.term.expression to it.term.reading }.take(maxResults)
            }
        }

        // Media loading is now deferred — don't block on I/O here
        // Last expression, not a `return`: a non-local return would make the lambda's inferred type
        // Nothing and `readLocked` would fail to unify with LookupResult2.
        LookupResult2(
            results = results,
            styles = cachedStyles,
            mediaDataUris = emptyMap(),  // Empty on critical path
            error = null,
            profilingId = requestId,
            session = if (usedNativeLookup && !dictionaryDeinflectionsApplied) activeSession else 0L,
        )
        } }
    }

    /**
     * Runs [lookup] honoring the profile's effective search resolution.
     * With "word" resolution (yomitan `translation.searchResolution='word'`), when
     * a query yields no results it is retried cutting at word boundaries. Returns
     * the last empty (or first non-empty) result.
     *
     * This is also the duplicate-query handoff used by reader hosts and [OcrLookupPopup]:
     * both call the same canonical query, so the popup can consume the host's immediately
     * preceding identical lookup instead of repeating the native query. Only the latest
     * successful result is retained, and a hit is consumed rather than cached indefinitely.
     */
    /**
     * Returns the longest matched code-point length at the start of [query] without materializing
     * glossaries, frequencies, pitches, or overwriting the active lookup / coalesced cache.
     */
    fun matchLength(
        query: String,
        paths: DictionaryPaths,
        languageCode: String = "",
        scanLength: Int = 16,
    ): Int {
        if (query.isEmpty() || scanLength <= 0 || paths.termPaths.isEmpty()) return 0
        warmUp(paths)
        return readLocked {
            val activeSession = session ?: return@readLocked 0
            val effectiveLang = languageCode.lowercase()
            val genericDeinflector = if (effectiveLang == "ja") null else chimahon.dictionary.DeinflectorRegistry.get(effectiveLang)
            if (effectiveLang == "ja" || genericDeinflector == null) {
                HoshiDicts.matchLength(activeSession, query, scanLength)
            } else {
                val maxCp = minOf(scanLength, query.codePointCount(0, query.length))
                var endIdx = query.offsetByCodePoints(0, maxCp)
                for (cpCount in maxCp downTo 1) {
                    val substring = query.substring(0, endIdx)
                    val seen = HashSet<String>()
                    for (preprocessed in genericDeinflector.preProcess(substring)) {
                        for (deinflected in genericDeinflector.deinflect(preprocessed, effectiveLang)) {
                            if (seen.add(deinflected.text) && HoshiDicts.hasTerm(activeSession, deinflected.text)) {
                                return@readLocked cpCount
                            }
                        }
                    }
                    if (cpCount > 1) {
                        endIdx = query.offsetByCodePoints(endIdx, -1)
                    }
                }
                0
            }
        }
    }

    fun lookupWithSearchResolution(
        query: String,
        paths: DictionaryPaths,
        activeProfile: AnkiProfile,
        profilingId: Long = 0,
        maxResults: Int = 20,
    ): LookupResult2 {
        val key = CoalescedLookupKey(
            query = query,
            languageCode = activeProfile.languageCode,
            profile = activeProfile,
            parserMode = parserMode(activeProfile.languageCode.lowercase()),
            paths = paths,
            maxResults = maxResults,
        )
        synchronized(coalescedLookupLock) {
            val pending = coalescedLookup
            if (pending != null && pending.key == key) {
                coalescedLookup = null
                LookupProfiler.mark(pending.result.profilingId, "repo.coalesced")
                LookupProfiler.mark(profilingId, "request.coalesced", "source=${pending.result.profilingId}")
                return pending.result
            }
        }

        val requestId = profilingId.takeIf { it != 0L } ?: LookupProfiler.start(query)
        LookupProfiler.mark(requestId, "repo.started", activeProfile.languageCode)
        paths.termPaths.forEachIndexed { index, path -> LookupProfiler.mark(requestId, "dictionary.term.$index", path) }
        paths.freqPaths.forEachIndexed { index, path -> LookupProfiler.mark(requestId, "dictionary.freq.$index", path) }
        paths.pitchPaths.forEachIndexed { index, path -> LookupProfiler.mark(requestId, "dictionary.pitch.$index", path) }
        fun lookupOne(text: String) = lookup(text, paths, activeProfile.languageCode, requestId, maxResults = maxResults)
        val result = if (effectiveSearchResolution(activeProfile.searchResolution, activeProfile.languageCode) != AnkiProfile.SEARCH_RESOLUTION_WORD) {
            lookupOne(query)
        } else {
            var current = query
            var retryResult = lookupOne(current)
            var guard = 0
            while (
                current.isNotEmpty() &&
                retryResult.error == null &&
                retryResult.results.isEmpty() &&
                guard++ < 8
            ) {
                current = nextWordBoundarySubstring(current)
                if (current.isEmpty()) break
                retryResult = lookupOne(current)
            }
            retryResult
        }

        if (result.error == null) {
            synchronized(coalescedLookupLock) {
                coalescedLookup = CoalescedLookup(key, result)
            }
        }
        LookupProfiler.mark(requestId, "repo.ready", "results=${result.results.size}")
        return result
    }

    /** Runs [block] holding the session read lock, so concurrent lookups proceed in parallel. */
    private inline fun <T> readLocked(profilingId: Long = 0, block: () -> T): T {
        LookupProfiler.section(profilingId, "lock.read.wait") { sessionLock.readLock().lock() }
        return try {
            block()
        } finally {
            sessionLock.readLock().unlock()
        }
    }

    fun loadMediaAsync(
        results: List<LookupResult>,
        filterDictionaries: Set<String>? = null,
    ): Map<String, String> = readLocked {
        val activeSession = session ?: return emptyMap()
        buildMediaDataUris(activeSession, results, filterDictionaries)
    }

    fun queryKanji(char: String): KanjiResult? = readLocked {
        val activeSession = session ?: return null
        return try {
            HoshiDicts.queryKanji(activeSession, char)
        } catch (e: Exception) {
            Log.e("DictionaryRepo", "queryKanji failed for '$char'", e)
            null
        }
    }

    fun invalidateSession() {
        sessionLock.writeLock().lock()
        try {
            configuredPaths = DictionaryPaths()
            lastWarmedProfileId = ""
            invalidateAnalyzers()
            clearCoalescedLookup()
        } finally {
            sessionLock.writeLock().unlock()
        }
    }

    fun close() {
        sessionLock.writeLock().lock()
        try {
            session?.let(HoshiDicts::destroyLookupObject)
            session = null
            invalidateAnalyzers()
            configuredPaths = DictionaryPaths()
            cachedStyles = emptyList()
            lastWarmedProfileId = ""
            clearCoalescedLookup()
        } finally {
            sessionLock.writeLock().unlock()
        }
    }

    private fun buildMediaDataUris(
        activeSession: Long,
        results: List<LookupResult>,
        filterDictionaries: Set<String>? = null,
    ): Map<String, String> {
        val requested = linkedSetOf<Pair<String, String>>()
        run loop@{
            results.forEach { lookup ->
                lookup.term.glossaries.forEach { glossary ->
                    if (filterDictionaries != null && glossary.dictName !in filterDictionaries) {
                        return@forEach
                    }
                    extractImagePaths(glossary.glossary)
                        .forEach { path ->
                            requested += glossary.dictName to path
                            if (requested.size >= MAX_PRELOADED_MEDIA_ITEMS) return@loop
                        }
                }
            }
        }

        val limitedRequested = requested.take(MAX_PRELOADED_MEDIA_ITEMS)
        val out = LinkedHashMap<String, String>(limitedRequested.size)
        limitedRequested.forEach { (dictName, path) ->
            val bytes = HoshiDicts.getMediaFile(activeSession, dictName, path) ?: return@forEach
            if (bytes.size > MAX_PRELOADED_MEDIA_BYTES) return@forEach

            val mime = guessMimeType(path)
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val dataUri = "data:$mime;base64,$b64"
            for (candidate in normalizeMediaPathCandidates(path)) {
                out[mediaKey(dictName, candidate)] = dataUri
            }
        }

        return out
    }

    private fun extractImagePaths(glossary: String): Set<String> {
        val text = glossary.trim()
        if (text.isEmpty() || !(text.startsWith("{") || text.startsWith("["))) return emptySet()
        if (!text.contains("\"img\"") && !text.contains("\"image\"")) return emptySet()

        return runCatching {
            val root: Any = if (text.startsWith("[")) JSONArray(text) else JSONObject(text)
            val found = linkedSetOf<String>()
            walkJson(root) { node ->
                val isImageNode = node.optString("tag") == "img" || node.optString("type") == "image"
                if (isImageNode) {
                    val candidate = node.optString("path").ifBlank { node.optString("src") }
                    candidate.takeIf { it.isNotBlank() }?.let(found::add)
                }
            }
            found
        }.getOrDefault(emptySet())
    }

    private fun walkJson(element: Any?, onObject: (JSONObject) -> Unit) {
        when (element) {
            is JSONObject -> {
                onObject(element)
                val keys = element.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val next = element.opt(key)
                    if (next is JSONObject || next is JSONArray) walkJson(next, onObject)
                }
            }
            is JSONArray -> {
                for (i in 0 until element.length()) {
                    val next = element.opt(i)
                    if (next is JSONObject || next is JSONArray) walkJson(next, onObject)
                }
            }
        }
    }

    private fun guessMimeType(path: String): String {
        return when (path.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "svg" -> "image/svg+xml"
            "bmp" -> "image/bmp"
            else -> "image/png"
        }
    }

    private fun mediaKey(dictName: String, path: String): String = "$dictName\u0000$path"

    private fun normalizeMediaPathCandidates(rawPath: String): Set<String> {
        val candidates = linkedSetOf(
            rawPath,
            rawPath.removePrefix("./"),
            rawPath.removePrefix("/"),
            rawPath.replace('\\', '/'),
        )
        runCatching { URLDecoder.decode(rawPath, StandardCharsets.UTF_8.name()) }
            .getOrNull()
            ?.let {
                candidates += it
                candidates += it.removePrefix("./")
                candidates += it.removePrefix("/")
                candidates += it.replace('\\', '/')
            }
        return candidates
    }

    data class LookupResult2(
        val results: List<LookupResult>,
        val styles: List<DictionaryStyle>,
        val mediaDataUris: Map<String, String>,
        val error: String?,
        val profilingId: Long = 0,
        /** Native session owning the results, for native card grouping. */
        val session: Long = 0,
    )

    companion object {
        private const val MAX_PRELOADED_MEDIA_ITEMS = 100
        private const val MAX_PRELOADED_MEDIA_BYTES = 256 * 1024

        /** Type directories a dictionary folder can live in, in primary order. */
        private val TYPE_SUBDIRS = DictionaryType.all.map { it.dirName }

        @Synchronized
        fun migrateFlatDictionaries(dictionariesDir: File) {
            if (!dictionariesDir.isDirectory) return

            val typeSubdirSet = TYPE_SUBDIRS.toSet()
            val flatDirs = dictionariesDir.listFiles()
                ?.filter { it.isDirectory && it.name !in typeSubdirSet && !it.name.startsWith(".") }
                .orEmpty()

            if (flatDirs.isEmpty()) return

            for (flatDir in flatDirs) {
                migrateSingleFlatDictionary(flatDir, dictionariesDir)
            }
        }

        /**
         * Moves a dictionary written by an older build, which sat directly in the dictionaries
         * directory, into its type directory. The folder is moved as one folder and its types are
         * recorded inside it, instead of being copied once per type.
         */
        private fun migrateSingleFlatDictionary(flatDir: File, dictionariesDir: File) {
            val dictName = flatDir.name
            if (!File(flatDir, "hash.table").isFile && !File(flatDir, "phf.table").isFile) {
                Log.w("DictMigration", "Skipping '$dictName' — no hash.table or phf.table")
                return
            }
            try {
                val types = probeDictionaryTypes(flatDir)
                if (types.isEmpty()) {
                    Log.w("DictMigration", "Skipping '$dictName' — no recognizable entries")
                    return
                }
                DictionaryCommitter.commit(flatDir, dictionariesDir, dictName, types)
                flatDir.deleteRecursively()
                Log.i("DictMigration", "Migrated '$dictName' into ${types.joinToString(", ") { it.dirName }}")
            } catch (e: Exception) {
                Log.e("DictMigration", "Failed to migrate '$dictName': ${e.message}")
            }
        }

        /**
         * One-time pass over dictionaries that were written before a folder recorded the types it
         * serves: it writes that record, and removes the duplicate folder copies earlier builds made.
         *
         * Nothing is copied, so this cannot fail for lack of space. The record is what the folder's
         * contents report, and the committed folder is a dictionary's only copy, so a leftover in
         * another type directory is removed with it. The marker is written only after the whole pass
         * succeeded, so an interrupted pass runs again on the next launch.
         */
        @Synchronized
        fun ensureDictionaryTypes(
            dictionariesDir: File,
            probe: (String) -> LongArray = HoshiDicts::probeEntryTypes,
        ) {
            if (!dictionariesDir.isDirectory) return
            val marker = File(dictionariesDir, DICTIONARY_TYPES_MARKER)
            if (marker.exists()) return

            try {
                val copiesByName = LinkedHashMap<String, MutableList<Pair<DictionaryType, File>>>()
                for (type in DictionaryType.all) {
                    val typeDir = File(dictionariesDir, type.dirName)
                    for (folder in typeDir.listFiles().orEmpty()) {
                        if (!folder.isDirectory || folder.name.startsWith(".")) continue
                        copiesByName.getOrPut(folder.name) { mutableListOf() } += type to folder
                    }
                }

                for ((name, copies) in copiesByName) {
                    val (primaryType, primaryDir) = copies.first()
                    val servedTypes = probeDictionaryTypes(primaryDir, probe)
                        .ifEmpty { readDictionaryTypes(primaryDir) ?: listOf(primaryType) }
                    writeDictionaryTypes(primaryDir, servedTypes)

                    for ((type, copy) in copies.drop(1)) {
                        if (copy.deleteRecursively()) {
                            Log.i("DictTypes", "Removed duplicate copy of '$name' from ${type.dirName}/")
                        } else {
                            Log.w("DictTypes", "Could not remove duplicate copy at ${copy.absolutePath}")
                        }
                    }
                }

                marker.writeText("1")
                touchDictionariesDir(dictionariesDir)
                Log.i("DictTypes", "Type pass done for ${copiesByName.size} dictionaries")
            } catch (e: Exception) {
                Log.e("DictTypes", "Type pass failed", e)
            }
        }
    }
}
