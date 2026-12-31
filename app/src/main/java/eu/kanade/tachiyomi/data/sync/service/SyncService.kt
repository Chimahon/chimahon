package eu.kanade.tachiyomi.data.sync.service

import android.content.Context
import chimahon.novel.data.NovelCategory
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.util.lang.Hash
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupAnimeSource
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionRepos
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupNovel
import eu.kanade.tachiyomi.data.backup.models.BackupNovelCategory
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.BackupSourceNovel
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import logcat.logcat
import kotlin.math.max
import kotlin.math.min

@Serializable
data class SyncData(
    val deviceId: String = "",
    val backup: Backup? = null,
)

abstract class SyncService(
    val context: Context,
    val json: Json,
    val syncPreferences: SyncPreferences,
) {
    abstract suspend fun doSync(syncData: SyncData): Backup?

    /**
     * Merges the local and remote sync data into a single JSON string.
     *
     * @param localSyncData The SData containing the local sync data.
     * @param remoteSyncData The SData containing the remote sync data.
     * @return The JSON string containing the merged sync data.
     */
    protected fun mergeSyncData(localSyncData: SyncData, remoteSyncData: SyncData): SyncData {
        val mergedCategoriesList =
            mergeCategoriesLists(localSyncData.backup?.backupCategories, remoteSyncData.backup?.backupCategories)
        val mergedAnimeCategoriesList = mergeCategoriesLists(
            localSyncData.backup?.backupAnimeCategories,
            remoteSyncData.backup?.backupAnimeCategories,
        )

        val mergedMangaList = mergeMangaLists(
            localSyncData.backup?.backupManga,
            remoteSyncData.backup?.backupManga,
            localSyncData.backup?.backupCategories ?: emptyList(),
            remoteSyncData.backup?.backupCategories ?: emptyList(),
            mergedCategoriesList,
        )
        val mergedAnimeList = mergeAnimeLists(
            localSyncData.backup?.backupAnime,
            remoteSyncData.backup?.backupAnime,
            localSyncData.backup?.backupAnimeCategories ?: emptyList(),
            remoteSyncData.backup?.backupAnimeCategories ?: emptyList(),
            mergedAnimeCategoriesList,
        )

        val mergedSourcesList =
            mergeSourcesLists(localSyncData.backup?.backupSources, remoteSyncData.backup?.backupSources)
        val mergedAnimeSourcesList = mergeAnimeSourcesLists(
            localSyncData.backup?.backupAnimeSources,
            remoteSyncData.backup?.backupAnimeSources,
        )
        val mergedExtensionStoreList = mergeExtensionStoreLists(
            localSyncData.backup?.backupExtensionStores,
            remoteSyncData.backup?.backupExtensionStores,
        )
        val mergedAnimeExtensionRepoList = mergeExtensionRepoLists(
            localSyncData.backup?.backupAnimeExtensionRepo,
            remoteSyncData.backup?.backupAnimeExtensionRepo,
        )
        val mergedPreferencesList =
            mergePreferencesLists(localSyncData.backup?.backupPreferences, remoteSyncData.backup?.backupPreferences)
        val mergedSourcePreferencesList = mergeSourcePreferencesLists(
            localSyncData.backup?.backupSourcePreferences,
            remoteSyncData.backup?.backupSourcePreferences,
        )

        // SY -->
        val mergedSavedSearchesList = mergeSavedSearchesLists(
            localSyncData.backup?.backupSavedSearches,
            remoteSyncData.backup?.backupSavedSearches,
        )
        // SY <--

        // Chimahon -->
        val mergedNovelCategoriesList = mergeNovelCategoriesLists(
            localSyncData.backup?.backupNovelCategories,
            remoteSyncData.backup?.backupNovelCategories,
        )
        val mergedNovelsList = mergeNovelLists(
            localSyncData.backup?.backupNovels,
            remoteSyncData.backup?.backupNovels,
            localSyncData.backup?.backupNovelCategories ?: emptyList(),
            remoteSyncData.backup?.backupNovelCategories ?: emptyList(),
            mergedNovelCategoriesList,
        )
        val mergedSourceNovelsList = mergeSourceNovelLists(
            localSyncData.backup?.backupSourceNovels,
            remoteSyncData.backup?.backupSourceNovels,
        )
        // Chimahon <--

        // Create the merged Backup object
        val mergedBackup = Backup(
            backupManga = mergedMangaList,
            backupCategories = mergedCategoriesList,
            backupSources = mergedSourcesList,
            backupExtensionStores = mergedExtensionStoreList,
            backupAnime = mergedAnimeList,
            backupAnimeCategories = mergedAnimeCategoriesList,
            backupAnimeSources = mergedAnimeSourcesList,
            backupAnimeExtensionRepo = mergedAnimeExtensionRepoList,
            backupPreferences = mergedPreferencesList,
            backupSourcePreferences = mergedSourcePreferencesList,

            // SY -->
            backupSavedSearches = mergedSavedSearchesList,
            // SY <--

            // Chimahon -->
            backupNovels = mergedNovelsList,
            backupNovelCategories = mergedNovelCategoriesList,
            backupSourceNovels = mergedSourceNovelsList,
            // Chimahon <--
        )

        // Create the merged SData object
        return SyncData(
            deviceId = syncPreferences.uniqueDeviceID(),
            backup = mergedBackup,
        )
    }

    /**
     * Merges two lists of BackupManga objects, selecting the most recent manga based on the lastModifiedAt value.
     * If lastModifiedAt is null for a manga, it treats that manga as the oldest possible for comparison purposes.
     * This function is designed to reconcile local and remote manga lists, ensuring the most up-to-date manga is retained.
     *
     * @param localMangaList The list of local BackupManga objects or null.
     * @param remoteMangaList The list of remote BackupManga objects or null.
     * @return A list of BackupManga objects, each representing the most recent version of the manga from either local or remote sources.
     */
    private fun mergeMangaLists(
        localMangaList: List<BackupManga>?,
        remoteMangaList: List<BackupManga>?,
        localCategories: List<BackupCategory>,
        remoteCategories: List<BackupCategory>,
        mergedCategories: List<BackupCategory>,
    ): List<BackupManga> {
        val logTag = "MergeMangaLists"

        val localMangaListSafe = localMangaList.orEmpty()
        val remoteMangaListSafe = remoteMangaList.orEmpty()

        logcat(LogPriority.DEBUG, logTag) {
            "Starting merge. Local list size: ${localMangaListSafe.size}, Remote list size: ${remoteMangaListSafe.size}"
        }

        fun mangaCompositeKey(manga: BackupManga): String {
            return "${manga.source}|${manga.url}|${manga.title.lowercase().trim()}|${manga.author?.lowercase()?.trim()}"
        }

        // Create maps using composite keys
        val localMangaMap = localMangaListSafe.associateBy { mangaCompositeKey(it) }
        val remoteMangaMap = remoteMangaListSafe.associateBy { mangaCompositeKey(it) }

        val localCategoriesMapByOrder = localCategories.associateBy { it.order }
        val remoteCategoriesMapByOrder = remoteCategories.associateBy { it.order }
        val mergedCategoriesMapByName = mergedCategories.associateBy { it.name }

        fun updateCategories(theManga: BackupManga, theMap: Map<Long, BackupCategory>) {
            theManga.categories = theManga.categories.mapNotNull {
                theMap[it]?.let { category ->
                    mergedCategoriesMapByName[category.name]?.order
                }
            }
        }

        logcat(LogPriority.DEBUG, logTag) {
            "Starting merge. Local list size: ${localMangaListSafe.size}, Remote list size: ${remoteMangaListSafe.size}"
        }

        val mergedList = (localMangaMap.keys + remoteMangaMap.keys).distinct().mapNotNull { compositeKey ->
            val local = localMangaMap[compositeKey]
            val remote = remoteMangaMap[compositeKey]

            // New version comparison logic
            when {
                local != null && remote == null -> {
                    updateCategories(local, localCategoriesMapByOrder)
                    local
                }
                local == null && remote != null -> {
                    updateCategories(remote, remoteCategoriesMapByOrder)
                    remote
                }
                local != null && remote != null -> {
                    // Compare versions to decide which manga to keep
                    if (local.version >= remote.version) {
                        logcat(LogPriority.DEBUG, logTag) {
                            "Keeping local version of ${local.title} with merged chapters."
                        }
                        local.chapters = mergeChapters(local.chapters, remote.chapters)
                        updateCategories(local, localCategoriesMapByOrder)
                        local
                    } else {
                        logcat(LogPriority.DEBUG, logTag) {
                            "Keeping remote version of ${remote.title} with merged chapters."
                        }
                        remote.chapters = mergeChapters(local.chapters, remote.chapters)
                        updateCategories(remote, remoteCategoriesMapByOrder)
                        remote
                    }
                }
                else -> null // No manga found for key
            }
        }

        // Counting favorites and non-favorites
        val (favorites, nonFavorites) = mergedList.partition { it.favorite }

        logcat(LogPriority.DEBUG, logTag) {
            "Merge completed. Total merged manga: ${mergedList.size}, Favorites: ${favorites.size}, " +
                "Non-Favorites: ${nonFavorites.size}"
        }

        return mergedList
    }

/**
     * Merges two lists of BackupChapter objects, selecting the most recent chapter based on the lastModifiedAt value.
     * If lastModifiedAt is null for a chapter, it treats that chapter as the oldest possible for comparison purposes.
     * This function is designed to reconcile local and remote chapter lists, ensuring the most up-to-date chapter is retained.
     *
     * @param localChapters The list of local BackupChapter objects.
     * @param remoteChapters The list of remote BackupChapter objects.
     * @return A list of BackupChapter objects, each representing the most recent version of the chapter from either local or remote sources.
     *
     * - This function is used in scenarios where local and remote chapter lists need to be synchronized.
     * - It iterates over the union of the URLs from both local and remote chapters.
     * - For each URL, it compares the corresponding local and remote chapters based on the lastModifiedAt value.
     * - If only one source (local or remote) has the chapter for a URL, that chapter is used.
     * - If both sources have the chapter, the one with the more recent lastModifiedAt value is chosen.
     * - If lastModifiedAt is null or missing, the chapter is considered the oldest for safety, ensuring that any chapter with a valid timestamp is preferred.
     * - The resulting list contains the most recent chapters from the combined set of local and remote chapters.
     */
    private fun mergeChapters(
        localChapters: List<BackupChapter>,
        remoteChapters: List<BackupChapter>,
    ): List<BackupChapter> {
        val logTag = "MergeChapters"

        fun chapterCompositeKey(chapter: BackupChapter): String {
            return "${chapter.url}|${chapter.name}|${chapter.chapterNumber}"
        }

        val localChapterMap = localChapters.associateBy { chapterCompositeKey(it) }
        val remoteChapterMap = remoteChapters.associateBy { chapterCompositeKey(it) }

        logcat(LogPriority.DEBUG, logTag) {
            "Starting chapter merge. Local chapters: ${localChapters.size}, Remote chapters: ${remoteChapters.size}"
        }

        // Merge both chapter maps based on version numbers
        val mergedChapters = (localChapterMap.keys + remoteChapterMap.keys).distinct().mapNotNull { compositeKey ->
            val localChapter = localChapterMap[compositeKey]
            val remoteChapter = remoteChapterMap[compositeKey]

            logcat(LogPriority.DEBUG, logTag) {
                "Processing chapter key: $compositeKey. Local chapter: ${localChapter != null}, " +
                    "Remote chapter: ${remoteChapter != null}"
            }

            when {
                localChapter != null && remoteChapter == null -> {
                    logcat(LogPriority.DEBUG, logTag) { "Keeping local chapter: ${localChapter.name}." }
                    localChapter
                }
                localChapter == null && remoteChapter != null -> {
                    logcat(LogPriority.DEBUG, logTag) { "Taking remote chapter: ${remoteChapter.name}." }
                    remoteChapter
                }
                localChapter != null && remoteChapter != null -> {
                    // Use version number to decide which chapter to keep
                    val chosenChapter = if (localChapter.version >= remoteChapter.version) {
                        // If there mare more chapter on remote, local sourceOrder will need to be updated to maintain correct source order.
                        if (localChapters.size < remoteChapters.size) {
                            localChapter.sourceOrder = remoteChapter.sourceOrder
                        }
                        localChapter
                    } else {
                        remoteChapter
                    }
                    logcat(LogPriority.DEBUG, logTag) {
                        "Merging chapter: ${chosenChapter.name}. Chosen version from: ${
                            if (localChapter.version >= remoteChapter.version) "Local" else "Remote"
                        }, Local version: ${localChapter.version}, Remote version: ${remoteChapter.version}."
                    }
                    chosenChapter
                }
                else -> {
                    logcat(LogPriority.DEBUG, logTag) {
                        "No chapter found for composite key: $compositeKey. Skipping."
                    }
                    null
                }
            }
        }

        logcat(LogPriority.DEBUG, logTag) { "Chapter merge completed. Total merged chapters: ${mergedChapters.size}" }

        return mergedChapters
    }

    private fun mergeAnimeLists(
        localAnimeList: List<BackupAnime>?,
        remoteAnimeList: List<BackupAnime>?,
        localCategories: List<BackupCategory>,
        remoteCategories: List<BackupCategory>,
        mergedCategories: List<BackupCategory>,
    ): List<BackupAnime> {
        val localAnimeListSafe = localAnimeList.orEmpty()
        val remoteAnimeListSafe = remoteAnimeList.orEmpty()

        val localCategoriesMapByOrder = localCategories.associateBy { it.order }
        val remoteCategoriesMapByOrder = remoteCategories.associateBy { it.order }
        val mergedCategoriesMapByName = mergedCategories.associateBy { it.name }

        fun animeCompositeKey(anime: BackupAnime): String {
            return "${anime.source}|${anime.url}|${anime.title.lowercase().trim()}|${anime.author?.lowercase()?.trim()}"
        }

        fun updateCategories(anime: BackupAnime, sourceCategories: Map<Long, BackupCategory>): BackupAnime {
            return anime.copy(
                categories = anime.categories.mapNotNull {
                    sourceCategories[it]?.let { category ->
                        mergedCategoriesMapByName[category.name]?.order
                    }
                },
            )
        }

        val localAnimeMap = localAnimeListSafe.associateBy { animeCompositeKey(it) }
        val remoteAnimeMap = remoteAnimeListSafe.associateBy { animeCompositeKey(it) }

        return (localAnimeMap.keys + remoteAnimeMap.keys).distinct().mapNotNull { compositeKey ->
            val local = localAnimeMap[compositeKey]
            val remote = remoteAnimeMap[compositeKey]

            when {
                local != null && remote == null -> updateCategories(local, localCategoriesMapByOrder)
                local == null && remote != null -> updateCategories(remote, remoteCategoriesMapByOrder)
                local != null && remote != null -> {
                    val mergedEpisodes = mergeEpisodes(local.episodes, remote.episodes)
                    val latest = if (local.version >= remote.version) local else remote
                    val sourceCategories = if (local.version >= remote.version) {
                        localCategoriesMapByOrder
                    } else {
                        remoteCategoriesMapByOrder
                    }

                    updateCategories(latest.copy(episodes = mergedEpisodes), sourceCategories)
                }
                else -> null
            }
        }
    }

    private fun mergeEpisodes(
        localEpisodes: List<BackupEpisode>,
        remoteEpisodes: List<BackupEpisode>,
    ): List<BackupEpisode> {
        fun episodeCompositeKey(episode: BackupEpisode): String {
            return "${episode.url}|${episode.name}|${episode.episodeNumber}"
        }

        val localEpisodeMap = localEpisodes.associateBy { episodeCompositeKey(it) }
        val remoteEpisodeMap = remoteEpisodes.associateBy { episodeCompositeKey(it) }

        return (localEpisodeMap.keys + remoteEpisodeMap.keys).distinct().mapNotNull { compositeKey ->
            val localEpisode = localEpisodeMap[compositeKey]
            val remoteEpisode = remoteEpisodeMap[compositeKey]

            when {
                localEpisode != null && remoteEpisode == null -> localEpisode
                localEpisode == null && remoteEpisode != null -> remoteEpisode
                localEpisode != null && remoteEpisode != null -> {
                    if (localEpisode.version >= remoteEpisode.version) {
                        if (localEpisodes.size < remoteEpisodes.size) {
                            localEpisode.copy(sourceOrder = remoteEpisode.sourceOrder)
                        } else {
                            localEpisode
                        }
                    } else {
                        remoteEpisode
                    }
                }
                else -> null
            }
        }
    }

    /**
     * Merges two lists of SyncCategory objects, prioritizing the category with the most recent order value.
     *
     * @param localCategoriesList The list of local SyncCategory objects.
     * @param remoteCategoriesList The list of remote SyncCategory objects.
     * @return The merged list of SyncCategory objects.
     */
    private fun mergeCategoriesLists(
        localCategoriesList: List<BackupCategory>?,
        remoteCategoriesList: List<BackupCategory>?,
    ): List<BackupCategory> {
        if (localCategoriesList == null) return remoteCategoriesList ?: emptyList()
        if (remoteCategoriesList == null) return localCategoriesList
        val localCategoriesMap = localCategoriesList.associateBy { it.name }
        val remoteCategoriesMap = remoteCategoriesList.associateBy { it.name }

        val mergedCategoriesMap = mutableMapOf<String, BackupCategory>()

        localCategoriesMap.forEach { (name, localCategory) ->
            val remoteCategory = remoteCategoriesMap[name]
            if (remoteCategory != null) {
                // Compare and merge local and remote categories
                val mergedCategory = if (localCategory.order > remoteCategory.order) {
                    localCategory
                } else {
                    remoteCategory
                }
                mergedCategoriesMap[name] = mergedCategory
            } else {
                // If the category is only in the local list, add it to the merged list
                mergedCategoriesMap[name] = localCategory
            }
        }

        // Add any categories from the remote list that are not in the local list
        remoteCategoriesMap.forEach { (name, remoteCategory) ->
            if (!mergedCategoriesMap.containsKey(name)) {
                mergedCategoriesMap[name] = remoteCategory
            }
        }

        return mergedCategoriesMap.values.toList()
    }

    private fun mergeSourcesLists(
        localSources: List<BackupSource>?,
        remoteSources: List<BackupSource>?,
    ): List<BackupSource> {
        val logTag = "MergeSources"

        // Create maps using sourceId as key
        val localSourceMap = localSources?.associateBy { it.sourceId } ?: emptyMap()
        val remoteSourceMap = remoteSources?.associateBy { it.sourceId } ?: emptyMap()

        logcat(LogPriority.DEBUG, logTag) {
            "Starting source merge. Local sources: ${localSources?.size}, Remote sources: ${remoteSources?.size}"
        }

        // Merge both source maps
        val mergedSources = (localSourceMap.keys + remoteSourceMap.keys).distinct().mapNotNull { sourceId ->
            val localSource = localSourceMap[sourceId]
            val remoteSource = remoteSourceMap[sourceId]

            logcat(LogPriority.DEBUG, logTag) {
                "Processing source ID: $sourceId. Local source: ${localSource != null}, " +
                    "Remote source: ${remoteSource != null}"
            }

            when {
                localSource != null && remoteSource == null -> {
                    logcat(LogPriority.DEBUG, logTag) { "Using local source: ${localSource.name}." }
                    localSource
                }
                remoteSource != null && localSource == null -> {
                    logcat(LogPriority.DEBUG, logTag) { "Using remote source: ${remoteSource.name}." }
                    remoteSource
                }
                else -> {
                    logcat(LogPriority.DEBUG, logTag) { "Remote and local is not empty: $sourceId. Skipping." }
                    null
                }
            }
        }

        logcat(LogPriority.DEBUG, logTag) { "Source merge completed. Total merged sources: ${mergedSources.size}" }

        return mergedSources
    }

    private fun mergeAnimeSourcesLists(
        localSources: List<BackupAnimeSource>?,
        remoteSources: List<BackupAnimeSource>?,
    ): List<BackupAnimeSource> {
        val localSourceMap = localSources?.associateBy { it.sourceId } ?: emptyMap()
        val remoteSourceMap = remoteSources?.associateBy { it.sourceId } ?: emptyMap()

        return (localSourceMap.keys + remoteSourceMap.keys).distinct().mapNotNull { sourceId ->
            val localSource = localSourceMap[sourceId]
            val remoteSource = remoteSourceMap[sourceId]

            when {
                localSource != null && remoteSource == null -> localSource
                localSource == null && remoteSource != null -> remoteSource
                localSource != null && remoteSource != null -> localSource
                else -> null
            }
        }
    }

    private fun mergeExtensionStoreLists(
        localStores: List<BackupExtensionStore>?,
        remoteStores: List<BackupExtensionStore>?,
    ): List<BackupExtensionStore> {
        return (localStores.orEmpty() + remoteStores.orEmpty())
            .distinctBy { it.indexUrl }
    }

    private fun mergeExtensionRepoLists(
        localRepos: List<BackupExtensionRepos>?,
        remoteRepos: List<BackupExtensionRepos>?,
    ): List<BackupExtensionRepos> {
        return (localRepos.orEmpty() + remoteRepos.orEmpty())
            .distinctBy { it.baseUrl }
    }

    private fun mergePreferencesLists(
        localPreferences: List<BackupPreference>?,
        remotePreferences: List<BackupPreference>?,
    ): List<BackupPreference> {
        val logTag = "MergePreferences"

        // Create maps using key as the unique identifier
        val localPreferencesMap = localPreferences?.associateBy { it.key } ?: emptyMap()
        val remotePreferencesMap = remotePreferences?.associateBy { it.key } ?: emptyMap()

        logcat(LogPriority.DEBUG, logTag) {
            "Starting preferences merge. Local preferences: ${localPreferences?.size}, " +
                "Remote preferences: ${remotePreferences?.size}"
        }

        // Merge both preferences maps
        val mergedPreferences = (localPreferencesMap.keys + remotePreferencesMap.keys).distinct().mapNotNull { key ->
            val localPreference = localPreferencesMap[key]
            val remotePreference = remotePreferencesMap[key]

            logcat(LogPriority.DEBUG, logTag) {
                "Processing preference key: $key. Local preference: ${localPreference != null}, " +
                    "Remote preference: ${remotePreference != null}"
            }

            when {
                localPreference != null && remotePreference == null -> {
                    logcat(LogPriority.DEBUG, logTag) { "Using local preference: ${localPreference.key}." }
                    localPreference
                }
                remotePreference != null && localPreference == null -> {
                    logcat(LogPriority.DEBUG, logTag) { "Using remote preference: ${remotePreference.key}." }
                    remotePreference
                }
                else -> {
                    logcat(LogPriority.DEBUG, logTag) { "Both remote and local have keys. Skipping: $key" }
                    null
                }
            }
        }

        logcat(LogPriority.DEBUG, logTag) {
            "Preferences merge completed. Total merged preferences: ${mergedPreferences.size}"
        }

        return mergedPreferences
    }

    private fun mergeSourcePreferencesLists(
        localPreferences: List<BackupSourcePreferences>?,
        remotePreferences: List<BackupSourcePreferences>?,
    ): List<BackupSourcePreferences> {
        val logTag = "MergeSourcePreferences"

        // Create maps using sourceKey as the unique identifier
        val localPreferencesMap = localPreferences?.associateBy { it.sourceKey } ?: emptyMap()
        val remotePreferencesMap = remotePreferences?.associateBy { it.sourceKey } ?: emptyMap()

        logcat(LogPriority.DEBUG, logTag) {
            "Starting source preferences merge. Local source preferences: ${localPreferences?.size}, " +
                "Remote source preferences: ${remotePreferences?.size}"
        }

        // Merge both source preferences maps
        val mergedSourcePreferences = (localPreferencesMap.keys + remotePreferencesMap.keys).distinct()
            .mapNotNull { sourceKey ->
                val localSourcePreference = localPreferencesMap[sourceKey]
                val remoteSourcePreference = remotePreferencesMap[sourceKey]

                logcat(LogPriority.DEBUG, logTag) {
                    "Processing source preference key: $sourceKey. " +
                        "Local source preference: ${localSourcePreference != null}, " +
                        "Remote source preference: ${remoteSourcePreference != null}"
                }

                when {
                    localSourcePreference != null && remoteSourcePreference == null -> {
                        logcat(LogPriority.DEBUG, logTag) {
                            "Using local source preference: ${localSourcePreference.sourceKey}."
                        }
                        localSourcePreference
                    }
                    remoteSourcePreference != null && localSourcePreference == null -> {
                        logcat(LogPriority.DEBUG, logTag) {
                            "Using remote source preference: ${remoteSourcePreference.sourceKey}."
                        }
                        remoteSourcePreference
                    }
                    localSourcePreference != null && remoteSourcePreference != null -> {
                        // Merge the individual preferences within the source preferences
                        val mergedPrefs =
                            mergeIndividualPreferences(localSourcePreference.prefs, remoteSourcePreference.prefs)
                        BackupSourcePreferences(sourceKey, mergedPrefs)
                    }
                    else -> null
                }
            }

        logcat(LogPriority.DEBUG, logTag) {
            "Source preferences merge completed. Total merged source preferences: ${mergedSourcePreferences.size}"
        }

        return mergedSourcePreferences
    }

    private fun mergeIndividualPreferences(
        localPrefs: List<BackupPreference>,
        remotePrefs: List<BackupPreference>,
    ): List<BackupPreference> {
        val mergedPrefsMap = (localPrefs + remotePrefs).associateBy { it.key }
        return mergedPrefsMap.values.toList()
    }

    // SY -->
    private fun mergeSavedSearchesLists(
        localSearches: List<BackupSavedSearch>?,
        remoteSearches: List<BackupSavedSearch>?,
    ): List<BackupSavedSearch> {
        val logTag = "MergeSavedSearches"

        // Define a function to create a composite key from a BackupSavedSearch
        fun searchCompositeKey(search: BackupSavedSearch): String {
            return "${search.name}|${search.source}"
        }

        // Create maps using the composite key
        val localSearchMap = localSearches?.associateBy { searchCompositeKey(it) } ?: emptyMap()
        val remoteSearchMap = remoteSearches?.associateBy { searchCompositeKey(it) } ?: emptyMap()

        logcat(LogPriority.DEBUG, logTag) {
            "Starting saved searches merge. Local saved searches: ${localSearches?.size}, " +
                "Remote saved searches: ${remoteSearches?.size}"
        }

        // Merge both saved searches maps
        val mergedSearches = (localSearchMap.keys + remoteSearchMap.keys).distinct().mapNotNull { compositeKey ->
            val localSearch = localSearchMap[compositeKey]
            val remoteSearch = remoteSearchMap[compositeKey]

            logcat(LogPriority.DEBUG, logTag) {
                "Processing saved search key: $compositeKey. Local search: ${localSearch != null}, " +
                    "Remote search: ${remoteSearch != null}"
            }

            when {
                localSearch != null && remoteSearch == null -> {
                    logcat(LogPriority.DEBUG, logTag) { "Using local saved search: ${localSearch.name}." }
                    localSearch
                }
                remoteSearch != null && localSearch == null -> {
                    logcat(LogPriority.DEBUG, logTag) { "Using remote saved search: ${remoteSearch.name}." }
                    remoteSearch
                }

                else -> {
                    logcat(LogPriority.DEBUG, logTag) {
                        "No saved search found for composite key: $compositeKey. Skipping."
                    }
                    null
                }
            }
        }

        logcat(LogPriority.DEBUG, logTag) {
            "Saved searches merge completed. Total merged saved searches: ${mergedSearches.size}"
        }

        return mergedSearches
    }
    // SY <--

    // Chimahon -->
    private fun mergeNovelLists(
        localNovelList: List<BackupNovel>?,
        remoteNovelList: List<BackupNovel>?,
        localCategories: List<BackupNovelCategory>,
        remoteCategories: List<BackupNovelCategory>,
        mergedCategories: List<BackupNovelCategory>,
    ): List<BackupNovel> {
        val localNovelsSafe = localNovelList.orEmpty()
        val remoteNovelsSafe = remoteNovelList.orEmpty()

        val localCategoriesById = localCategories.associateBy { it.id }
        val remoteCategoriesById = remoteCategories.associateBy { it.id }
        val mergedCategoriesById = mergedCategories.associateBy { it.id }
        val mergedCategoriesByName = mergedCategories.associateBy { categoryKey(it.name) }

        fun updateCategories(novel: BackupNovel, sourceCategoriesById: Map<String, BackupNovelCategory>): BackupNovel {
            val categoryIds = novel.categoryIds.mapNotNull { categoryId ->
                when (categoryId) {
                    NovelCategory.UNCATEGORIZED_ID -> NovelCategory.UNCATEGORIZED_ID
                    else -> {
                        val sourceCategory = sourceCategoriesById[categoryId]
                        val mergedCategoryByName = sourceCategory?.let {
                            mergedCategoriesByName[categoryKey(it.name)]
                        }

                        mergedCategoryByName?.id ?: mergedCategoriesById[categoryId]?.id
                    }
                }
            }

            return novel.copy(
                id = stableNovelId(novel),
                categoryIds = normalizeNovelCategoryIds(categoryIds),
            )
        }

        fun canonicalNovelMap(
            novels: List<BackupNovel>,
            sourceCategoriesById: Map<String, BackupNovelCategory>,
        ): Map<String, BackupNovel> {
            return novels
                .map { updateCategories(it, sourceCategoriesById) }
                .groupBy { stableNovelId(it) }
                .mapValues { (_, duplicates) ->
                    duplicates.reduce { first, second -> mergeNovelData(first, second) }
                }
        }

        val localNovelMap = canonicalNovelMap(localNovelsSafe, localCategoriesById)
        val remoteNovelMap = canonicalNovelMap(remoteNovelsSafe, remoteCategoriesById)

        val mergedList = (localNovelMap.keys + remoteNovelMap.keys).distinct().mapNotNull { id ->
            val local = localNovelMap[id]
            val remote = remoteNovelMap[id]

            when {
                local != null && remote == null -> local
                local == null && remote != null -> remote
                local != null && remote != null -> mergeNovelData(local, remote)
                else -> null
            }
        }
        return mergedList
    }

    private fun mergeNovelData(first: BackupNovel, second: BackupNovel): BackupNovel {
        val firstStatsMap = first.stats.associateBy { it.dateKey }
        val secondStatsMap = second.stats.associateBy { it.dateKey }
        val mergedStats = (firstStatsMap.keys + secondStatsMap.keys).distinct().mapNotNull { dateKey ->
            val firstStat = firstStatsMap[dateKey]
            val secondStat = secondStatsMap[dateKey]
            when {
                firstStat != null && secondStat == null -> firstStat
                firstStat == null && secondStat != null -> secondStat
                firstStat != null && secondStat != null -> mergeNovelStatDay(firstStat, secondStat)
                else -> null
            }
        }
        val mergedCategoryIds = normalizeNovelCategoryIds(first.categoryIds + second.categoryIds)
        val mergedHighlights = mergeHighlights(first.highlights, second.highlights)
        val latest = if (first.lastModified >= second.lastModified) first else second

        return latest.copy(
            id = stableNovelId(latest),
            stats = mergedStats,
            categoryIds = mergedCategoryIds,
            highlights = mergedHighlights,
        )
    }

    private fun mergeHighlights(
        first: List<eu.kanade.tachiyomi.data.backup.models.BackupHighlight>,
        second: List<eu.kanade.tachiyomi.data.backup.models.BackupHighlight>,
    ): List<eu.kanade.tachiyomi.data.backup.models.BackupHighlight> {
        if (first.isEmpty()) return second
        if (second.isEmpty()) return first
        val merged = linkedMapOf<List<Any>, eu.kanade.tachiyomi.data.backup.models.BackupHighlight>()
        fun put(h: eu.kanade.tachiyomi.data.backup.models.BackupHighlight) {
            val key = listOf<Any>(h.chapterUrl, h.spine, h.begin, h.end, h.text)
            val prev = merged[key]
            if (prev == null || h.updatedAt > prev.updatedAt) {
                merged[key] = h
            }
        }
        first.forEach(::put)
        second.forEach(::put)
        return merged.values.toList()
    }

    /**
     * Same-day merge for cumulative counters. Recency is unavailable
     * (DB-backed backups carry `lastStatisticModified = 0`), but counters
     * only grow, so per-field max already contains the smaller side.
     */
    private fun mergeNovelStatDay(
        first: eu.kanade.tachiyomi.data.backup.models.BackupStatEntry,
        second: eu.kanade.tachiyomi.data.backup.models.BackupStatEntry,
    ): eu.kanade.tachiyomi.data.backup.models.BackupStatEntry {
        // Proxy for recency: the side that read more is further ahead.
        val newer = if (second.charactersRead > first.charactersRead ||
            (second.charactersRead == first.charactersRead && second.readingTime > first.readingTime)
        ) {
            second
        } else {
            first
        }
        return first.copy(
            charactersRead = maxOf(first.charactersRead, second.charactersRead),
            readingTime = maxOf(first.readingTime, second.readingTime),
            minReadingSpeed = minNonZeroInt(first.minReadingSpeed, second.minReadingSpeed),
            altMinReadingSpeed = minNonZeroInt(first.altMinReadingSpeed, second.altMinReadingSpeed),
            lastReadingSpeed = newer.lastReadingSpeed,
            maxReadingSpeed = maxOf(first.maxReadingSpeed, second.maxReadingSpeed),
            lastStatisticModified = maxOf(first.lastStatisticModified, second.lastStatisticModified),
        )
    }

    private fun minNonZeroInt(first: Int, second: Int): Int {
        return when {
            first <= 0 -> second
            second <= 0 -> first
            else -> minOf(first, second)
        }
    }

    private fun mergeNovelCategoriesLists(
        localCategories: List<BackupNovelCategory>?,
        remoteCategories: List<BackupNovelCategory>?,
    ): List<BackupNovelCategory> {
        val categories = localCategories.orEmpty() + remoteCategories.orEmpty()
        if (categories.isEmpty()) return emptyList()

        val merged = mutableListOf<BackupNovelCategory>()

        categories.forEach { cat ->
            val existingIndex = merged.indexOfFirst {
                it.id == cat.id || categoryKey(it.name) == categoryKey(cat.name)
            }

            if (existingIndex == -1) {
                merged.add(cat)
            } else if (cat.order > merged[existingIndex].order) {
                merged[existingIndex] = cat
            }
        }

        return merged
    }

    private fun stableNovelId(novel: BackupNovel): String {
        val title = novel.title.trim().lowercase()
        val author = novel.author?.trim()?.lowercase().orEmpty()
        return if (title.isNotEmpty() || author.isNotEmpty()) {
            Hash.md5("$title|$author")
        } else {
            novel.id
        }
    }

    private fun normalizeNovelCategoryIds(categoryIds: List<String>): List<String> {
        val distinctIds = categoryIds
            .filter { it.isNotBlank() }
            .distinct()

        return if (distinctIds.any { it != NovelCategory.UNCATEGORIZED_ID }) {
            distinctIds.filterNot { it == NovelCategory.UNCATEGORIZED_ID }
        } else {
            distinctIds
        }
    }

    private fun categoryKey(name: String): String {
        return name.trim().lowercase()
    }

    private fun mergeSourceNovelLists(
        localNovelList: List<BackupSourceNovel>?,
        remoteNovelList: List<BackupSourceNovel>?,
    ): List<BackupSourceNovel> {
        val localNovelMap = localNovelList.orEmpty()
            .groupBy { sourceNovelKey(it) }
            .mapValues { (_, duplicates) -> duplicates.reduce(::mergeSourceNovelData) }
        val remoteNovelMap = remoteNovelList.orEmpty()
            .groupBy { sourceNovelKey(it) }
            .mapValues { (_, duplicates) -> duplicates.reduce(::mergeSourceNovelData) }

        return (localNovelMap.keys + remoteNovelMap.keys).distinct().mapNotNull { key ->
            val local = localNovelMap[key]
            val remote = remoteNovelMap[key]
            when {
                local != null && remote == null -> local
                local == null && remote != null -> remote
                local != null && remote != null -> mergeSourceNovelData(local, remote)
                else -> null
            }
        }
    }

    private fun mergeSourceNovelData(first: BackupSourceNovel, second: BackupSourceNovel): BackupSourceNovel {
        val latest = when {
            first.version != second.version -> if (first.version > second.version) first else second
            else -> if (first.lastModifiedAt >= second.lastModifiedAt) first else second
        }
        return latest.copy(
            favorite = first.favorite || second.favorite,
            dateAdded = minNonZero(first.dateAdded, second.dateAdded),
            lastUpdate = max(first.lastUpdate, second.lastUpdate),
            nextUpdate = max(first.nextUpdate, second.nextUpdate),
            coverLastModified = max(first.coverLastModified, second.coverLastModified),
            totalChapters = max(first.totalChapters, second.totalChapters),
            version = max(first.version, second.version),
            chapters = mergeChapters(first.chapters, second.chapters),
            highlights = mergeHighlights(first.highlights, second.highlights),
        )
    }

    private fun sourceNovelKey(novel: BackupSourceNovel): String {
        return "${novel.source}|${novel.url}"
    }

    private fun minNonZero(first: Long, second: Long): Long {
        return when {
            first <= 0L -> second
            second <= 0L -> first
            else -> min(first, second)
        }
    }
    // Chimahon <--
}
