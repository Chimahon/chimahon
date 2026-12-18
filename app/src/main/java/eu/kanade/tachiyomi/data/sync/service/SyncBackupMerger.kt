package eu.kanade.tachiyomi.data.sync.service

import chimahon.novel.data.NovelCategory
import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupNovel
import eu.kanade.tachiyomi.data.backup.models.BackupNovelCategory
import eu.kanade.tachiyomi.data.backup.models.BackupNovelHistory
import eu.kanade.tachiyomi.data.backup.models.BackupSourceNovel
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.sync.isSyncConfiguration
import eu.kanade.tachiyomi.util.lang.Hash
import kotlin.math.max
import kotlin.math.min

/** Build a new snapshot. Device-local row IDs only have meaning inside their own input. */
internal object SyncBackupMerger {
    fun merge(local: Backup, remote: Backup, options: SyncSettings): Backup {
        val categories = mergeCategories(local.backupCategories, remote.backupCategories)
        val animeCategories = mergeCategories(local.backupAnimeCategories, remote.backupAnimeCategories)
        val novelCategories = mergeNovelCategoriesLists(local.backupNovelCategories, remote.backupNovelCategories)
        val manga = mergeManga(local, remote, categories, options)
        val anime = if (options.animeEntries) mergeAnime(local, remote, animeCategories, options) else remote.backupAnime
        return remote.copy(
            backupManga = if (options.libraryEntries) manga else remote.backupManga,
            backupAnime = anime,
            backupCategories = if (options.categories && options.libraryEntries) categories else remote.backupCategories,
            backupAnimeCategories = if (options.categories && options.animeEntries) animeCategories else remote.backupAnimeCategories,
            backupSources = (local.backupSources + remote.backupSources).distinctBy { it.sourceId },
            backupAnimeSources = (local.backupAnimeSources + remote.backupAnimeSources).distinctBy { it.sourceId },
            backupExtensionStores = (local.backupExtensionStores + remote.backupExtensionStores).distinctBy { it.indexUrl },
            backupAnimeExtensionRepo = (local.backupAnimeExtensionRepo + remote.backupAnimeExtensionRepo).distinctBy { it.baseUrl },
            backupNovelExtensionRepo = (local.backupNovelExtensionRepo + remote.backupNovelExtensionRepo).distinctBy { it.baseUrl },
            // Unversioned settings use the initiating device on a conflict.
            backupPreferences = (local.backupPreferences + remote.backupPreferences)
                .filterNot { it.isSyncConfiguration() }.distinctBy { it.key },
            backupSourcePreferences = (local.backupSourcePreferences + remote.backupSourcePreferences)
                .groupBy { it.sourceKey }.map { (source, rows) ->
                    BackupSourcePreferences(source, rows.flatMap { it.prefs }.distinctBy { it.key })
                },
            backupSavedSearches = (local.backupSavedSearches + remote.backupSavedSearches)
                .distinctBy { it.source to it.name },
            backupFeeds = (local.backupFeeds + remote.backupFeeds)
                .distinctBy { Triple(it.source, it.global, it.savedSearch?.name) },
            backupNovelCategories = if (options.novels && options.categories) novelCategories else remote.backupNovelCategories,
            backupNovels = if (options.novels) {
                mergeNovelLists(local.backupNovels, remote.backupNovels, local.backupNovelCategories,
                    remote.backupNovelCategories, novelCategories)
            } else remote.backupNovels,
            backupSourceNovels = if (options.sourceNovelLibrary) {
                mergeSourceNovelLists(local.backupSourceNovels, remote.backupSourceNovels)
            } else remote.backupSourceNovels,
        )
    }

    private fun mergeCategories(local: List<BackupCategory>, remote: List<BackupCategory>): List<BackupCategory> {
        val used = mutableSetOf<Long>()
        var next = 0L
        return (local + remote).distinctBy { it.name }.map { category ->
            if (used.add(category.order)) {
                category.copy()
            } else {
                while (!used.add(next)) next++
                category.copy(order = next)
            }
        }
    }

    private fun remap(input: List<BackupCategory>, merged: List<BackupCategory>): Map<Long, Long> {
        val byName = merged.associateBy { it.name }
        return input.associate { it.order to byName.getValue(it.name).order }
    }

    private fun mergeManga(local: Backup, remote: Backup, categories: List<BackupCategory>, opts: SyncSettings): List<BackupManga> {
        fun map(backup: Backup): Map<Pair<Long, String>, BackupManga> {
            val orders = remap(backup.backupCategories, categories)
            return backup.backupManga.associate {
                (it.source to it.url) to it.copy(categories = it.categories.mapNotNull(orders::get))
            }
        }
        val left = map(local)
        val right = map(remote)
        return (left.keys + right.keys).map { key ->
            val a = left[key]
            val b = right[key]
            val winner = when {
                a == null -> checkNotNull(b)
                b == null || a.version >= b.version -> a
                else -> b
            }
            val other = if (winner === a) b else a
            winner.copy(
                chapters = mergeChapters(a?.chapters.orEmpty(), b?.chapters.orEmpty()),
                categories = if (opts.categories) winner.categories else b?.categories.orEmpty(),
                history = (winner.history + other?.history.orEmpty()).groupBy { it.url }
                    .values.map { rows -> rows.maxBy { it.lastRead } },
                tracking = (winner.tracking + other?.tracking.orEmpty()).distinctBy { it.syncId },
                customTitle = if (opts.customInfo) winner.customTitle else b?.customTitle,
                customAuthor = if (opts.customInfo) winner.customAuthor else b?.customAuthor,
                customArtist = if (opts.customInfo) winner.customArtist else b?.customArtist,
                customDescription = if (opts.customInfo) winner.customDescription else b?.customDescription,
                customGenre = if (opts.customInfo) winner.customGenre else b?.customGenre,
                customStatus = if (opts.customInfo) winner.customStatus else b?.customStatus ?: 0,
                customThumbnailUrl = if (opts.customInfo) winner.customThumbnailUrl else b?.customThumbnailUrl,
            )
        }
    }

    private fun mergeChapters(local: List<BackupChapter>, remote: List<BackupChapter>): List<BackupChapter> {
        val order = if (remote.size > local.size) remote.associateBy { it.url } else emptyMap()
        return (local + remote).groupBy { it.url }.values.map { rows ->
            val best = rows.maxWith(compareBy<BackupChapter> { it.version }.thenBy { it.lastModifiedAt })
            best.copy(sourceOrder = order[best.url]?.sourceOrder ?: best.sourceOrder)
        }
    }

    private fun mergeAnime(local: Backup, remote: Backup, categories: List<BackupCategory>, opts: SyncSettings): List<BackupAnime> {
        val ids = linkedMapOf<Pair<Long, String>, Long>()
        var orphanId = -1L
        fun map(backup: Backup): Map<Pair<Long, String>, BackupAnime> {
            val orders = remap(backup.backupAnimeCategories, categories)
            val oldIds = backup.backupAnime.mapNotNull { row ->
                val id = ids.getOrPut(row.source to row.url) { ids.size + 1L }
                row.id?.let { it to id }
            }.toMap()
            return backup.backupAnime.associate { row ->
                val key = row.source to row.url
                key to row.copy(
                    id = ids.getValue(key),
                    // Legacy snapshots can omit a parent. Never attach those seasons
                    // to an unrelated series that happens to reuse its numeric ID.
                    parentId = row.parentId?.let { oldIds[it] ?: orphanId-- },
                    categories = row.categories.mapNotNull(orders::get),
                )
            }
        }
        val left = map(local)
        val right = map(remote)
        return (left.keys + right.keys).map { key ->
            val a = left[key]
            val b = right[key]
            val winner = when {
                a == null -> checkNotNull(b)
                b == null || a.version >= b.version -> a
                else -> b
            }
            val other = if (winner === a) b else a
            val episodes = winner.episodes + other?.episodes.orEmpty()
            val order = if (b != null && b.episodes.size > a?.episodes.orEmpty().size) {
                b.episodes.associateBy { it.url }
            } else emptyMap()
            winner.copy(
                categories = if (opts.categories) winner.categories else b?.categories.orEmpty(),
                episodes = episodes.groupBy { it.url }.values.map { rows ->
                    val best = rows.maxWith(compareBy<BackupEpisode> { it.version }.thenBy { it.lastModifiedAt })
                    best.copy(sourceOrder = order[best.url]?.sourceOrder ?: best.sourceOrder)
                },
                history = (winner.history + other?.history.orEmpty()).groupBy { it.url }
                    .values.map { rows -> rows.maxBy { it.lastSeen } },
                tracking = (winner.tracking + other?.tracking.orEmpty()).distinctBy { it.syncId },
            )
        }
    }

    private fun mergeNovelHistory(a: List<BackupNovelHistory>, b: List<BackupNovelHistory>) =
        (a + b).groupBy { it.chapterUrl }.values.map { rows ->
            rows.maxBy { it.lastRead }.copy(timeRead = rows.maxOf { it.timeRead })
        }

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

                        mergedCategoryByName?.id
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
        val latest = if (first.lastModified >= second.lastModified) first else second

        return latest.copy(
            id = stableNovelId(latest),
            stats = mergedStats,
            chapters = mergeChapters(first.chapters, second.chapters),
            history = mergeNovelHistory(first.history, second.history),
            categoryIds = mergedCategoryIds,
        )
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
        val used = mutableSetOf<String>()
        var next = 1L
        return (localCategories.orEmpty() + remoteCategories.orEmpty())
            .distinctBy { categoryKey(it.name) }
            .map { category ->
                if (used.add(category.id)) category else {
                    while (!used.add(next.toString())) next++
                    category.copy(id = next.toString())
                }
            }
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
            stats = (first.stats + second.stats).groupBy { it.dateKey }.values.map { it.reduce(::mergeNovelStatDay) },
            history = mergeNovelHistory(first.history, second.history),
            categoryNames = (first.categoryNames + second.categoryNames).distinctBy(::categoryKey),
            chapters = mergeChapters(first.chapters, second.chapters),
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
}
