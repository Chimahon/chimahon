package chimahon.sync.drive

import android.content.Context
import com.canopus.chimareader.data.AnimeStats
import com.canopus.chimareader.data.AnimeStatsStorage
import com.canopus.chimareader.data.AnkiStats
import com.canopus.chimareader.data.AnkiStatsStorage
import com.canopus.chimareader.data.MangaStats
import com.canopus.chimareader.data.MangaStatsStorage
import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.preferenceKey
import eu.kanade.tachiyomi.source.sourcePreferences
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.data.DatabaseHandler
import tachiyomi.data.handlers.anime.AnimeDatabaseHandler
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.manga.model.CustomMangaInfo
import tachiyomi.domain.manga.repository.CustomMangaRepository
import kotlin.math.max

/**
 * Handles parity sync for all Chimahon auxiliary data stores:
 * - Anki/Dictionary profiles (`pref_anki_profiles`, `pref_active_profile_id`)
 * - Cross-device-safe per-title / per-source profile overrides
 * - App preferences & per-source extension preferences (delta-only via baseline)
 * - Manga & Anime tracking (`manga_sync`, `anime_sync`)
 * - Excluded scanlators (manga & anime)
 * - Extension stores & Anime/Novel extension repos
 * - Saved searches & Feeds (manga & anime)
 * - Search history & MPV Custom Buttons
 * - MangaStats, AnkiStats, and AnimeStats (with cross-device `(source, url)` remapping)
 */
internal class DriveSyncAuxiliaryStore(
    private val context: Context,
    private val mainHandler: DatabaseHandler,
    private val animeHandler: AnimeDatabaseHandler,
    private val preferenceStore: PreferenceStore,
    private val sourceManager: SourceManager,
    private val customMangaRepository: CustomMangaRepository,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    data class AuxiliaryExport(
        val mangaTracks: List<DriveTrackOp> = emptyList(),
        val mangaExcludedScanlators: List<DriveExcludedScanlatorsOp> = emptyList(),
        val animeTracks: List<DriveTrackOp> = emptyList(),
        val animeExcludedScanlators: List<DriveExcludedScanlatorsOp> = emptyList(),
        val mangaStats: List<DriveMangaStatOp> = emptyList(),
        val ankiStats: List<DriveAnkiStatOp> = emptyList(),
        val animeStats: List<DriveAnimeStatOp> = emptyList(),
        val ankiProfiles: DriveAnkiProfilesOp? = null,
        val profileOverrides: List<DriveProfileOverrideOp> = emptyList(),
        val appPreferences: List<DrivePreferenceOp> = emptyList(),
        val sourcePreferences: List<DriveSourcePreferencesOp> = emptyList(),
        val extensionStores: List<DriveExtensionStoreOp> = emptyList(),
        val extensionRepos: List<DriveExtensionRepoOp> = emptyList(),
        val savedSearches: List<DriveSavedSearchOp> = emptyList(),
        val feeds: List<DriveFeedOp> = emptyList(),
        val searchHistory: List<DriveSearchHistoryOp> = emptyList(),
        val customButtons: List<DriveCustomButtonOp> = emptyList(),
        val mergedMangas: List<DriveMergedEntryOp> = emptyList(),
        val customMangaInfos: List<DriveCustomMangaInfoOp> = emptyList(),
        val flatMetadatas: List<DriveFlatMetadataOp> = emptyList(),
        val mergedAnimes: List<DriveMergedEntryOp> = emptyList(),
        val novelHistory: List<DriveHistoryOp> = emptyList(),
    )

    suspend fun exportAuxiliary(
        nowMs: Long,
        settings: SyncSettings,
        fullSnapshot: Boolean,
        dirtyMangaTrackIds: Set<Long> = emptySet(),
        dirtyMangaScanlatorIds: Set<Long> = emptySet(),
        dirtyAnimeTrackIds: Set<Long> = emptySet(),
        dirtyAnimeScanlatorIds: Set<Long> = emptySet(),
        dirtyMergedMangaIds: Set<Long> = emptySet(),
        dirtyFlatMetadataMangaIds: Set<Long> = emptySet(),
        dirtyMergedAnimeIds: Set<Long> = emptySet(),
        dirtyNovelHistoryChapterIds: Set<Long> = emptySet(),
    ): AuxiliaryExport {
        val mangaKeyMap = mutableMapOf<Long, Pair<Long, String>>()
        val animeKeyMap = mutableMapOf<Long, Pair<Long, String>>()

        mainHandler.await {
            mangasQueries.getFavorites().executeAsList().forEach { mangaKeyMap[it._id] = it.source to it.url }
        }
        animeHandler.await {
            animesQueries.getFavorites().executeAsList().forEach { animeKeyMap[it._id] = it.source to it.url }
        }

        val resolveMangaKey: (Long) -> Pair<Long, String>? = { id ->
            mangaKeyMap[id] ?: runCatching {
                var found: Pair<Long, String>? = null
                kotlinx.coroutines.runBlocking {
                    mainHandler.await {
                        mangasQueries.getMangaById(id).executeAsOneOrNull()?.let { found = it.source to it.url }
                    }
                }
                found
            }.getOrNull()
        }
        val resolveAnimeKey: (Long) -> Pair<Long, String>? = { id ->
            animeKeyMap[id] ?: runCatching {
                var found: Pair<Long, String>? = null
                kotlinx.coroutines.runBlocking {
                    animeHandler.await {
                        animesQueries.getAnimeById(id).executeAsOneOrNull()?.let { found = it.source to it.url }
                    }
                }
                found
            }.getOrNull()
        }

        // 1. Anki Profiles + Overrides + App Preferences
        var ankiProfilesOp: DriveAnkiProfilesOp? = null
        var profileOverrideOps: List<DriveProfileOverrideOp> = emptyList()
        var appPrefOps: List<DrivePreferenceOp> = emptyList()
        if (settings.appSettings) {
            val profilesBaseline = getKv(KV_ANKI_PROFILES)
            val (exportedProfiles, nextProfilesBaseline) = DriveSyncPreferencesAndProfiles.exportAnkiProfiles(
                preferenceStore = preferenceStore,
                baselineRaw = profilesBaseline,
                nowMs = nowMs,
                fullSnapshot = fullSnapshot,
            )
            ankiProfilesOp = exportedProfiles
            if (nextProfilesBaseline != profilesBaseline) {
                putKv(KV_ANKI_PROFILES, nextProfilesBaseline, nowMs)
            }

            val overridesBaseline = getKv(KV_PROFILE_OVERRIDES)
            val (exportedOverrides, nextOverridesBaseline) = DriveSyncPreferencesAndProfiles.exportProfileOverrides(
                preferenceStore = preferenceStore,
                baselineRaw = overridesBaseline,
                nowMs = nowMs,
                fullSnapshot = fullSnapshot,
                resolveMangaKey = resolveMangaKey,
                resolveAnimeKey = resolveAnimeKey,
            )
            profileOverrideOps = exportedOverrides
            if (nextOverridesBaseline != overridesBaseline) {
                putKv(KV_PROFILE_OVERRIDES, nextOverridesBaseline, nowMs)
            }

            val categoryMaps = loadCategorySyncMaps()
            val appPrefBaseline = getKv(KV_APP_PREFS)
            val currentAppPrefs = DriveSyncPreferencesAndProfiles.snapshotPrefsMap(
                allPrefs = preferenceStore.getAll(),
                predicate = { DriveSyncPreferencesAndProfiles.isSyncableAppPref(it, settings.privateSettings) },
                categoryMaps = categoryMaps,
            )
            val (exportedPrefs, nextAppPrefBaseline) = DriveSyncPreferencesAndProfiles.exportPreferencesDelta(
                currentMap = currentAppPrefs,
                baselineRaw = appPrefBaseline,
                nowMs = nowMs,
                fullSnapshot = fullSnapshot,
            )
            appPrefOps = exportedPrefs
            if (nextAppPrefBaseline != appPrefBaseline) {
                putKv(KV_APP_PREFS, nextAppPrefBaseline, nowMs)
            }
        }

        // 2. Source Preferences
        val sourcePrefOps = mutableListOf<DriveSourcePreferencesOp>()
        if (settings.sourceSettings) {
            val baselineMap = decodeStringMap(getKv(KV_SOURCE_PREFS)).toMutableMap()
            var baselineChanged = false
            sourceManager.getAll().filterIsInstance<ConfigurableSource>().forEach { src ->
                val srcKey = src.preferenceKey()
                val cur = DriveSyncPreferencesAndProfiles.snapshotPrefsMap(
                    allPrefs = src.sourcePreferences().all,
                    predicate = { DriveSyncPreferencesAndProfiles.isSyncableSourcePref(it, settings.privateSettings) },
                )
                val prevRaw = baselineMap[srcKey]
                val (ops, nextRaw) = DriveSyncPreferencesAndProfiles.exportPreferencesDelta(
                    currentMap = cur,
                    baselineRaw = prevRaw,
                    nowMs = nowMs,
                    fullSnapshot = fullSnapshot,
                )
                if (ops.isNotEmpty()) {
                    sourcePrefOps.add(DriveSourcePreferencesOp(srcKey, ops, nowMs))
                }
                if (nextRaw != prevRaw) {
                    baselineMap[srcKey] = nextRaw
                    baselineChanged = true
                }
            }
            if (baselineChanged) {
                putKv(KV_SOURCE_PREFS, json.encodeToString(baselineMap), nowMs)
            }
        }

        // 3. Manga & Anime Tracking
        val mangaTracks = mutableListOf<DriveTrackOp>()
        val animeTracks = mutableListOf<DriveTrackOp>()
        if (settings.tracking) {
            mainHandler.await {
                val trackRows = if (fullSnapshot) {
                    manga_syncQueries.getTracks().executeAsList()
                } else if (dirtyMangaTrackIds.isNotEmpty()) {
                    manga_syncQueries.getTracksByMangaIds(dirtyMangaTrackIds).executeAsList()
                } else {
                    emptyList()
                }
                trackRows.forEach { t ->
                    val m = mangasQueries.getMangaById(t.manga_id).executeAsOneOrNull() ?: return@forEach
                    mangaTracks.add(
                        DriveTrackOp(
                            parentSource = m.source,
                            parentUrl = m.url,
                            syncId = t.sync_id,
                            remoteId = t.remote_id,
                            libraryId = t.library_id,
                            title = t.title,
                            lastProgress = t.last_chapter_read,
                            totalItems = t.total_chapters,
                            status = t.status,
                            score = t.score,
                            remoteUrl = t.remote_url,
                            startDate = t.start_date,
                            finishDate = t.finish_date,
                            privateTrack = t.private_,
                            updatedAt = nowMs,
                        ),
                    )
                }
            }
            animeHandler.await {
                val trackRows = if (fullSnapshot) {
                    anime_syncQueries.getAnimeTracks().executeAsList()
                } else if (dirtyAnimeTrackIds.isNotEmpty()) {
                    dirtyAnimeTrackIds.flatMap { anime_syncQueries.getTracksByAnimeId(it).executeAsList() }
                } else {
                    emptyList()
                }
                trackRows.forEach { t ->
                    val a = animesQueries.getAnimeById(t.anime_id).executeAsOneOrNull() ?: return@forEach
                    animeTracks.add(
                        DriveTrackOp(
                            parentSource = a.source,
                            parentUrl = a.url,
                            syncId = t.sync_id,
                            remoteId = t.remote_id,
                            libraryId = t.library_id,
                            title = t.title,
                            lastProgress = t.last_episode_seen,
                            totalItems = t.total_episodes,
                            status = t.status,
                            score = t.score,
                            remoteUrl = t.remote_url,
                            startDate = t.start_date,
                            finishDate = t.finish_date,
                            privateTrack = t.private_,
                            updatedAt = nowMs,
                        ),
                    )
                }
            }
        }

        // 4. Excluded Scanlators
        val mangaExcluded = mutableListOf<DriveExcludedScanlatorsOp>()
        val animeExcluded = mutableListOf<DriveExcludedScanlatorsOp>()
        if (settings.libraryEntries && (fullSnapshot || dirtyMangaScanlatorIds.isNotEmpty())) {
            mainHandler.await {
                val targetIds = if (fullSnapshot) mangaKeyMap.keys else dirtyMangaScanlatorIds
                targetIds.forEach { mangaId ->
                    val m = mangasQueries.getMangaById(mangaId).executeAsOneOrNull() ?: return@forEach
                    val scanlators = excluded_scanlatorsQueries.getExcludedScanlatorsByMangaId(mangaId)
                        .executeAsList().sorted()
                    if (!fullSnapshot || scanlators.isNotEmpty()) {
                        val ts = drive_syncQueries.getEntityTimestamp("manga", mangaId, "excluded_scanlators")
                            .executeAsOneOrNull() ?: nowMs
                        mangaExcluded.add(DriveExcludedScanlatorsOp(m.source, m.url, scanlators, ts))
                    }
                }
            }
        }
        if (settings.animeEntries && (fullSnapshot || dirtyAnimeScanlatorIds.isNotEmpty())) {
            animeHandler.await {
                val targetIds = if (fullSnapshot) animeKeyMap.keys else dirtyAnimeScanlatorIds
                targetIds.forEach { animeId ->
                    val a = animesQueries.getAnimeById(animeId).executeAsOneOrNull() ?: return@forEach
                    val scanlators = excluded_anime_scanlatorsQueries.getExcludedScanlatorsByAnimeId(animeId)
                        .executeAsList().sorted()
                    if (!fullSnapshot || scanlators.isNotEmpty()) {
                        val ts = anime_drive_syncQueries.getAnimeEntityTimestamp("anime", animeId, "excluded_scanlators")
                            .executeAsOneOrNull() ?: nowMs
                        animeExcluded.add(DriveExcludedScanlatorsOp(a.source, a.url, scanlators, ts))
                    }
                }
            }
        }

        // 5. Extension Stores & Repos (baseline-diffed so idle sync = 0 ops)
        var extensionStoreOps: List<DriveExtensionStoreOp> = emptyList()
        var extensionRepoOps: List<DriveExtensionRepoOp> = emptyList()
        if (settings.extensionStores) {
            val allStores = mainHandler.awaitList { extension_storeQueries.getAll() }.map {
                DriveExtensionStoreOp(
                    indexUrl = it.index_url,
                    name = it.name,
                    badgeLabel = it.badge_label,
                    signingKey = it.signing_key,
                    contactWebsite = it.contact_website,
                    contactDiscord = it.contact_discord,
                    isLegacy = it.is_legacy,
                    extensionListUrl = it.extension_list_url,
                    updatedAt = nowMs,
                )
            }
            val storeFingerprint = allStores.map {
                "${it.indexUrl}|${it.name}|${it.badgeLabel}|${it.signingKey}|${it.contactWebsite}|${it.contactDiscord}|${it.isLegacy}|${it.extensionListUrl}"
            }.sorted().joinToString("\n")
            if (fullSnapshot || storeFingerprint != getKv(KV_EXTENSION_STORES)) {
                extensionStoreOps = allStores
                putKv(KV_EXTENSION_STORES, storeFingerprint, nowMs)
            }

            val animeRepos = animeHandler.awaitList { extension_reposQueries.findAll() }.map {
                DriveExtensionRepoOp(
                    domain = "anime",
                    baseUrl = it.base_url,
                    name = it.name,
                    shortName = it.short_name,
                    website = it.website,
                    signingKeyFingerprint = it.signing_key_fingerprint,
                    updatedAt = nowMs,
                )
            }
            val novelRepos = mainHandler.awaitList { novel_extension_reposQueries.findAll() }.map {
                DriveExtensionRepoOp(
                    domain = "novel",
                    baseUrl = it.base_url,
                    name = it.name,
                    shortName = it.short_name,
                    website = it.website,
                    signingKeyFingerprint = it.signing_key_fingerprint,
                    updatedAt = nowMs,
                )
            }
            val allRepos = animeRepos + novelRepos
            val repoFingerprint = allRepos.map {
                "${it.domain}|${it.baseUrl}|${it.name}|${it.shortName}|${it.website}|${it.signingKeyFingerprint}"
            }.sorted().joinToString("\n")
            if (fullSnapshot || repoFingerprint != getKv(KV_EXTENSION_REPOS)) {
                extensionRepoOps = allRepos
                putKv(KV_EXTENSION_REPOS, repoFingerprint, nowMs)
            }
        }

        // 6. Saved Searches & Feeds (baseline-diffed)
        var savedSearchOps: List<DriveSavedSearchOp> = emptyList()
        var feedOps: List<DriveFeedOp> = emptyList()
        if (settings.savedSearchesFeeds) {
            val mangaSaved = mainHandler.awaitList { saved_searchQueries.selectAll() }
            val mangaSavedById = mangaSaved.associateBy { it._id }
            val animeSaved = animeHandler.awaitList { anime_saved_searchQueries.selectAll() }
            val animeSavedById = animeSaved.associateBy { it._id }

            val allSaved = mangaSaved.map {
                DriveSavedSearchOp("manga", it.source, it.name, it.query, it.filters_json, updatedAt = nowMs)
            } + animeSaved.map {
                DriveSavedSearchOp("anime", it.source, it.name, it.query, it.filters_json, updatedAt = nowMs)
            }
            val savedFp = allSaved.map { "${it.domain}|${it.source}|${it.name}|${it.query}|${it.filtersJson}" }
                .sorted().joinToString("\n")
            if (fullSnapshot || savedFp != getKv(KV_SAVED_SEARCHES)) {
                savedSearchOps = allSaved
                putKv(KV_SAVED_SEARCHES, savedFp, nowMs)
            }

            val allFeeds = mainHandler.awaitList { feed_saved_searchQueries.selectAll() }.map {
                DriveFeedOp(
                    domain = "manga",
                    source = it.source,
                    savedSearchName = it.saved_search?.let { sid -> mangaSavedById[sid]?.name },
                    global = it.global,
                    feedOrder = it.feed_order,
                    updatedAt = nowMs,
                )
            } + animeHandler.awaitList { anime_feed_saved_searchQueries.selectAll() }.map {
                DriveFeedOp(
                    domain = "anime",
                    source = it.source,
                    savedSearchName = it.saved_search?.let { sid -> animeSavedById[sid]?.name },
                    global = it.global,
                    feedOrder = it.feed_order,
                    updatedAt = nowMs,
                )
            }
            val feedFp = allFeeds.map { "${it.domain}|${it.source}|${it.savedSearchName}|${it.global}|${it.feedOrder}" }
                .sorted().joinToString("\n")
            if (fullSnapshot || feedFp != getKv(KV_FEEDS)) {
                feedOps = allFeeds
                putKv(KV_FEEDS, feedFp, nowMs)
            }
        }

        // 7. Search History (baseline-diffed)
        var searchHistoryOps: List<DriveSearchHistoryOp> = emptyList()
        if (settings.history) {
            val allHistory = mainHandler.awaitList { search_historyQueries.selectAll() }.map {
                DriveSearchHistoryOp(it.scope, it.query, it.last_searched_at)
            }
            val historyFp = allHistory.map { "${it.scope}|${it.query}|${it.lastSearchedAt}" }
                .sorted().joinToString("\n")
            if (fullSnapshot || historyFp != getKv(KV_SEARCH_HISTORY)) {
                searchHistoryOps = allHistory
                putKv(KV_SEARCH_HISTORY, historyFp, nowMs)
            }
        }

        // 8. Custom MPV Player Buttons (baseline-diffed)
        var customButtonOps: List<DriveCustomButtonOp> = emptyList()
        if (settings.appSettings) {
            val allButtons = animeHandler.awaitList { custom_buttonsQueries.findAll() }.map {
                DriveCustomButtonOp(
                    name = it.name,
                    isFavorite = it.isFavorite,
                    sortIndex = it.sortIndex,
                    content = it.content,
                    longPressContent = it.longPressContent,
                    onStartup = it.onStartup,
                    updatedAt = nowMs,
                )
            }
            val buttonsFp = allButtons.map {
                "${it.name}|${it.isFavorite}|${it.sortIndex}|${it.content}|${it.longPressContent}|${it.onStartup}"
            }.sorted().joinToString("\n")
            if (fullSnapshot || buttonsFp != getKv(KV_CUSTOM_BUTTONS)) {
                customButtonOps = allButtons
                putKv(KV_CUSTOM_BUTTONS, buttonsFp, nowMs)
            }
        }

        // 9. Chimahon Stats (MangaStats, AnkiStats, AnimeStats — baseline-diffed + cross-device remapped)
        var mangaStatOps: List<DriveMangaStatOp> = emptyList()
        var ankiStatOps: List<DriveAnkiStatOp> = emptyList()
        var animeStatOps: List<DriveAnimeStatOp> = emptyList()
        if (settings.appSettings) {
            val loadedMangaStats = MangaStatsStorage.loadAll(context).map { s ->
                val pair = if (s.mangaId > 0L) resolveMangaKey(s.mangaId) else null
                DriveMangaStatOp(s.dateKey, s.charactersRead, s.readingTime, s.mangaId, pair?.first, pair?.second)
            }
            val msFp = loadedMangaStats.map { "${it.dateKey}|${it.mangaId}|${it.charactersRead}|${it.readingTime}" }
                .sorted().joinToString("\n")
            if (fullSnapshot || msFp != getKv(KV_MANGA_STATS)) {
                mangaStatOps = loadedMangaStats
                putKv(KV_MANGA_STATS, msFp, nowMs)
            }

            val loadedAnkiStats = AnkiStatsStorage.loadAll(context).map { s ->
                val numericId = s.titleId?.toLongOrNull()
                val mangaPair = if (numericId != null && s.mangaCards > 0) resolveMangaKey(numericId) else null
                val animePair = if (numericId != null && mangaPair == null && s.animeCards > 0) resolveAnimeKey(numericId) else null
                val domain = when {
                    mangaPair != null -> "manga"
                    animePair != null -> "anime"
                    else -> null
                }
                val pair = mangaPair ?: animePair
                DriveAnkiStatOp(
                    dateKey = s.dateKey,
                    mangaCards = s.mangaCards,
                    novelCards = s.novelCards,
                    animeCards = s.animeCards,
                    profileId = s.profileId,
                    titleId = s.titleId,
                    titleSource = pair?.first,
                    titleUrl = pair?.second,
                    titleDomain = domain,
                )
            }
            val asFp = loadedAnkiStats.map {
                "${it.dateKey}|${it.profileId}|${it.titleId}|${it.mangaCards}|${it.novelCards}|${it.animeCards}"
            }.sorted().joinToString("\n")
            if (fullSnapshot || asFp != getKv(KV_ANKI_STATS)) {
                ankiStatOps = loadedAnkiStats
                putKv(KV_ANKI_STATS, asFp, nowMs)
            }

            val loadedAnimeStats = AnimeStatsStorage.loadAll(context).map { s ->
                val pair = if (s.animeId > 0L) resolveAnimeKey(s.animeId) else null
                DriveAnimeStatOp(s.dateKey, s.watchTime, s.animeId, pair?.first, pair?.second)
            }
            val anFp = loadedAnimeStats.map { "${it.dateKey}|${it.animeId}|${it.watchTime}" }
                .sorted().joinToString("\n")
            if (fullSnapshot || anFp != getKv(KV_ANIME_STATS)) {
                animeStatOps = loadedAnimeStats
                putKv(KV_ANIME_STATS, anFp, nowMs)
            }
        }


        // 8. Merged Manga (`merged`), SY CustomMangaInfo (`edits.json`), SY FlatMetadata (`search_*`), and Novel History
        val mergedMangaOps = mutableListOf<DriveMergedEntryOp>()
        val flatMetadataOps = mutableListOf<DriveFlatMetadataOp>()
        val novelHistoryOps = mutableListOf<DriveHistoryOp>()

        mainHandler.await {
            if (settings.libraryEntries) {
                val mergeIds = if (fullSnapshot) {
                    mergedQueries.selectAll().executeAsList().map { it.merge_id }.distinct()
                } else {
                    dirtyMergedMangaIds.toList()
                }
                mergeIds.forEach { mergeId ->
                    val parent = mangasQueries.getMangaById(mergeId).executeAsOneOrNull() ?: return@forEach
                    val rows = mergedQueries.selectByMergeId(mergeId).executeAsList()
                    val ts = drive_syncQueries.getEntityTimestamp("manga", mergeId, "merged").executeAsOneOrNull() ?: nowMs
                    if (rows.isEmpty()) {
                        mergedMangaOps.add(
                            DriveMergedEntryOp(
                                mergeSource = parent.source,
                                mergeUrl = parent.url,
                                references = emptyList(),
                                updatedAt = ts,
                                deleted = true,
                            ),
                        )
                    } else {
                        mergedMangaOps.add(
                            DriveMergedEntryOp(
                                mergeSource = parent.source,
                                mergeUrl = parent.url,
                                references = rows.map { r ->
                                    DriveMergedReference(
                                        isInfo = r.info_manga,
                                        getUpdates = r.get_chapter_updates,
                                        sortMode = r.chapter_sort_mode.toInt(),
                                        priority = r.chapter_priority.toInt(),
                                        download = r.download_chapters,
                                        entrySource = r.manga_source,
                                        entryUrl = r.manga_url,
                                    )
                                },
                                updatedAt = ts,
                                deleted = false,
                            ),
                        )
                    }
                }

                val metaIds = if (fullSnapshot) {
                    search_metadataQueries.selectAll().executeAsList().map { it.manga_id }.distinct()
                } else {
                    dirtyFlatMetadataMangaIds.toList()
                }
                metaIds.forEach { mangaId ->
                    val manga = mangasQueries.getMangaById(mangaId).executeAsOneOrNull() ?: return@forEach
                    val meta = search_metadataQueries.selectByMangaId(mangaId).executeAsOneOrNull()
                    val ts = drive_syncQueries.getEntityTimestamp("manga", mangaId, "flat_metadata").executeAsOneOrNull() ?: nowMs
                    if (meta == null) {
                        flatMetadataOps.add(
                            DriveFlatMetadataOp(
                                mangaSource = manga.source,
                                mangaUrl = manga.url,
                                updatedAt = ts,
                                deleted = true,
                            ),
                        )
                    } else {
                        val tags = search_tagsQueries.selectByMangaId(mangaId).executeAsList().map { t ->
                            DriveSearchTag(namespace = t.namespace, name = t.name, type = t.type.toInt())
                        }
                        val titles = search_titlesQueries.selectByMangaId(mangaId).executeAsList().map { t ->
                            DriveSearchTitle(title = t.title, type = t.type.toInt())
                        }
                        flatMetadataOps.add(
                            DriveFlatMetadataOp(
                                mangaSource = manga.source,
                                mangaUrl = manga.url,
                                uploader = meta.uploader,
                                extra = meta.extra,
                                indexedExtra = meta.indexed_extra,
                                extraVersion = meta.extra_version.toInt(),
                                tags = tags,
                                titles = titles,
                                updatedAt = ts,
                                deleted = false,
                            ),
                        )
                    }
                }
            }

            if (settings.novels && settings.history) {
                val chapterIds = if (fullSnapshot) {
                    novel_historyQueries.getAllNovelHistory().executeAsList().map { it.novel_chapter_id }.distinct()
                } else {
                    dirtyNovelHistoryChapterIds.toList()
                }
                chapterIds.forEach { chapterId ->
                    val hist = novel_historyQueries.getNovelHistoryByChapterId(chapterId).executeAsOneOrNull() ?: return@forEach
                    val ch = novel_chaptersQueries.getChapterById(chapterId).executeAsOneOrNull() ?: return@forEach
                    val novel = novelsQueries.getNovelById(ch.novel_id).executeAsOneOrNull() ?: return@forEach
                    if (hist.last_read > 0L || hist.time_read > 0L) {
                        novelHistoryOps.add(
                            DriveHistoryOp(
                                parentSource = novel.source,
                                parentUrl = novel.url,
                                itemUrl = ch.url,
                                lastRead = hist.last_read,
                                timeRead = hist.time_read,
                            ),
                        )
                    }
                }
            }
        }

        // 9. SY CustomMangaInfo (`edits.json`, baseline-diffed by `(source, url)`)
        val customMangaInfoOps = mutableListOf<DriveCustomMangaInfoOp>()
        if (settings.customInfo) {
            val currentMap = mutableMapOf<String, DriveCustomMangaInfoOp>()
            val allMangas = mainHandler.awaitList { mangasQueries.getFavorites() }
            allMangas.forEach { m ->
                val info = customMangaRepository.get(m._id) ?: return@forEach
                val key = "${m.source}|${m.url}"
                currentMap[key] = DriveCustomMangaInfoOp(
                    mangaSource = m.source,
                    mangaUrl = m.url,
                    title = info.title,
                    author = info.author,
                    artist = info.artist,
                    thumbnailUrl = info.thumbnailUrl,
                    description = info.description,
                    genre = info.genre,
                    status = info.status,
                    updatedAt = nowMs,
                    deleted = false,
                )
            }
            val prevMap = decodeStringMap(getKv(KV_CUSTOM_MANGA_INFO))
            val curEncoded = currentMap.mapValues { (_, v) ->
                json.encodeToString(DriveCustomMangaInfoOp.serializer(), v.copy(updatedAt = 0L))
            }
            if (fullSnapshot) {
                customMangaInfoOps.addAll(currentMap.values)
            } else {
                curEncoded.forEach { (k, enc) ->
                    if (prevMap[k] != enc) {
                        currentMap[k]?.let { customMangaInfoOps.add(it) }
                    }
                }
                prevMap.keys.filter { it !in curEncoded }.forEach { removedKey ->
                    val sep = removedKey.indexOf('|')
                    if (sep > 0) {
                        val srcId = removedKey.substring(0, sep).toLongOrNull()
                        val url = removedKey.substring(sep + 1)
                        if (srcId != null) {
                            customMangaInfoOps.add(
                                DriveCustomMangaInfoOp(
                                    mangaSource = srcId,
                                    mangaUrl = url,
                                    updatedAt = nowMs,
                                    deleted = true,
                                ),
                            )
                        }
                    }
                }
            }
            if (curEncoded != prevMap) {
                putKv(KV_CUSTOM_MANGA_INFO, json.encodeToString(curEncoded), nowMs)
            }
        }

        // 10. Merged Anime (`merged_anime`)
        val mergedAnimeOps = mutableListOf<DriveMergedEntryOp>()
        if (settings.animeEntries) {
            animeHandler.await {
                val mergeIds = if (fullSnapshot) {
                    anime_drive_syncQueries.selectAllMergedAnime().executeAsList().map { it.merge_id }.distinct()
                } else {
                    dirtyMergedAnimeIds.toList()
                }
                mergeIds.forEach { mergeId ->
                    val parent = animesQueries.getAnimeById(mergeId).executeAsOneOrNull() ?: return@forEach
                    val rows = merged_animeQueries.selectByMergeId(mergeId).executeAsList()
                    val ts = anime_drive_syncQueries.getAnimeEntityTimestamp("anime", mergeId, "merged").executeAsOneOrNull() ?: nowMs
                    if (rows.isEmpty()) {
                        mergedAnimeOps.add(
                            DriveMergedEntryOp(
                                mergeSource = parent.source,
                                mergeUrl = parent.url,
                                references = emptyList(),
                                updatedAt = ts,
                                deleted = true,
                            ),
                        )
                    } else {
                        mergedAnimeOps.add(
                            DriveMergedEntryOp(
                                mergeSource = parent.source,
                                mergeUrl = parent.url,
                                references = rows.map { r ->
                                    DriveMergedReference(
                                        isInfo = r.info_anime,
                                        getUpdates = r.get_episode_updates,
                                        sortMode = r.episode_sort_mode.toInt(),
                                        priority = r.episode_priority.toInt(),
                                        download = r.download_episodes,
                                        entrySource = r.anime_source,
                                        entryUrl = r.anime_url,
                                    )
                                },
                                updatedAt = ts,
                                deleted = false,
                            ),
                        )
                    }
                }
            }
        }

        return AuxiliaryExport(
            mangaTracks = mangaTracks,
            mangaExcludedScanlators = mangaExcluded,
            animeTracks = animeTracks,
            animeExcludedScanlators = animeExcluded,
            mangaStats = mangaStatOps,
            ankiStats = ankiStatOps,
            animeStats = animeStatOps,
            ankiProfiles = ankiProfilesOp,
            profileOverrides = profileOverrideOps,
            appPreferences = appPrefOps,
            sourcePreferences = sourcePrefOps,
            extensionStores = extensionStoreOps,
            extensionRepos = extensionRepoOps,
            savedSearches = savedSearchOps,
            feeds = feedOps,
            searchHistory = searchHistoryOps,
            customButtons = customButtonOps,
            mergedMangas = mergedMangaOps,
            customMangaInfos = customMangaInfoOps,
            flatMetadatas = flatMetadataOps,
            mergedAnimes = mergedAnimeOps,
            novelHistory = novelHistoryOps,
        )
    }

    suspend fun applyAuxiliary(
        packets: List<DriveDeltaPacket>,
        settings: SyncSettings,
        nowMs: Long,
    ) {
        // 1. Main DB auxiliary tables (tracks, excluded scanlators, extension stores, novel repos, saved searches, feeds, search history)
        mainHandler.await(inTransaction = true) {
            drive_syncQueries.setApplyingRemote(1L)
            try {
                packets.forEach { packet ->
                    if (settings.tracking) {
                        packet.mangaTracks.forEach { t ->
                            val manga = mangasQueries.getMangaByUrlAndSource(t.parentUrl, t.parentSource)
                                .executeAsOneOrNull() ?: return@forEach
                            if (t.deleted) {
                                manga_syncQueries.delete(manga._id, t.syncId)
                            } else {
                                val existing = manga_syncQueries.getTracksByMangaId(manga._id)
                                    .executeAsList().firstOrNull { it.sync_id == t.syncId }
                                val mergedProgress = max(existing?.last_chapter_read ?: 0.0, t.lastProgress)
                                manga_syncQueries.insert(
                                    mangaId = manga._id,
                                    syncId = t.syncId,
                                    remoteId = t.remoteId,
                                    libraryId = t.libraryId,
                                    title = t.title,
                                    lastChapterRead = mergedProgress,
                                    totalChapters = max(existing?.total_chapters ?: 0L, t.totalItems),
                                    status = t.status,
                                    score = t.score,
                                    remoteUrl = t.remoteUrl,
                                    startDate = t.startDate,
                                    finishDate = t.finishDate,
                                    private = t.privateTrack,
                                )
                            }
                        }
                    }

                    if (settings.libraryEntries) {
                        packet.mangaExcludedScanlators.forEach { ex ->
                            val manga = mangasQueries.getMangaByUrlAndSource(ex.url, ex.source)
                                .executeAsOneOrNull() ?: return@forEach
                            val localTs = drive_syncQueries.getEntityTimestamp("manga", manga._id, "excluded_scanlators")
                                .executeAsOneOrNull() ?: 0L
                            if (ex.updatedAt >= localTs) {
                                val current = excluded_scanlatorsQueries.getExcludedScanlatorsByMangaId(manga._id)
                                    .executeAsList()
                                val toRemove = current.filter { it !in ex.scanlators }
                                if (toRemove.isNotEmpty()) {
                                    excluded_scanlatorsQueries.remove(manga._id, toRemove)
                                }
                                ex.scanlators.filter { it !in current }.forEach { s ->
                                    excluded_scanlatorsQueries.insert(manga._id, s)
                                }
                                drive_syncQueries.upsertEntityTimestamp("manga", manga._id, "excluded_scanlators", ex.updatedAt)
                            }
                        }
                    }

                    if (settings.extensionStores) {
                        packet.extensionStores.forEach { st ->
                            if (st.deleted) {
                                extension_storeQueries.delete(st.indexUrl)
                            } else {
                                extension_storeQueries.upsert(
                                    indexUrl = st.indexUrl,
                                    name = st.name,
                                    badgeLabel = st.badgeLabel,
                                    signingKey = st.signingKey,
                                    contactWebsite = st.contactWebsite,
                                    contactDiscord = st.contactDiscord,
                                    isLegacy = st.isLegacy,
                                    extensionListUrl = st.extensionListUrl,
                                )
                            }
                        }
                        packet.extensionRepos.filter { it.domain == "novel" }.forEach { repo ->
                            if (repo.deleted) {
                                novel_extension_reposQueries.delete(repo.baseUrl)
                            } else {
                                runCatching {
                                    novel_extension_reposQueries.upsert(
                                        base_url = repo.baseUrl,
                                        name = repo.name,
                                        short_name = repo.shortName,
                                        website = repo.website,
                                        fingerprint = repo.signingKeyFingerprint,
                                    )
                                }
                            }
                        }
                    }

                    if (settings.savedSearchesFeeds) {
                        val existingSaved = saved_searchQueries.selectAll().executeAsList().toMutableList()
                        packet.savedSearches.filter { it.domain == "manga" }.forEach { ss ->
                            val match = existingSaved.firstOrNull { it.source == ss.source && it.name == ss.name }
                            if (ss.deleted) {
                                if (match != null) {
                                    saved_searchQueries.deleteById(match._id)
                                    existingSaved.remove(match)
                                }
                            } else if (match == null) {
                                saved_searchQueries.insert(ss.source, ss.name, ss.query, ss.filtersJson)
                                existingSaved.clear()
                                existingSaved.addAll(saved_searchQueries.selectAll().executeAsList())
                            }
                        }
                        val existingFeeds = feed_saved_searchQueries.selectAll().executeAsList()
                        packet.feeds.filter { it.domain == "manga" }.forEach { f ->
                            val savedId = f.savedSearchName?.let { name ->
                                existingSaved.firstOrNull { it.source == f.source && it.name == name }?._id
                            }
                            val already = existingFeeds.any {
                                it.source == f.source && it.saved_search == savedId && it.global == f.global
                            }
                            if (!f.deleted && !already) {
                                feed_saved_searchQueries.insert(f.source, savedId, f.global)
                            }
                        }
                    }

                    if (settings.history) {
                        packet.searchHistory.forEach { sh ->
                            search_historyQueries.upsertQuery(sh.scope, sh.query, sh.lastSearchedAt)
                        }
                    }

                    if (settings.libraryEntries) {
                        packet.mergedMangas.forEach { mm ->
                            val parent = mangasQueries.getMangaByUrlAndSource(mm.mergeUrl, mm.mergeSource)
                                .executeAsOneOrNull() ?: return@forEach
                            val localTs = drive_syncQueries.getEntityTimestamp("manga", parent._id, "merged")
                                .executeAsOneOrNull() ?: 0L
                            if (mm.updatedAt >= localTs) {
                                mergedQueries.deleteByMergeId(parent._id)
                                if (!mm.deleted) {
                                    mm.references.forEach { ref ->
                                        val child = mangasQueries.getMangaByUrlAndSource(ref.entryUrl, ref.entrySource)
                                            .executeAsOneOrNull()
                                        mergedQueries.insert(
                                            infoManga = ref.isInfo,
                                            getChapterUpdates = ref.getUpdates,
                                            chapterSortMode = ref.sortMode.toLong(),
                                            chapterPriority = ref.priority.toLong(),
                                            downloadChapters = ref.download,
                                            mergeId = parent._id,
                                            mergeUrl = mm.mergeUrl,
                                            mangaId = child?._id,
                                            mangaUrl = ref.entryUrl,
                                            mangaSource = ref.entrySource,
                                        )
                                    }
                                }
                                drive_syncQueries.upsertEntityTimestamp("manga", parent._id, "merged", mm.updatedAt)
                            }
                        }

                        packet.flatMetadatas.forEach { fm ->
                            val manga = mangasQueries.getMangaByUrlAndSource(fm.mangaUrl, fm.mangaSource)
                                .executeAsOneOrNull() ?: return@forEach
                            val localTs = drive_syncQueries.getEntityTimestamp("manga", manga._id, "flat_metadata")
                                .executeAsOneOrNull() ?: 0L
                            if (fm.updatedAt >= localTs) {
                                if (fm.deleted) {
                                    search_tagsQueries.deleteByManga(manga._id)
                                    search_titlesQueries.deleteByManga(manga._id)
                                    drive_syncQueries.deleteSearchMetadataByMangaId(manga._id)
                                } else {
                                    search_metadataQueries.upsert(
                                        mangaId = manga._id,
                                        uploader = fm.uploader,
                                        extra = fm.extra,
                                        indexedExtra = fm.indexedExtra,
                                        extraVersion = fm.extraVersion.toLong(),
                                    )
                                    search_tagsQueries.deleteByManga(manga._id)
                                    fm.tags.forEach { tag ->
                                        search_tagsQueries.insert(manga._id, tag.namespace, tag.name, tag.type.toLong())
                                    }
                                    search_titlesQueries.deleteByManga(manga._id)
                                    fm.titles.forEach { title ->
                                        search_titlesQueries.insert(manga._id, title.title, title.type.toLong())
                                    }
                                }
                                drive_syncQueries.upsertEntityTimestamp("manga", manga._id, "flat_metadata", fm.updatedAt)
                            }
                        }
                    }

                    if (settings.customInfo) {
                        packet.customMangaInfos.forEach { ci ->
                            val manga = mangasQueries.getMangaByUrlAndSource(ci.mangaUrl, ci.mangaSource)
                                .executeAsOneOrNull() ?: return@forEach
                            if (ci.deleted) {
                                customMangaRepository.set(CustomMangaInfo(id = manga._id, title = null))
                            } else {
                                customMangaRepository.set(
                                    CustomMangaInfo(
                                        id = manga._id,
                                        title = ci.title,
                                        author = ci.author,
                                        artist = ci.artist,
                                        thumbnailUrl = ci.thumbnailUrl,
                                        description = ci.description,
                                        genre = ci.genre,
                                        status = ci.status,
                                    ),
                                )
                            }
                        }
                    }

                    if (settings.novels && settings.history) {
                        packet.novelHistory.forEach { nh ->
                            val novel = novelsQueries.getNovelByUrlAndSource(nh.parentUrl, nh.parentSource)
                                .executeAsOneOrNull() ?: return@forEach
                            val chapter = novel_chaptersQueries.getChapterByUrlAndNovelId(nh.itemUrl, novel._id)
                                .executeAsOneOrNull() ?: return@forEach
                            val existing = novel_historyQueries.getNovelHistoryByChapterId(chapter._id)
                                .executeAsOneOrNull()
                            val mergedLastRead = max(existing?.last_read ?: 0L, nh.lastRead)
                            val mergedTimeRead = max(existing?.time_read ?: 0L, nh.timeRead)
                            if (mergedLastRead > 0L || mergedTimeRead > 0L) {
                                drive_syncQueries.upsertNovelHistoryExact(chapter._id, mergedLastRead, mergedTimeRead)
                            }
                        }
                    }
                }
            } finally {
                drive_syncQueries.setApplyingRemote(0L)
            }
        }

        // 2. Anime DB auxiliary tables (tracks, excluded scanlators, anime repos, saved searches, feeds, custom buttons)
        animeHandler.await(inTransaction = true) {
            anime_drive_syncQueries.setAnimeApplyingRemote(1L)
            try {
                packets.forEach { packet ->
                    if (settings.tracking) {
                        packet.animeTracks.forEach { t ->
                            val anime = animesQueries.getAnimeByUrlAndSource(t.parentUrl, t.parentSource)
                                .executeAsOneOrNull() ?: return@forEach
                            if (t.deleted) {
                                anime_syncQueries.delete(anime._id, t.syncId)
                            } else {
                                val existing = anime_syncQueries.getTracksByAnimeId(anime._id)
                                    .executeAsList().firstOrNull { it.sync_id == t.syncId }
                                val mergedProgress = max(existing?.last_episode_seen ?: 0.0, t.lastProgress)
                                anime_syncQueries.insert(
                                    animeId = anime._id,
                                    syncId = t.syncId,
                                    remoteId = t.remoteId,
                                    libraryId = t.libraryId,
                                    title = t.title,
                                    lastEpisodeSeen = mergedProgress,
                                    totalEpisodes = max(existing?.total_episodes ?: 0L, t.totalItems),
                                    status = t.status,
                                    score = t.score,
                                    remoteUrl = t.remoteUrl,
                                    startDate = t.startDate,
                                    finishDate = t.finishDate,
                                    private = t.privateTrack,
                                )
                            }
                        }
                    }

                    if (settings.animeEntries) {
                        packet.animeExcludedScanlators.forEach { ex ->
                            val anime = animesQueries.getAnimeByUrlAndSource(ex.url, ex.source)
                                .executeAsOneOrNull() ?: return@forEach
                            val localTs = anime_drive_syncQueries.getAnimeEntityTimestamp("anime", anime._id, "excluded_scanlators")
                                .executeAsOneOrNull() ?: 0L
                            if (ex.updatedAt >= localTs) {
                                val current = excluded_anime_scanlatorsQueries.getExcludedScanlatorsByAnimeId(anime._id)
                                    .executeAsList()
                                val toRemove = current.filter { it !in ex.scanlators }
                                if (toRemove.isNotEmpty()) {
                                    excluded_anime_scanlatorsQueries.remove(anime._id, toRemove)
                                }
                                ex.scanlators.filter { it !in current }.forEach { s ->
                                    excluded_anime_scanlatorsQueries.insert(anime._id, s)
                                }
                                anime_drive_syncQueries.upsertAnimeEntityTimestamp("anime", anime._id, "excluded_scanlators", ex.updatedAt)
                            }
                        }
                    }

                    if (settings.extensionStores) {
                        packet.extensionRepos.filter { it.domain == "anime" }.forEach { repo ->
                            if (repo.deleted) {
                                extension_reposQueries.delete(repo.baseUrl)
                            } else {
                                runCatching {
                                    extension_reposQueries.upsert(
                                        base_url = repo.baseUrl,
                                        name = repo.name,
                                        short_name = repo.shortName,
                                        website = repo.website,
                                        fingerprint = repo.signingKeyFingerprint,
                                    )
                                }
                            }
                        }
                    }

                    if (settings.savedSearchesFeeds) {
                        val existingSaved = anime_saved_searchQueries.selectAll().executeAsList().toMutableList()
                        packet.savedSearches.filter { it.domain == "anime" }.forEach { ss ->
                            val match = existingSaved.firstOrNull { it.source == ss.source && it.name == ss.name }
                            if (ss.deleted) {
                                if (match != null) {
                                    anime_saved_searchQueries.deleteById(match._id)
                                    existingSaved.remove(match)
                                }
                            } else if (match == null) {
                                anime_saved_searchQueries.insert(ss.source, ss.name, ss.query, ss.filtersJson)
                                existingSaved.clear()
                                existingSaved.addAll(anime_saved_searchQueries.selectAll().executeAsList())
                            }
                        }
                        val existingFeeds = anime_feed_saved_searchQueries.selectAll().executeAsList()
                        packet.feeds.filter { it.domain == "anime" }.forEach { f ->
                            val savedId = f.savedSearchName?.let { name ->
                                existingSaved.firstOrNull { it.source == f.source && it.name == name }?._id
                            }
                            val already = existingFeeds.any {
                                it.source == f.source && it.saved_search == savedId && it.global == f.global
                            }
                            if (!f.deleted && !already) {
                                anime_feed_saved_searchQueries.insert(f.source, savedId, f.global)
                            }
                        }
                    }

                    if (settings.appSettings) {
                        val existingButtons = custom_buttonsQueries.findAll().executeAsList().associateBy { it.name }
                        packet.customButtons.forEach { btn ->
                            val match = existingButtons[btn.name]
                            if (btn.deleted) {
                                if (match != null) custom_buttonsQueries.delete(match._id)
                            } else if (match == null) {
                                custom_buttonsQueries.insert(
                                    name = btn.name,
                                    isFavorite = btn.isFavorite,
                                    sortIndex = btn.sortIndex,
                                    content = btn.content,
                                    longPressContent = btn.longPressContent,
                                    onStartup = btn.onStartup,
                                )
                            } else {
                                custom_buttonsQueries.update(
                                    name = btn.name,
                                    isFavorite = btn.isFavorite,
                                    sortIndex = btn.sortIndex,
                                    content = btn.content,
                                    longPressContent = btn.longPressContent,
                                    onStartup = btn.onStartup,
                                    customButtonId = match._id,
                                )
                            }
                        }
                    }
                    if (settings.animeEntries) {
                        packet.mergedAnimes.forEach { ma ->
                            val parent = animesQueries.getAnimeByUrlAndSource(ma.mergeUrl, ma.mergeSource)
                                .executeAsOneOrNull() ?: return@forEach
                            val localTs = anime_drive_syncQueries.getAnimeEntityTimestamp("anime", parent._id, "merged")
                                .executeAsOneOrNull() ?: 0L
                            if (ma.updatedAt >= localTs) {
                                merged_animeQueries.deleteByMergeId(parent._id)
                                if (!ma.deleted) {
                                    ma.references.forEach { ref ->
                                        val child = animesQueries.getAnimeByUrlAndSource(ref.entryUrl, ref.entrySource)
                                            .executeAsOneOrNull()
                                        merged_animeQueries.insert(
                                            infoAnime = ref.isInfo,
                                            getEpisodeUpdates = ref.getUpdates,
                                            episodeSortMode = ref.sortMode.toLong(),
                                            episodePriority = ref.priority.toLong(),
                                            downloadEpisodes = ref.download,
                                            mergeId = parent._id,
                                            mergeUrl = ma.mergeUrl,
                                            animeId = child?._id,
                                            animeUrl = ref.entryUrl,
                                            animeSource = ref.entrySource,
                                        )
                                    }
                                }
                                anime_drive_syncQueries.upsertAnimeEntityTimestamp("anime", parent._id, "merged", ma.updatedAt)
                            }
                        }
                    }
                }
            } finally {
                anime_drive_syncQueries.setAnimeApplyingRemote(0L)
            }
        }

        // 3. Anki Profiles + Profile Overrides + App & Source Preferences
        if (settings.appSettings) {
            var profilesBaseline = getKv(KV_ANKI_PROFILES)
            packets.mapNotNull { it.ankiProfiles }.forEach { op ->
                profilesBaseline = DriveSyncPreferencesAndProfiles.applyAnkiProfiles(
                    op = op,
                    preferenceStore = preferenceStore,
                    baselineRaw = profilesBaseline,
                )
            }
            if (profilesBaseline != null) putKv(KV_ANKI_PROFILES, profilesBaseline, nowMs)

            val allOverrideOps = packets.flatMap { it.profileOverrides }
            if (allOverrideOps.isNotEmpty()) {
                val mangaLocalIds = mutableMapOf<Pair<Long, String>, Long>()
                val animeLocalIds = mutableMapOf<Pair<Long, String>, Long>()
                mainHandler.await {
                    allOverrideOps.filter { it.kind == "manga" }.forEach { op ->
                        mangasQueries.getMangaByUrlAndSource(op.url, op.source).executeAsOneOrNull()?.let {
                            mangaLocalIds[op.source to op.url] = it._id
                        }
                    }
                }
                animeHandler.await {
                    allOverrideOps.filter { it.kind == "anime" }.forEach { op ->
                        animesQueries.getAnimeByUrlAndSource(op.url, op.source).executeAsOneOrNull()?.let {
                            animeLocalIds[op.source to op.url] = it._id
                        }
                    }
                }
                val nextOverridesBaseline = DriveSyncPreferencesAndProfiles.applyProfileOverrides(
                    ops = allOverrideOps,
                    preferenceStore = preferenceStore,
                    baselineRaw = getKv(KV_PROFILE_OVERRIDES),
                    resolveMangaLocalId = { s, u -> mangaLocalIds[s to u] },
                    resolveAnimeLocalId = { s, u -> animeLocalIds[s to u] },
                )
                putKv(KV_PROFILE_OVERRIDES, nextOverridesBaseline, nowMs)
            }

            val allAppPrefs = packets.flatMap { it.appPreferences }
            if (allAppPrefs.isNotEmpty()) {
                val categoryMaps = loadCategorySyncMaps()
                val nextPrefBaseline = DriveSyncPreferencesAndProfiles.applyPreferences(
                    ops = allAppPrefs,
                    preferenceStore = preferenceStore,
                    baselineRaw = getKv(KV_APP_PREFS),
                    allowKey = { DriveSyncPreferencesAndProfiles.isSyncableAppPref(it, settings.privateSettings) },
                    categoryMaps = categoryMaps,
                )
                putKv(KV_APP_PREFS, nextPrefBaseline, nowMs)
            }
        }

        if (settings.sourceSettings) {
            val allSourcePrefs = packets.flatMap { it.sourcePreferences }
            if (allSourcePrefs.isNotEmpty()) {
                val baselineMap = decodeStringMap(getKv(KV_SOURCE_PREFS)).toMutableMap()
                allSourcePrefs.forEach { sp ->
                    val srcStore = AndroidPreferenceStore(context, sourcePreferences(sp.sourceKey))
                    val nextRaw = DriveSyncPreferencesAndProfiles.applyPreferences(
                        ops = sp.prefs,
                        preferenceStore = srcStore,
                        baselineRaw = baselineMap[sp.sourceKey],
                        allowKey = { DriveSyncPreferencesAndProfiles.isSyncableSourcePref(it, settings.privateSettings) },
                    )
                    baselineMap[sp.sourceKey] = nextRaw
                }
                putKv(KV_SOURCE_PREFS, json.encodeToString(baselineMap), nowMs)
            }
        }

        // 4. Chimahon Stats (with cross-device (source, url) -> local _id remapping)
        if (settings.appSettings) {
            val rawMangaStats = packets.flatMap { it.mangaStats }
            if (rawMangaStats.isNotEmpty()) {
                val remapped = mutableListOf<MangaStats>()
                mainHandler.await {
                    rawMangaStats.forEach { s ->
                        val localId = if (s.mangaSource != null && !s.mangaUrl.isNullOrBlank()) {
                            mangasQueries.getMangaByUrlAndSource(s.mangaUrl, s.mangaSource)
                                .executeAsOneOrNull()?._id ?: s.mangaId
                        } else {
                            s.mangaId
                        }
                        remapped.add(MangaStats(s.dateKey, s.charactersRead, s.readingTime, localId))
                    }
                }
                MangaStatsStorage.merge(context, remapped)
            }

            val rawAnkiStats = packets.flatMap { it.ankiStats }
            if (rawAnkiStats.isNotEmpty()) {
                val remapped = mutableListOf<AnkiStats>()
                rawAnkiStats.forEach { s ->
                    val localTitleId = when {
                        s.titleDomain == "manga" && s.titleSource != null && !s.titleUrl.isNullOrBlank() -> {
                            var found: String? = null
                            mainHandler.await {
                                mangasQueries.getMangaByUrlAndSource(s.titleUrl, s.titleSource)
                                    .executeAsOneOrNull()?.let { found = it._id.toString() }
                            }
                            found ?: s.titleId
                        }
                        s.titleDomain == "anime" && s.titleSource != null && !s.titleUrl.isNullOrBlank() -> {
                            var found: String? = null
                            animeHandler.await {
                                animesQueries.getAnimeByUrlAndSource(s.titleUrl, s.titleSource)
                                    .executeAsOneOrNull()?.let { found = it._id.toString() }
                            }
                            found ?: s.titleId
                        }
                        else -> s.titleId
                    }
                    remapped.add(AnkiStats(s.dateKey, s.mangaCards, s.novelCards, s.animeCards, s.profileId, localTitleId))
                }
                AnkiStatsStorage.merge(context, remapped)
            }

            val rawAnimeStats = packets.flatMap { it.animeStats }
            if (rawAnimeStats.isNotEmpty()) {
                val remapped = mutableListOf<AnimeStats>()
                animeHandler.await {
                    rawAnimeStats.forEach { s ->
                        val localId = if (s.animeSource != null && !s.animeUrl.isNullOrBlank()) {
                            animesQueries.getAnimeByUrlAndSource(s.animeUrl, s.animeSource)
                                .executeAsOneOrNull()?._id ?: s.animeId
                        } else {
                            s.animeId
                        }
                        remapped.add(AnimeStats(s.dateKey, s.watchTime, localId))
                    }
                }
                AnimeStatsStorage.merge(context, remapped)
            }
        }
    }

    private suspend fun loadCategorySyncMaps(): DriveSyncPreferencesAndProfiles.CategorySyncMaps {
        val mangaIdToSync = mutableMapOf<Long, String>()
        val mangaSyncToId = mutableMapOf<String, Long>()
        val novelIdToSync = mutableMapOf<Long, String>()
        val novelSyncToId = mutableMapOf<String, Long>()
        val animeIdToSync = mutableMapOf<Long, String>()
        val animeSyncToId = mutableMapOf<String, Long>()

        mainHandler.await {
            drive_syncQueries.getCategorySyncByDomain("manga").executeAsList().forEach { row ->
                val catId = row.category_id
                if (row.deleted_at == null && catId != null) {
                    mangaIdToSync[catId] = row.sync_id
                    mangaSyncToId[row.sync_id] = catId
                }
            }
            drive_syncQueries.getCategorySyncByDomain("novel").executeAsList().forEach { row ->
                val catId = row.category_id
                if (row.deleted_at == null && catId != null) {
                    novelIdToSync[catId] = row.sync_id
                    novelSyncToId[row.sync_id] = catId
                }
            }
        }
        animeHandler.await {
            anime_drive_syncQueries.getAllAnimeCategorySync().executeAsList().forEach { row ->
                val catId = row.category_id
                if (row.deleted_at == null && catId != null) {
                    animeIdToSync[catId] = row.sync_id
                    animeSyncToId[row.sync_id] = catId
                }
            }
        }
        return DriveSyncPreferencesAndProfiles.CategorySyncMaps(
            mangaIdToSync = mangaIdToSync,
            mangaSyncToId = mangaSyncToId,
            animeIdToSync = animeIdToSync,
            animeSyncToId = animeSyncToId,
            novelIdToSync = novelIdToSync,
            novelSyncToId = novelSyncToId,
        )
    }

    private suspend fun getKv(key: String): String? {
        return mainHandler.awaitOneOrNull { drive_syncQueries.getSyncKv(key) }?.value_
    }

    private suspend fun putKv(key: String, value: String, nowMs: Long) {
        mainHandler.await(inTransaction = true) {
            drive_syncQueries.upsertSyncKv(key, value, nowMs)
        }
    }

    private fun decodeStringMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
    }

    companion object {
        private const val KV_ANKI_PROFILES = "anki_profiles"
        private const val KV_PROFILE_OVERRIDES = "profile_overrides"
        private const val KV_APP_PREFS = "app_prefs"
        private const val KV_SOURCE_PREFS = "source_prefs"
        private const val KV_EXTENSION_STORES = "extension_stores"
        private const val KV_EXTENSION_REPOS = "extension_repos"
        private const val KV_SAVED_SEARCHES = "saved_searches"
        private const val KV_FEEDS = "feeds"
        private const val KV_SEARCH_HISTORY = "search_history"
        private const val KV_CUSTOM_BUTTONS = "custom_buttons"
        private const val KV_MANGA_STATS = "manga_stats"
        private const val KV_ANKI_STATS = "anki_stats"
        private const val KV_ANIME_STATS = "anime_stats"
        private const val KV_CUSTOM_MANGA_INFO = "custom_manga_info"
    }
}
