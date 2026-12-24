package chimahon.sync.drive

import android.content.Context
import com.canopus.chimareader.data.AnkiStats
import com.canopus.chimareader.data.AnkiStatsStorage
import com.canopus.chimareader.data.MangaStats
import com.canopus.chimareader.data.MangaStatsStorage
import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import tachiyomi.data.DatabaseHandler
import kotlinx.serialization.json.JsonObject
import tachiyomi.data.MemoColumnAdapter
import tachiyomi.data.UpdateStrategyColumnAdapter
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.data.handlers.anime.AnimeDatabaseHandler
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.manga.repository.CustomMangaRepository
import java.util.Date
import java.util.UUID
import kotlin.math.max

/**
 * Local SQLite + stats bridge for Google Drive v2 delta sync.
 *
 * Isolates all SQLDelight queries and topological merge rules so [DriveSyncEngine]
 * stays purely focused on transport, ordering, and compaction.
 */
interface DriveSyncStore {
    suspend fun getAppliedDeltaSeqs(): Map<String, Long>
    suspend fun clearOutboxUpTo(mainMaxTs: Long, animeMaxTs: Long)
    suspend fun pruneOldTombstones(cutoffMs: Long)
    suspend fun exportDirtyDelta(
        deviceId: String,
        seq: Long,
        nowMs: Long,
        settings: SyncSettings,
    ): DriveSyncLocalStore.ExportedDelta
    suspend fun exportFullSnapshot(
        deviceId: String,
        seq: Long,
        nowMs: Long,
        settings: SyncSettings,
    ): DriveDeltaPacket
    suspend fun applyRemotePackets(
        packets: List<DriveDeltaPacket>,
        settings: SyncSettings,
        nowMs: Long,
    )

    suspend fun resetLocalSyncState() {}
}

class DriveSyncLocalStore(
    private val context: Context,
    private val mainHandler: DatabaseHandler,
    private val animeHandler: AnimeDatabaseHandler,
    private val preferenceStore: PreferenceStore,
    private val sourceManager: SourceManager,
    private val customMangaRepository: CustomMangaRepository,
) : DriveSyncStore {
    private val auxiliaryStore = DriveSyncAuxiliaryStore(
        context = context,
        mainHandler = mainHandler,
        animeHandler = animeHandler,
        preferenceStore = preferenceStore,
        sourceManager = sourceManager,
        customMangaRepository = customMangaRepository,
    )
    data class ExportedDelta(
        val packet: DriveDeltaPacket,
        val mainMaxOutboxTs: Long,
        val animeMaxOutboxTs: Long,
    )

    override suspend fun getAppliedDeltaSeqs(): Map<String, Long> {
        return mainHandler.awaitList { drive_syncQueries.getAllAppliedDeltas() }
            .associate { it.device_id to it.last_seq }
    }

    suspend fun recordAppliedDelta(deviceId: String, seq: Long, nowMs: Long) {
        mainHandler.await(inTransaction = true) {
            val current = drive_syncQueries.getAppliedDeltaSeq(deviceId).executeAsOneOrNull() ?: 0L
            if (seq > current) {
                drive_syncQueries.upsertAppliedDelta(deviceId, seq, nowMs)
            }
        }
    }

    override suspend fun clearOutboxUpTo(mainMaxTs: Long, animeMaxTs: Long) {
        if (mainMaxTs > 0L) {
            mainHandler.await(inTransaction = true) {
                drive_syncQueries.clearOutboxEntriesUpTo(mainMaxTs)
            }
        }
        if (animeMaxTs > 0L) {
            animeHandler.await(inTransaction = true) {
                anime_drive_syncQueries.clearAnimeOutboxEntriesUpTo(animeMaxTs)
            }
        }
    }

    override suspend fun pruneOldTombstones(cutoffMs: Long) {
        mainHandler.await(inTransaction = true) {
            drive_syncQueries.pruneOldCategoryTombstones(cutoffMs)
        }
        animeHandler.await(inTransaction = true) {
            anime_drive_syncQueries.pruneOldAnimeCategoryTombstones(cutoffMs)
        }
    }

    /**
     * Ensures every existing manga, novel, and anime category has a stable `sync_id`.
     * Existing categories are backfilled deterministically from their normalized name
     * so already-synced devices assign identical UUIDs on first v2 sync.
     */
    suspend fun ensureCategorySyncIds(nowMs: Long) {
        mainHandler.await(inTransaction = true) {
            val existingMangaSync = drive_syncQueries.getCategorySyncByDomain(DOMAIN_MANGA)
                .executeAsList()
                .associateBy { it.category_id }
            categoriesQueries.getCategories().executeAsList()
                .filter { it.id > 0L }
                .forEach { cat ->
                    if (existingMangaSync[cat.id] == null) {
                        val syncId = deterministicCategorySyncId(DOMAIN_MANGA, cat.name)
                        drive_syncQueries.upsertCategorySync(
                            domain = DOMAIN_MANGA,
                            syncId = syncId,
                            categoryId = cat.id,
                            name = cat.name,
                            updatedAt = 0L,
                            deletedAt = null,
                        )
                    }
                }

            val existingNovelSync = drive_syncQueries.getCategorySyncByDomain(DOMAIN_NOVEL)
                .executeAsList()
                .associateBy { it.category_id }
            novel_categoriesQueries.getNovelCategories().executeAsList()
                .filter { it._id > 0L }
                .forEach { cat ->
                    if (existingNovelSync[cat._id] == null) {
                        val syncId = deterministicCategorySyncId(DOMAIN_NOVEL, cat.name)
                        drive_syncQueries.upsertCategorySync(
                            domain = DOMAIN_NOVEL,
                            syncId = syncId,
                            categoryId = cat._id,
                            name = cat.name,
                            updatedAt = 0L,
                            deletedAt = null,
                        )
                    }
                }
        }

        animeHandler.await(inTransaction = true) {
            val existingAnimeSync = anime_drive_syncQueries.getAllAnimeCategorySync()
                .executeAsList()
                .associateBy { it.category_id }
            categoriesQueries.getCategories().executeAsList()
                .filter { it.id > 0L }
                .forEach { cat ->
                    if (existingAnimeSync[cat.id] == null) {
                        val syncId = deterministicCategorySyncId(DOMAIN_ANIME, cat.name)
                        anime_drive_syncQueries.upsertAnimeCategorySync(
                            syncId = syncId,
                            categoryId = cat.id,
                            name = cat.name,
                            updatedAt = 0L,
                            deletedAt = null,
                        )
                    }
                }
        }
    }

    /**
     * Exports only locally dirty rows captured by the SQLite outbox triggers.
     */
    override suspend fun exportDirtyDelta(
        deviceId: String,
        seq: Long,
        nowMs: Long,
        settings: SyncSettings,
    ): ExportedDelta {
        ensureCategorySyncIds(nowMs)

        var mainMaxTs = 0L
        var animeMaxTs = 0L
        val dirtyMangaTrackIds = mutableSetOf<Long>()
        val dirtyMangaScanlatorIds = mutableSetOf<Long>()
        val dirtyAnimeTrackIds = mutableSetOf<Long>()
        val dirtyAnimeScanlatorIds = mutableSetOf<Long>()
        val dirtyMergedMangaIds = mutableSetOf<Long>()
        val dirtyFlatMetadataMangaIds = mutableSetOf<Long>()
        val dirtyMergedAnimeIds = mutableSetOf<Long>()
        val dirtyNovelHistoryChapterIds = mutableSetOf<Long>()

        val mangaCategories = mutableListOf<DriveCategoryOp>()
        var mangaCategoryOrder: DriveCategoryOrderOp? = null
        val mangas = mutableListOf<DriveMangaOp>()
        val mangaCategoryLinks = mutableListOf<DriveEntryCategoriesOp>()
        val chapters = mutableListOf<DriveChapterOp>()
        val mangaHistory = mutableListOf<DriveHistoryOp>()

        val novelCategories = mutableListOf<DriveCategoryOp>()
        var novelCategoryOrder: DriveCategoryOrderOp? = null
        val novels = mutableListOf<DriveNovelOp>()
        val novelCategoryLinks = mutableListOf<DriveEntryCategoriesOp>()
        val novelChapters = mutableListOf<DriveNovelChapterOp>()
        val novelHighlights = mutableListOf<DriveNovelHighlightOp>()
        val novelStats = mutableListOf<DriveNovelStatOp>()

        mainHandler.await(inTransaction = true) {
            val outbox = drive_syncQueries.getAllOutboxEntries().executeAsList()
            if (outbox.isEmpty()) return@await
            mainMaxTs = outbox.maxOf { it.updated_at }

            val byType = outbox.groupBy { it.entity_type }
            byType["manga_track"].orEmpty().forEach { dirtyMangaTrackIds.add(it.local_id) }
            byType["merged_manga"].orEmpty().forEach { dirtyMergedMangaIds.add(it.local_id) }
            byType["flat_metadata"].orEmpty().forEach { dirtyFlatMetadataMangaIds.add(it.local_id) }
            byType["novel_history"].orEmpty().forEach { dirtyNovelHistoryChapterIds.add(it.local_id) }
            byType["manga_excluded_scanlators"].orEmpty().forEach { dirtyMangaScanlatorIds.add(it.local_id) }
            val syncState = drive_syncQueries.getSyncState().executeAsOne()

            if (settings.categories && byType.containsKey("manga_category")) {
                val catById = categoriesQueries.getCategories().executeAsList().associateBy { it.id }
                val syncRows = drive_syncQueries.getCategorySyncByDomain(DOMAIN_MANGA).executeAsList()
                syncRows.forEach { row ->
                    val live = row.category_id?.let { catById[it] }
                    mangaCategories.add(
                        DriveCategoryOp(
                            syncId = row.sync_id,
                            name = live?.name ?: row.name,
                            flags = live?.flags ?: 0L,
                            hidden = (live?.hidden ?: 0L) != 0L,
                            updatedAt = max(row.updated_at, mainMaxTs),
                            deletedAt = row.deleted_at,
                        ),
                    )
                }
            }

            if (settings.categories && byType.containsKey("manga_category_order")) {
                val syncByLocal = drive_syncQueries.getCategorySyncByDomain(DOMAIN_MANGA)
                    .executeAsList()
                    .filter { it.category_id != null && it.deleted_at == null }
                    .associateBy { it.category_id!! }
                val orderedIds = categoriesQueries.getCategories().executeAsList()
                    .filter { it.id > 0L }
                    .mapNotNull { syncByLocal[it.id]?.sync_id }
                mangaCategoryOrder = DriveCategoryOrderOp(
                    orderedSyncIds = orderedIds,
                    updatedAt = max(syncState.manga_categories_order_updated_at, mainMaxTs),
                )
            }

            if (settings.libraryEntries) {
                val dirtyMangaIds = (byType["manga"].orEmpty() + byType["manga_categories_link"].orEmpty())
                    .map { it.local_id }
                    .distinct()
                val mangaCatSyncByLocal = drive_syncQueries.getCategorySyncByDomain(DOMAIN_MANGA)
                    .executeAsList()
                    .filter { it.category_id != null && it.deleted_at == null }
                    .associateBy { it.category_id!! }

                dirtyMangaIds.forEach { mangaId ->
                    val m = mangasQueries.getMangaById(mangaId).executeAsOneOrNull() ?: return@forEach
                    val metaTs = drive_syncQueries.getEntityTimestamp("manga", mangaId, "meta")
                        .executeAsOneOrNull() ?: (m.last_modified_at * 1000L)
                    mangas.add(
                        DriveMangaOp(
                            source = m.source,
                            url = m.url,
                            title = m.title,
                            artist = m.artist,
                            author = m.author,
                            description = m.description,
                            genre = m.genre?.joinToString(", "),
                            status = m.status,
                            thumbnailUrl = m.thumbnail_url,
                            favorite = m.favorite,
                            favoriteUpdatedAt = (m.favorite_modified_at ?: 0L).let { if (it > 0L) it * 1000L else metaTs },
                            dateAdded = m.date_added,
                            viewerFlags = m.viewer,
                            chapterFlags = m.chapter_flags,
                            notes = m.notes,
                            memo = m.memo.takeIf { it.isNotEmpty() }?.toString(),
                            updatedAt = max(metaTs, m.last_modified_at * 1000L),
                        ),
                    )

                    if (settings.categories) {
                        val catIds = categoriesQueries.getCategoriesByMangaId(mangaId).executeAsList()
                            .filter { it.id > 0L }
                            .mapNotNull { mangaCatSyncByLocal[it.id]?.sync_id }
                        val catTs = drive_syncQueries.getEntityTimestamp("manga", mangaId, "categories")
                            .executeAsOneOrNull() ?: mainMaxTs
                        mangaCategoryLinks.add(
                            DriveEntryCategoriesOp(
                                source = m.source,
                                url = m.url,
                                categorySyncIds = catIds,
                                updatedAt = catTs,
                            ),
                        )
                    }
                }
            }

            if (settings.chapters) {
                byType["chapter"].orEmpty().forEach { entry ->
                    val ch = chaptersQueries.getChapterById(entry.local_id).executeAsOneOrNull() ?: return@forEach
                    val m = mangasQueries.getMangaById(ch.manga_id).executeAsOneOrNull() ?: return@forEach
                    val ts = drive_syncQueries.getEntityTimestamp("chapter", ch._id, "progress")
                        .executeAsOneOrNull() ?: max(ch.last_modified_at * 1000L, entry.updated_at)
                    chapters.add(
                        DriveChapterOp(
                            mangaSource = m.source,
                            mangaUrl = m.url,
                            url = ch.url,
                            name = ch.name,
                            scanlator = ch.scanlator,
                            read = ch.read,
                            bookmark = ch.bookmark,
                            lastPageRead = ch.last_page_read,
                            chapterNumber = ch.chapter_number.toFloat(),
                            sourceOrder = ch.source_order,
                            dateFetch = ch.date_fetch,
                            dateUpload = ch.date_upload,
                            memo = ch.memo.takeIf { it.isNotEmpty() }?.toString(),
                            updatedAt = ts,
                        ),
                    )
                }
            }

            if (settings.history) {
                byType["history"].orEmpty().forEach { entry ->
                    val ch = chaptersQueries.getChapterById(entry.local_id).executeAsOneOrNull() ?: return@forEach
                    val m = mangasQueries.getMangaById(ch.manga_id).executeAsOneOrNull() ?: return@forEach
                    val h = historyQueries.getHistoryByChapterUrl(m._id, ch.url).executeAsList().firstOrNull()
                        ?: return@forEach
                    mangaHistory.add(
                        DriveHistoryOp(
                            parentSource = m.source,
                            parentUrl = m.url,
                            itemUrl = ch.url,
                            lastRead = h.last_read?.time ?: 0L,
                            timeRead = h.time_read,
                        ),
                    )
                }
            }
        }

        val animeCategories = mutableListOf<DriveCategoryOp>()
        var animeCategoryOrder: DriveCategoryOrderOp? = null
        val animes = mutableListOf<DriveAnimeOp>()
        val animeCategoryLinks = mutableListOf<DriveEntryCategoriesOp>()
        val episodes = mutableListOf<DriveEpisodeOp>()
        val animeHistory = mutableListOf<DriveHistoryOp>()

        if (settings.animeEntries) {
            animeHandler.await(inTransaction = true) {
                val outbox = anime_drive_syncQueries.getAllAnimeOutboxEntries().executeAsList()
                if (outbox.isEmpty()) return@await
                animeMaxTs = outbox.maxOf { it.updated_at }

                val byType = outbox.groupBy { it.entity_type }
                byType["anime_track"].orEmpty().forEach { dirtyAnimeTrackIds.add(it.local_id) }
                byType["merged_anime"].orEmpty().forEach { dirtyMergedAnimeIds.add(it.local_id) }
                byType["anime_excluded_scanlators"].orEmpty().forEach { dirtyAnimeScanlatorIds.add(it.local_id) }
                val syncState = anime_drive_syncQueries.getAnimeSyncState().executeAsOne()

                if (settings.categories && byType.containsKey("anime_category")) {
                    val catById = categoriesQueries.getCategories().executeAsList().associateBy { it.id }
                    anime_drive_syncQueries.getAllAnimeCategorySync().executeAsList().forEach { row ->
                        val live = row.category_id?.let { catById[it] }
                        animeCategories.add(
                            DriveCategoryOp(
                                syncId = row.sync_id,
                                name = live?.name ?: row.name,
                                flags = live?.flags ?: 0L,
                                hidden = (live?.hidden ?: 0L) != 0L,
                                updatedAt = max(row.updated_at, animeMaxTs),
                                deletedAt = row.deleted_at,
                            ),
                        )
                    }
                }

                if (settings.categories && byType.containsKey("anime_category_order")) {
                    val syncByLocal = anime_drive_syncQueries.getAllAnimeCategorySync()
                        .executeAsList()
                        .filter { it.category_id != null && it.deleted_at == null }
                        .associateBy { it.category_id!! }
                    val orderedIds = categoriesQueries.getCategories().executeAsList()
                        .filter { it.id > 0L }
                        .mapNotNull { syncByLocal[it.id]?.sync_id }
                    animeCategoryOrder = DriveCategoryOrderOp(
                        orderedSyncIds = orderedIds,
                        updatedAt = max(syncState.anime_categories_order_updated_at, animeMaxTs),
                    )
                }

                val dirtyAnimeIds = (byType["anime"].orEmpty() + byType["anime_categories_link"].orEmpty())
                    .map { it.local_id }
                    .distinct()
                val animeCatSyncByLocal = anime_drive_syncQueries.getAllAnimeCategorySync()
                    .executeAsList()
                    .filter { it.category_id != null && it.deleted_at == null }
                    .associateBy { it.category_id!! }

                dirtyAnimeIds.forEach { animeId ->
                    val a = animesQueries.getAnimeById(animeId).executeAsOneOrNull() ?: return@forEach
                    val parent = a.parent_id?.let { animesQueries.getAnimeById(it).executeAsOneOrNull() }
                    val metaTs = anime_drive_syncQueries.getAnimeEntityTimestamp("anime", animeId, "meta")
                        .executeAsOneOrNull() ?: (a.last_modified_at * 1000L)
                    animes.add(
                        DriveAnimeOp(
                            source = a.source,
                            url = a.url,
                            title = a.title,
                            artist = a.artist,
                            author = a.author,
                            description = a.description,
                            genre = a.genre?.joinToString(", "),
                            status = a.status,
                            thumbnailUrl = a.thumbnail_url,
                            favorite = a.favorite,
                            favoriteUpdatedAt = (a.favorite_modified_at ?: 0L).let { if (it > 0L) it * 1000L else metaTs },
                            dateAdded = a.date_added,
                            viewerFlags = a.viewer,
                            episodeFlags = a.episode_flags,
                            fetchType = a.fetch_type.ordinal.toLong(),
                            parentSource = parent?.source,
                            parentUrl = parent?.url,
                            seasonFlags = a.season_flags,
                            seasonNumber = a.season_number,
                            seasonSourceOrder = a.season_source_order,
                            updatedAt = max(metaTs, a.last_modified_at * 1000L),
                        ),
                    )

                    if (settings.categories) {
                        val catIds = categoriesQueries.getCategoriesByAnimeId(animeId).executeAsList()
                            .filter { it.id > 0L }
                            .mapNotNull { animeCatSyncByLocal[it.id]?.sync_id }
                        val catTs = anime_drive_syncQueries.getAnimeEntityTimestamp("anime", animeId, "categories")
                            .executeAsOneOrNull() ?: animeMaxTs
                        animeCategoryLinks.add(
                            DriveEntryCategoriesOp(
                                source = a.source,
                                url = a.url,
                                categorySyncIds = catIds,
                                updatedAt = catTs,
                            ),
                        )
                    }
                }

                byType["episode"].orEmpty().forEach { entry ->
                    val ep = episodesQueries.getEpisodeById(entry.local_id).executeAsOneOrNull() ?: return@forEach
                    val a = animesQueries.getAnimeById(ep.anime_id).executeAsOneOrNull() ?: return@forEach
                    val ts = anime_drive_syncQueries.getAnimeEntityTimestamp("episode", ep._id, "progress")
                        .executeAsOneOrNull() ?: max(ep.last_modified_at * 1000L, entry.updated_at)
                    episodes.add(
                        DriveEpisodeOp(
                            animeSource = a.source,
                            animeUrl = a.url,
                            url = ep.url,
                            name = ep.name,
                            scanlator = ep.scanlator,
                            seen = ep.seen,
                            bookmark = ep.bookmark,
                            fillermark = ep.fillermark,
                            lastSecondSeen = ep.last_second_seen,
                            totalSeconds = ep.total_seconds,
                            episodeNumber = ep.episode_number.toFloat(),
                            sourceOrder = ep.source_order,
                            dateFetch = ep.date_fetch,
                            dateUpload = ep.date_upload,
                            updatedAt = ts,
                        ),
                    )
                }

                if (settings.history) {
                    byType["anime_history"].orEmpty().forEach { entry ->
                        val ep = episodesQueries.getEpisodeById(entry.local_id).executeAsOneOrNull() ?: return@forEach
                        val a = animesQueries.getAnimeById(ep.anime_id).executeAsOneOrNull() ?: return@forEach
                        val h = animehistoryQueries.getHistoryByEpisodeUrl(ep.url).executeAsList().firstOrNull()
                            ?: return@forEach
                        animeHistory.add(
                            DriveHistoryOp(
                                parentSource = a.source,
                                parentUrl = a.url,
                                itemUrl = ep.url,
                                lastRead = h.last_seen?.time ?: 0L,
                                timeRead = h.watch_duration,
                            ),
                        )
                    }
                }
            }
        }

        val aux = auxiliaryStore.exportAuxiliary(
            nowMs = nowMs,
            settings = settings,
            fullSnapshot = false,
            dirtyMangaTrackIds = dirtyMangaTrackIds,
            dirtyMangaScanlatorIds = dirtyMangaScanlatorIds,
            dirtyAnimeTrackIds = dirtyAnimeTrackIds,
            dirtyAnimeScanlatorIds = dirtyAnimeScanlatorIds,
            dirtyMergedMangaIds = dirtyMergedMangaIds,
            dirtyFlatMetadataMangaIds = dirtyFlatMetadataMangaIds,
            dirtyMergedAnimeIds = dirtyMergedAnimeIds,
            dirtyNovelHistoryChapterIds = dirtyNovelHistoryChapterIds,
        )

        val packet = DriveDeltaPacket(
            deviceId = deviceId,
            seq = seq,
            createdAt = nowMs,
            isSnapshot = false,
            mangaCategories = mangaCategories,
            mangaCategoryOrder = mangaCategoryOrder,
            mangas = mangas,
            mangaCategoryLinks = mangaCategoryLinks,
            chapters = chapters,
            mangaHistory = mangaHistory,
            mangaTracks = aux.mangaTracks,
            mangaExcludedScanlators = aux.mangaExcludedScanlators,
            mergedMangas = aux.mergedMangas,
            customMangaInfos = aux.customMangaInfos,
            flatMetadatas = aux.flatMetadatas,
            animeCategories = animeCategories,
            animeCategoryOrder = animeCategoryOrder,
            animes = animes,
            animeCategoryLinks = animeCategoryLinks,
            episodes = episodes,
            animeHistory = animeHistory,
            animeTracks = aux.animeTracks,
            animeExcludedScanlators = aux.animeExcludedScanlators,
            mergedAnimes = aux.mergedAnimes,
            novelCategories = novelCategories,
            novelCategoryOrder = novelCategoryOrder,
            novels = novels,
            novelCategoryLinks = novelCategoryLinks,
            novelChapters = novelChapters,
            novelHighlights = novelHighlights,
            novelStats = novelStats,
            novelHistory = aux.novelHistory,
            mangaStats = aux.mangaStats,
            ankiStats = aux.ankiStats,
            animeStats = aux.animeStats,
            ankiProfiles = aux.ankiProfiles,
            profileOverrides = aux.profileOverrides,
            appPreferences = aux.appPreferences,
            sourcePreferences = aux.sourcePreferences,
            extensionStores = aux.extensionStores,
            extensionRepos = aux.extensionRepos,
            savedSearches = aux.savedSearches,
            feeds = aux.feeds,
            searchHistory = aux.searchHistory,
            customButtons = aux.customButtons,
        )

        return ExportedDelta(packet = packet, mainMaxOutboxTs = mainMaxTs, animeMaxOutboxTs = animeMaxTs)
    }

    /**
     * Exports a complete snapshot of local library state for first-device bootstrap or compaction.
     */
    override suspend fun exportFullSnapshot(
        deviceId: String,
        seq: Long,
        nowMs: Long,
        settings: SyncSettings,
    ): DriveDeltaPacket {
        ensureCategorySyncIds(nowMs)

        val mangaCategories = mutableListOf<DriveCategoryOp>()
        var mangaCategoryOrder: DriveCategoryOrderOp? = null
        val mangas = mutableListOf<DriveMangaOp>()
        val mangaCategoryLinks = mutableListOf<DriveEntryCategoriesOp>()
        val chapters = mutableListOf<DriveChapterOp>()
        val mangaHistory = mutableListOf<DriveHistoryOp>()

        mainHandler.await(inTransaction = true) {
            val syncState = drive_syncQueries.getSyncState().executeAsOne()
            val catById = categoriesQueries.getCategories().executeAsList().associateBy { it.id }
            val syncRows = drive_syncQueries.getCategorySyncByDomain(DOMAIN_MANGA).executeAsList()

            if (settings.categories) {
                syncRows.forEach { row ->
                    val live = row.category_id?.let { catById[it] }
                    mangaCategories.add(
                        DriveCategoryOp(
                            syncId = row.sync_id,
                            name = live?.name ?: row.name,
                            flags = live?.flags ?: 0L,
                            hidden = (live?.hidden ?: 0L) != 0L,
                            updatedAt = row.updated_at,
                            deletedAt = row.deleted_at,
                        ),
                    )
                }
                val syncByLocal = syncRows
                    .filter { it.category_id != null && it.deleted_at == null }
                    .associateBy { it.category_id!! }
                val orderedIds = categoriesQueries.getCategories().executeAsList()
                    .filter { it.id > 0L }
                    .mapNotNull { syncByLocal[it.id]?.sync_id }
                mangaCategoryOrder = DriveCategoryOrderOp(
                    orderedSyncIds = orderedIds,
                    updatedAt = syncState.manga_categories_order_updated_at,
                )
            }

            if (settings.libraryEntries) {
                val syncByLocal = syncRows
                    .filter { it.category_id != null && it.deleted_at == null }
                    .associateBy { it.category_id!! }
                mangasQueries.getMangasWithFavoriteTimestamp().executeAsList().forEach { m ->
                    val metaTs = drive_syncQueries.getEntityTimestamp("manga", m._id, "meta")
                        .executeAsOneOrNull() ?: (m.last_modified_at * 1000L)
                    mangas.add(
                        DriveMangaOp(
                            source = m.source,
                            url = m.url,
                            title = m.title,
                            artist = m.artist,
                            author = m.author,
                            description = m.description,
                            genre = m.genre?.joinToString(", "),
                            status = m.status,
                            thumbnailUrl = m.thumbnail_url,
                            favorite = m.favorite,
                            favoriteUpdatedAt = (m.favorite_modified_at ?: 0L).let { if (it > 0L) it * 1000L else metaTs },
                            dateAdded = m.date_added,
                            viewerFlags = m.viewer,
                            chapterFlags = m.chapter_flags,
                            notes = m.notes,
                            memo = m.memo.takeIf { it.isNotEmpty() }?.toString(),
                            updatedAt = max(metaTs, m.last_modified_at * 1000L),
                        ),
                    )
                    if (settings.categories) {
                        val catIds = categoriesQueries.getCategoriesByMangaId(m._id).executeAsList()
                            .filter { it.id > 0L }
                            .mapNotNull { syncByLocal[it.id]?.sync_id }
                        val catTs = drive_syncQueries.getEntityTimestamp("manga", m._id, "categories")
                            .executeAsOneOrNull() ?: metaTs
                        mangaCategoryLinks.add(
                            DriveEntryCategoriesOp(
                                source = m.source,
                                url = m.url,
                                categorySyncIds = catIds,
                                updatedAt = catTs,
                            ),
                        )
                    }
                    if (settings.chapters) {
                        chaptersQueries.getChaptersByMangaId(m._id, 0L, 0L, 0L).executeAsList()
                            .filter { it.read || it.bookmark || it.last_page_read > 0L || it.memo.isNotEmpty() }
                            .forEach { ch ->
                                val chTs = drive_syncQueries.getEntityTimestamp("chapter", ch._id, "progress")
                                    .executeAsOneOrNull() ?: (ch.last_modified_at * 1000L)
                                chapters.add(
                                    DriveChapterOp(
                                        mangaSource = m.source,
                                        mangaUrl = m.url,
                                        url = ch.url,
                                        name = ch.name,
                                        scanlator = ch.scanlator,
                                        read = ch.read,
                                        bookmark = ch.bookmark,
                                        lastPageRead = ch.last_page_read,
                                        chapterNumber = ch.chapter_number.toFloat(),
                                        sourceOrder = ch.source_order,
                                        dateFetch = ch.date_fetch,
                                        dateUpload = ch.date_upload,
                                        memo = ch.memo.takeIf { it.isNotEmpty() }?.toString(),
                                        updatedAt = chTs,
                                    ),
                                )
                            }
                    }
                }
            }
        }

        val animeCategories = mutableListOf<DriveCategoryOp>()
        var animeCategoryOrder: DriveCategoryOrderOp? = null
        val animes = mutableListOf<DriveAnimeOp>()
        val animeCategoryLinks = mutableListOf<DriveEntryCategoriesOp>()
        val episodes = mutableListOf<DriveEpisodeOp>()

        if (settings.animeEntries) {
            animeHandler.await(inTransaction = true) {
                val syncState = anime_drive_syncQueries.getAnimeSyncState().executeAsOne()
                val catById = categoriesQueries.getCategories().executeAsList().associateBy { it.id }
                val syncRows = anime_drive_syncQueries.getAllAnimeCategorySync().executeAsList()

                if (settings.categories) {
                    syncRows.forEach { row ->
                        val live = row.category_id?.let { catById[it] }
                        animeCategories.add(
                            DriveCategoryOp(
                                syncId = row.sync_id,
                                name = live?.name ?: row.name,
                                flags = live?.flags ?: 0L,
                                hidden = (live?.hidden ?: 0L) != 0L,
                                updatedAt = row.updated_at,
                                deletedAt = row.deleted_at,
                            ),
                        )
                    }
                    val syncByLocal = syncRows
                        .filter { it.category_id != null && it.deleted_at == null }
                        .associateBy { it.category_id!! }
                    val orderedIds = categoriesQueries.getCategories().executeAsList()
                        .filter { it.id > 0L }
                        .mapNotNull { syncByLocal[it.id]?.sync_id }
                    animeCategoryOrder = DriveCategoryOrderOp(
                        orderedSyncIds = orderedIds,
                        updatedAt = syncState.anime_categories_order_updated_at,
                    )
                }

                val syncByLocal = syncRows
                    .filter { it.category_id != null && it.deleted_at == null }
                    .associateBy { it.category_id!! }
                animesQueries.getAnimesWithFavoriteTimestamp().executeAsList().forEach { a ->
                    val parent = a.parent_id?.let { animesQueries.getAnimeById(it).executeAsOneOrNull() }
                    val metaTs = anime_drive_syncQueries.getAnimeEntityTimestamp("anime", a._id, "meta")
                        .executeAsOneOrNull() ?: (a.last_modified_at * 1000L)
                    animes.add(
                        DriveAnimeOp(
                            source = a.source,
                            url = a.url,
                            title = a.title,
                            artist = a.artist,
                            author = a.author,
                            description = a.description,
                            genre = a.genre?.joinToString(", "),
                            status = a.status,
                            thumbnailUrl = a.thumbnail_url,
                            favorite = a.favorite,
                            favoriteUpdatedAt = (a.favorite_modified_at ?: 0L).let { if (it > 0L) it * 1000L else metaTs },
                            dateAdded = a.date_added,
                            viewerFlags = a.viewer,
                            episodeFlags = a.episode_flags,
                            fetchType = a.fetch_type.ordinal.toLong(),
                            parentSource = parent?.source,
                            parentUrl = parent?.url,
                            seasonFlags = a.season_flags,
                            seasonNumber = a.season_number,
                            seasonSourceOrder = a.season_source_order,
                            updatedAt = max(metaTs, a.last_modified_at * 1000L),
                        ),
                    )
                    if (settings.categories) {
                        val catIds = categoriesQueries.getCategoriesByAnimeId(a._id).executeAsList()
                            .filter { it.id > 0L }
                            .mapNotNull { syncByLocal[it.id]?.sync_id }
                        val catTs = anime_drive_syncQueries.getAnimeEntityTimestamp("anime", a._id, "categories")
                            .executeAsOneOrNull() ?: metaTs
                        animeCategoryLinks.add(
                            DriveEntryCategoriesOp(
                                source = a.source,
                                url = a.url,
                                categorySyncIds = catIds,
                                updatedAt = catTs,
                            ),
                        )
                    }
                    episodesQueries.getEpisodesByAnimeId(a._id, 0L).executeAsList()
                        .filter { it.seen || it.bookmark || it.fillermark || it.last_second_seen > 0L }
                        .forEach { ep ->
                            val epTs = anime_drive_syncQueries.getAnimeEntityTimestamp("episode", ep._id, "progress")
                                .executeAsOneOrNull() ?: (ep.last_modified_at * 1000L)
                            episodes.add(
                                DriveEpisodeOp(
                                    animeSource = a.source,
                                    animeUrl = a.url,
                                    url = ep.url,
                                    name = ep.name,
                                    scanlator = ep.scanlator,
                                    seen = ep.seen,
                                    bookmark = ep.bookmark,
                                    fillermark = ep.fillermark,
                                    lastSecondSeen = ep.last_second_seen,
                                    totalSeconds = ep.total_seconds,
                                    episodeNumber = ep.episode_number.toFloat(),
                                    sourceOrder = ep.source_order,
                                    dateFetch = ep.date_fetch,
                                    dateUpload = ep.date_upload,
                                    updatedAt = epTs,
                                ),
                            )
                        }
                }
            }
        }

        val animeHistory = mutableListOf<DriveHistoryOp>()
        if (settings.animeEntries && settings.history) {
            animeHandler.await {
                val animeById = animesQueries.getFavorites().executeAsList().associateBy { it._id }
                animeById.values.forEach { a ->
                    episodesQueries.getEpisodesByAnimeId(a._id, 0L).executeAsList().forEach { ep ->
                        val h = animehistoryQueries.getHistoryByEpisodeUrl(ep.url).executeAsList().firstOrNull()
                        if (h != null && (h.last_seen?.time ?: 0L) > 0L) {
                            animeHistory.add(
                                DriveHistoryOp(
                                    parentSource = a.source,
                                    parentUrl = a.url,
                                    itemUrl = ep.url,
                                    lastRead = h.last_seen?.time ?: 0L,
                                    timeRead = h.watch_duration,
                                ),
                            )
                        }
                    }
                }
            }
        }

        val novelCategories = mutableListOf<DriveCategoryOp>()
        var novelCategoryOrder: DriveCategoryOrderOp? = null
        val novels = mutableListOf<DriveNovelOp>()
        val novelCategoryLinks = mutableListOf<DriveEntryCategoriesOp>()
        val novelChapters = mutableListOf<DriveNovelChapterOp>()
        val novelHighlights = mutableListOf<DriveNovelHighlightOp>()
        val novelStats = mutableListOf<DriveNovelStatOp>()

        if (settings.novels) {
            mainHandler.await {
                val syncState = drive_syncQueries.getSyncState().executeAsOne()
                val novelCats = novel_categoriesQueries.getNovelCategories().executeAsList()
                val novelCatById = novelCats.associateBy { it._id }
                val novelSyncRows = drive_syncQueries.getCategorySyncByDomain(DOMAIN_NOVEL).executeAsList()
                val novelSyncByLocalId = novelSyncRows.mapNotNull { row ->
                    row.category_id?.let { it to row.sync_id }
                }.toMap()

                if (settings.categories) {
                    novelSyncRows.forEach { row ->
                        val live = row.category_id?.let { novelCatById[it] }
                        novelCategories.add(
                            DriveCategoryOp(
                                syncId = row.sync_id,
                                name = live?.name ?: row.name,
                                flags = live?.flags ?: 0L,
                                hidden = false,
                                updatedAt = row.updated_at,
                                deletedAt = if (live == null) row.deleted_at else null,
                            ),
                        )
                    }
                    val orderedIds = novelCats.filter { it._id > 0L }.sortedBy { it.order }
                        .mapNotNull { novelSyncByLocalId[it._id] }
                    if (orderedIds.isNotEmpty()) {
                        novelCategoryOrder = DriveCategoryOrderOp(
                            orderedSyncIds = orderedIds,
                            updatedAt = max(syncState.novel_categories_order_updated_at, 1L),
                        )
                    }
                }

                val favNovels = novelsQueries.getFavorites().executeAsList()
                favNovels.forEach { n ->
                    novels.add(
                        DriveNovelOp(
                            source = n.source,
                            url = n.url,
                            title = n.title,
                            author = n.author,
                            description = n.description,
                            thumbnailUrl = n.thumbnail_url,
                            favorite = n.favorite != 0L,
                            favoriteUpdatedAt = n.last_modified_at,
                            notes = n.notes,
                            chapterSortMode = n.chapter_sort_mode,
                            chapterSortDescending = n.chapter_sort_descending != 0L,
                            isLocal = n.is_local != 0L,
                            updatedAt = n.last_modified_at,
                        ),
                    )
                    val catIds = novel_categoriesQueries.getNovelCategoriesByNovelId(n._id).executeAsList()
                        .mapNotNull { novelSyncByLocalId[it.id] }
                    val linkTs = drive_syncQueries.getEntityTimestamp("novel", n._id, "categories")
                        .executeAsOneOrNull() ?: n.last_modified_at
                    novelCategoryLinks.add(DriveEntryCategoriesOp(n.source, n.url, catIds, linkTs))

                    novel_chaptersQueries.getChaptersByNovelId(n._id).executeAsList()
                        .filter { it.read != 0L || it.bookmark != 0L || it.last_page_read > 0L || it.progress > 0.0 }
                        .forEach { ch ->
                            novelChapters.add(
                                DriveNovelChapterOp(
                                    novelSource = n.source,
                                    novelUrl = n.url,
                                    url = ch.url,
                                    name = ch.name,
                                    read = ch.read != 0L,
                                    bookmark = ch.bookmark != 0L,
                                    lastPageRead = ch.last_page_read,
                                    progress = ch.progress,
                                    chapterNumber = ch.chapter_number.toFloat(),
                                    sourceOrder = ch.source_order,
                                    updatedAt = ch.last_modified_at,
                                ),
                            )
                        }

                    novel_highlightsQueries.getHighlightsByNovelId(n._id).executeAsList().forEach { hl ->
                        novelHighlights.add(
                            DriveNovelHighlightOp(
                                novelSource = n.source,
                                novelUrl = n.url,
                                chapterUrl = hl.chapter_url,
                                spine = hl.spine,
                                begin = hl.begin,
                                end = hl.end,
                                text = hl.text,
                                color = hl.color,
                                createdAt = hl.created_at,
                                updatedAt = hl.updated_at,
                                deleted = hl.deleted != 0L,
                            ),
                        )
                    }

                    novel_reading_statsQueries.getNovelStatsByNovelId(n._id).executeAsList().forEach { st ->
                        novelStats.add(
                            DriveNovelStatOp(
                                novelSource = n.source,
                                novelUrl = n.url,
                                dateKey = st.date_key,
                                charactersRead = st.characters_read,
                                readingTime = st.reading_time.toLong(),
                                completedBook = (st.completed_book ?: 0L) != 0L,
                            ),
                        )
                    }
                }
            }
        }

        val aux = auxiliaryStore.exportAuxiliary(
            nowMs = nowMs,
            settings = settings,
            fullSnapshot = true,
        )

        return DriveDeltaPacket(
            deviceId = deviceId,
            seq = seq,
            createdAt = nowMs,
            isSnapshot = true,
            mangaCategories = mangaCategories,
            mangaCategoryOrder = mangaCategoryOrder,
            mangas = mangas,
            mangaCategoryLinks = mangaCategoryLinks,
            chapters = chapters,
            mangaHistory = mangaHistory,
            mangaTracks = aux.mangaTracks,
            mangaExcludedScanlators = aux.mangaExcludedScanlators,
            mergedMangas = aux.mergedMangas,
            customMangaInfos = aux.customMangaInfos,
            flatMetadatas = aux.flatMetadatas,
            animeCategories = animeCategories,
            animeCategoryOrder = animeCategoryOrder,
            animes = animes,
            animeCategoryLinks = animeCategoryLinks,
            episodes = episodes,
            animeHistory = animeHistory,
            animeTracks = aux.animeTracks,
            animeExcludedScanlators = aux.animeExcludedScanlators,
            mergedAnimes = aux.mergedAnimes,
            novelCategories = novelCategories,
            novelCategoryOrder = novelCategoryOrder,
            novels = novels,
            novelCategoryLinks = novelCategoryLinks,
            novelChapters = novelChapters,
            novelHighlights = novelHighlights,
            novelStats = novelStats,
            novelHistory = aux.novelHistory,
            mangaStats = aux.mangaStats,
            ankiStats = aux.ankiStats,
            animeStats = aux.animeStats,
            ankiProfiles = aux.ankiProfiles,
            profileOverrides = aux.profileOverrides,
            appPreferences = aux.appPreferences,
            sourcePreferences = aux.sourcePreferences,
            extensionStores = aux.extensionStores,
            extensionRepos = aux.extensionRepos,
            savedSearches = aux.savedSearches,
            feeds = aux.feeds,
            searchHistory = aux.searchHistory,
            customButtons = aux.customButtons,
        )
    }

    /**
     * Applies remote packets in strict topological order inside loop-safe transactions
     * (`is_applying_remote = 1`). Every operation is idempotent and timestamp-guarded.
     */
    override suspend fun applyRemotePackets(
        packets: List<DriveDeltaPacket>,
        settings: SyncSettings,
        nowMs: Long,
    ) {
        if (packets.isEmpty()) return
        ensureCategorySyncIds(nowMs)

        // 1. Main DB transaction
        mainHandler.await(inTransaction = true) {
            drive_syncQueries.setApplyingRemote(1L)
            try {
                packets.forEach { packet ->
                    if (settings.categories) {
                        packet.mangaCategories.forEach { op ->
                            val existingSync = drive_syncQueries.getCategorySyncBySyncId(DOMAIN_MANGA, op.syncId)
                                .executeAsOneOrNull()
                            if (existingSync != null && existingSync.updated_at > op.updatedAt) {
                                return@forEach
                            }
                            if (op.deletedAt != null) {
                                existingSync?.category_id?.let { localId ->
                                    if (localId > 0L) categoriesQueries.delete(localId)
                                }
                                drive_syncQueries.upsertCategorySync(
                                    domain = DOMAIN_MANGA,
                                    syncId = op.syncId,
                                    categoryId = null,
                                    name = op.name,
                                    updatedAt = op.updatedAt,
                                    deletedAt = op.deletedAt,
                                )
                            } else {
                                val existingCatId = existingSync?.category_id
                                    ?: categoriesQueries.getCategories().executeAsList()
                                        .firstOrNull { it.id > 0L && it.name == op.name }?.id
                                val localCatId = if (existingCatId != null && existingCatId > 0L) {
                                    categoriesQueries.update(
                                        name = op.name,
                                        order = null,
                                        flags = op.flags,
                                        hidden = if (op.hidden) 1L else 0L,
                                        categoryId = existingCatId,
                                    )
                                    existingCatId
                                } else {
                                    val nextOrder = (categoriesQueries.getCategories().executeAsList()
                                        .maxOfOrNull { it.order } ?: -1L) + 1L
                                    categoriesQueries.insert(
                                        name = op.name,
                                        order = nextOrder,
                                        flags = op.flags,
                                        hidden = if (op.hidden) 1L else 0L,
                                    )
                                    categoriesQueries.selectLastInsertedRowId().executeAsOne()
                                }
                                drive_syncQueries.upsertCategorySync(
                                    domain = DOMAIN_MANGA,
                                    syncId = op.syncId,
                                    categoryId = localCatId,
                                    name = op.name,
                                    updatedAt = op.updatedAt,
                                    deletedAt = null,
                                )
                            }
                        }

                        // Whole-set LWW category ordering (re-indexed 0..N-1 with zero collisions)
                        packet.mangaCategoryOrder?.let { orderOp ->
                            val localOrderTs = drive_syncQueries.getSyncState().executeAsOne()
                                .manga_categories_order_updated_at
                            if (orderOp.updatedAt >= localOrderTs && orderOp.orderedSyncIds.isNotEmpty()) {
                                val syncByUuid = drive_syncQueries.getCategorySyncByDomain(DOMAIN_MANGA)
                                    .executeAsList()
                                    .filter { it.category_id != null && it.deleted_at == null }
                                    .associateBy { it.sync_id }
                                val assigned = linkedSetOf<Long>()
                                var idx = 0L
                                orderOp.orderedSyncIds.forEach { uuid ->
                                    val localId = syncByUuid[uuid]?.category_id ?: return@forEach
                                    if (localId > 0L && assigned.add(localId)) {
                                        categoriesQueries.update(
                                            name = null,
                                            order = idx++,
                                            flags = null,
                                            hidden = null,
                                            categoryId = localId,
                                        )
                                    }
                                }
                                // Keep any remaining local categories cleanly appended after synced ones
                                categoriesQueries.getCategories().executeAsList()
                                    .filter { it.id > 0L && it.id !in assigned }
                                    .forEach { cat ->
                                        categoriesQueries.update(
                                            name = null,
                                            order = idx++,
                                            flags = null,
                                            hidden = null,
                                            categoryId = cat.id,
                                        )
                                    }
                                drive_syncQueries.setMangaCategoriesOrderUpdatedAt(orderOp.updatedAt)
                            }
                        }
                    }

                    if (settings.libraryEntries) {
                        packet.mangas.forEach { op ->
                            val existing = mangasQueries.getMangaByUrlAndSource(op.url, op.source)
                                .executeAsOneOrNull()
                            if (existing == null) {
                                mangasQueries.insert(
                                    source = op.source,
                                    url = op.url,
                                    artist = op.artist,
                                    author = op.author,
                                    description = op.description,
                                    genre = op.genre?.split(", ")?.filter { it.isNotBlank() },
                                    title = op.title,
                                    status = op.status,
                                    thumbnailUrl = op.thumbnailUrl,
                                    favorite = op.favorite,
                                    lastUpdate = 0L,
                                    nextUpdate = 0L,
                                    initialized = false,
                                    viewerFlags = op.viewerFlags,
                                    chapterFlags = op.chapterFlags,
                                    coverLastModified = 0L,
                                    dateAdded = op.dateAdded,
                                    updateStrategy = UpdateStrategy.ALWAYS_UPDATE,
                                    calculateInterval = 0L,
                                    version = 0L,
                                    notes = op.notes,
                                    memo = op.memo?.let { MemoColumnAdapter.decode(it.encodeToByteArray()) } ?: JsonObject(emptyMap()),
                                )
                                val insertedId = mangasQueries.selectLastInsertedRowId().executeAsOne()
                                drive_syncQueries.upsertEntityTimestamp("manga", insertedId, "meta", op.updatedAt)
                            } else {
                                val localFavTs = existing.favorite_modified_at?.times(1000L) ?: 0L
                                val localMetaTs = drive_syncQueries.getEntityTimestamp("manga", existing._id, "meta")
                                    .executeAsOneOrNull() ?: (existing.last_modified_at * 1000L)
                                val newFav = if (op.favoriteUpdatedAt >= localFavTs) op.favorite else existing.favorite
                                val useRemoteMeta = op.updatedAt >= localMetaTs
                                if (newFav != existing.favorite || useRemoteMeta) {
                                    mangasQueries.update(
                                        source = null,
                                        url = null,
                                        artist = if (useRemoteMeta) op.artist else null,
                                        author = if (useRemoteMeta) op.author else null,
                                        description = if (useRemoteMeta) op.description else null,
                                        genre = if (useRemoteMeta) op.genre else null,
                                        title = if (useRemoteMeta && op.title.isNotBlank()) op.title else null,
                                        status = if (useRemoteMeta) op.status else null,
                                        thumbnailUrl = if (useRemoteMeta) op.thumbnailUrl else null,
                                        favorite = newFav,
                                        lastUpdate = null,
                                        nextUpdate = null,
                                        calculateInterval = null,
                                        initialized = null,
                                        viewer = if (useRemoteMeta) op.viewerFlags else null,
                                        chapterFlags = if (useRemoteMeta) op.chapterFlags else null,
                                        coverLastModified = null,
                                        dateAdded = null,
                                        mangaId = existing._id,
                                        updateStrategy = null,
                                        version = null,
                                        isSyncing = 1L,
                                        notes = if (useRemoteMeta) op.notes else null,
                                        memo = if (useRemoteMeta) op.memo?.encodeToByteArray() else null,
                                    )
                                    if (useRemoteMeta) {
                                        drive_syncQueries.upsertEntityTimestamp("manga", existing._id, "meta", op.updatedAt)
                                    }
                                }
                            }
                        }

                        // Whole-set LWW manga -> category links via stable UUIDs
                        if (settings.categories) {
                            val syncByUuid = drive_syncQueries.getCategorySyncByDomain(DOMAIN_MANGA)
                                .executeAsList()
                                .filter { it.category_id != null && it.deleted_at == null }
                                .associateBy { it.sync_id }
                            packet.mangaCategoryLinks.forEach { linkOp ->
                                val manga = mangasQueries.getMangaByUrlAndSource(linkOp.url, linkOp.source)
                                    .executeAsOneOrNull() ?: return@forEach
                                val localCatTs = drive_syncQueries.getEntityTimestamp("manga", manga._id, "categories")
                                    .executeAsOneOrNull() ?: 0L
                                if (linkOp.updatedAt >= localCatTs) {
                                    val resolvedCatIds = linkOp.categorySyncIds
                                        .mapNotNull { syncByUuid[it]?.category_id }
                                        .distinct()
                                    mangas_categoriesQueries.deleteMangaCategoryByMangaId(manga._id)
                                    resolvedCatIds.forEach { catId ->
                                        mangas_categoriesQueries.insert(manga._id, catId)
                                    }
                                    drive_syncQueries.upsertEntityTimestamp(
                                        "manga",
                                        manga._id,
                                        "categories",
                                        linkOp.updatedAt,
                                    )
                                }
                            }
                        }
                    }

                    if (settings.chapters) {
                        packet.chapters.forEach { chOp ->
                            val manga = mangasQueries.getMangaByUrlAndSource(chOp.mangaUrl, chOp.mangaSource)
                                .executeAsOneOrNull() ?: return@forEach
                            val existing = chaptersQueries.getChapterByUrlAndMangaId(chOp.url, manga._id)
                                .executeAsOneOrNull()
                            if (existing == null) {
                                chaptersQueries.insert(
                                    mangaId = manga._id,
                                    url = chOp.url,
                                    name = chOp.name,
                                    scanlator = chOp.scanlator,
                                    read = chOp.read,
                                    bookmark = chOp.bookmark,
                                    lastPageRead = chOp.lastPageRead,
                                    chapterNumber = chOp.chapterNumber.toDouble(),
                                    sourceOrder = chOp.sourceOrder,
                                    dateFetch = chOp.dateFetch,
                                    dateUpload = chOp.dateUpload,
                                    version = 0L,
                                    memo = chOp.memo?.let { MemoColumnAdapter.decode(it.encodeToByteArray()) } ?: JsonObject(emptyMap()),
                                )
                                val insertedId = chaptersQueries.selectLastInsertedRowId().executeAsOne()
                                drive_syncQueries.upsertEntityTimestamp("chapter", insertedId, "progress", chOp.updatedAt)
                            } else {
                                val localTs = drive_syncQueries.getEntityTimestamp("chapter", existing._id, "progress")
                                    .executeAsOneOrNull() ?: (existing.last_modified_at * 1000L)
                                if (chOp.updatedAt >= localTs) {
                                    chaptersQueries.update(
                                        mangaId = null,
                                        url = null,
                                        name = null,
                                        scanlator = null,
                                        read = chOp.read,
                                        bookmark = chOp.bookmark,
                                        lastPageRead = chOp.lastPageRead,
                                        chapterNumber = null,
                                        dateFetch = null,
                                        sourceOrder = null,
                                        dateUpload = null,
                                        chapterId = existing._id,
                                        version = null,
                                        isSyncing = 1L,
                                        memo = chOp.memo?.encodeToByteArray(),
                                        ocrReady = null,
                                    )
                                    drive_syncQueries.upsertEntityTimestamp("chapter", existing._id, "progress", chOp.updatedAt)
                                }
                            }
                        }
                    }

                    if (settings.history) {
                        packet.mangaHistory.forEach { hOp ->
                            val manga = mangasQueries.getMangaByUrlAndSource(hOp.parentUrl, hOp.parentSource)
                                .executeAsOneOrNull() ?: return@forEach
                            val ch = chaptersQueries.getChapterByUrlAndMangaId(hOp.itemUrl, manga._id)
                                .executeAsOneOrNull() ?: return@forEach
                            val existing = historyQueries.getHistoryByChapterUrl(manga._id, ch.url)
                                .executeAsList().firstOrNull()
                            val mergedLastRead = max(existing?.last_read?.time ?: 0L, hOp.lastRead)
                            val mergedTimeRead = max(existing?.time_read ?: 0L, hOp.timeRead)
                            if (mergedLastRead > 0L) {
                                historyQueries.upsert(ch._id, Date(mergedLastRead), mergedTimeRead)
                            }
                        }
                    }

                    if (packet.deviceId.isNotBlank() && packet.seq > 0L) {
                        val currentSeq = drive_syncQueries.getAppliedDeltaSeq(packet.deviceId)
                            .executeAsOneOrNull() ?: 0L
                        if (packet.seq > currentSeq) {
                            drive_syncQueries.upsertAppliedDelta(packet.deviceId, packet.seq, nowMs)
                        }
                    }
                }
                mangasQueries.resetIsSyncing()
                chaptersQueries.resetIsSyncing()
            } finally {
                drive_syncQueries.setApplyingRemote(0L)
            }
        }

        // 2. Anime DB transaction
        if (settings.animeEntries) {
            animeHandler.await(inTransaction = true) {
                anime_drive_syncQueries.setAnimeApplyingRemote(1L)
                try {
                    packets.forEach { packet ->
                        if (settings.categories) {
                            packet.animeCategories.forEach { op ->
                                val existingSync = anime_drive_syncQueries.getAnimeCategorySyncBySyncId(op.syncId)
                                    .executeAsOneOrNull()
                                if (existingSync != null && existingSync.updated_at > op.updatedAt) {
                                    return@forEach
                                }
                                if (op.deletedAt != null) {
                                    existingSync?.category_id?.let { localId ->
                                        if (localId > 0L) categoriesQueries.delete(localId)
                                    }
                                    anime_drive_syncQueries.upsertAnimeCategorySync(
                                        syncId = op.syncId,
                                        categoryId = null,
                                        name = op.name,
                                        updatedAt = op.updatedAt,
                                        deletedAt = op.deletedAt,
                                    )
                                } else {
                                    val existingCatId = existingSync?.category_id
                                        ?: categoriesQueries.getCategories().executeAsList()
                                            .firstOrNull { it.id > 0L && it.name == op.name }?.id
                                    val localCatId = if (existingCatId != null && existingCatId > 0L) {
                                        categoriesQueries.update(
                                            name = op.name,
                                            order = null,
                                            flags = op.flags,
                                            hidden = if (op.hidden) 1L else 0L,
                                            categoryId = existingCatId,
                                        )
                                        existingCatId
                                    } else {
                                        val nextOrder = (categoriesQueries.getCategories().executeAsList()
                                            .maxOfOrNull { it.order } ?: -1L) + 1L
                                        categoriesQueries.insert(op.name, nextOrder, op.flags)
                                        val id = categoriesQueries.selectLastInsertedRowId().executeAsOne()
                                        if (op.hidden) {
                                            categoriesQueries.update(null, null, null, 1L, id)
                                        }
                                        id
                                    }
                                    anime_drive_syncQueries.upsertAnimeCategorySync(
                                        syncId = op.syncId,
                                        categoryId = localCatId,
                                        name = op.name,
                                        updatedAt = op.updatedAt,
                                        deletedAt = null,
                                    )
                                }
                            }

                            packet.animeCategoryOrder?.let { orderOp ->
                                val localOrderTs = anime_drive_syncQueries.getAnimeSyncState().executeAsOne()
                                    .anime_categories_order_updated_at
                                if (orderOp.updatedAt >= localOrderTs && orderOp.orderedSyncIds.isNotEmpty()) {
                                    val syncByUuid = anime_drive_syncQueries.getAllAnimeCategorySync()
                                        .executeAsList()
                                        .filter { it.category_id != null && it.deleted_at == null }
                                        .associateBy { it.sync_id }
                                    val assigned = linkedSetOf<Long>()
                                    var idx = 0L
                                    orderOp.orderedSyncIds.forEach { uuid ->
                                        val localId = syncByUuid[uuid]?.category_id ?: return@forEach
                                        if (localId > 0L && assigned.add(localId)) {
                                            categoriesQueries.update(null, idx++, null, null, localId)
                                        }
                                    }
                                    categoriesQueries.getCategories().executeAsList()
                                        .filter { it.id > 0L && it.id !in assigned }
                                        .forEach { cat ->
                                            categoriesQueries.update(null, idx++, null, null, cat.id)
                                        }
                                    anime_drive_syncQueries.setAnimeCategoriesOrderUpdatedAt(orderOp.updatedAt)
                                }
                            }
                        }

                        // Upsert parent-less animes first, then seasons referencing parent_id
                        val (roots, seasons) = packet.animes.partition { it.parentUrl == null }
                        (roots + seasons).forEach { op ->
                            val resolvedParentId = if (op.parentSource != null && op.parentUrl != null) {
                                animesQueries.getAnimeByUrlAndSource(op.parentUrl, op.parentSource)
                                    .executeAsOneOrNull()?._id
                            } else {
                                null
                            }
                            val existing = animesQueries.getAnimeByUrlAndSource(op.url, op.source)
                                .executeAsOneOrNull()
                            if (existing != null) {
                                val localFavTs = existing.favorite_modified_at?.times(1000L) ?: 0L
                                val localMetaTs = anime_drive_syncQueries.getAnimeEntityTimestamp("anime", existing._id, "meta")
                                    .executeAsOneOrNull() ?: (existing.last_modified_at * 1000L)
                                val newFav = if (op.favoriteUpdatedAt >= localFavTs) op.favorite else existing.favorite
                                val useRemoteMeta = op.updatedAt >= localMetaTs
                                if (newFav != existing.favorite || useRemoteMeta) {
                                    animesQueries.update(
                                        source = null,
                                        url = null,
                                        artist = if (useRemoteMeta) op.artist else null,
                                        author = if (useRemoteMeta) op.author else null,
                                        description = if (useRemoteMeta) op.description else null,
                                        genre = if (useRemoteMeta) op.genre else null,
                                        title = if (useRemoteMeta && op.title.isNotBlank()) op.title else null,
                                        status = if (useRemoteMeta) op.status else null,
                                        thumbnailUrl = if (useRemoteMeta) op.thumbnailUrl else null,
                                        favorite = newFav,
                                        lastUpdate = null,
                                        nextUpdate = null,
                                        calculateInterval = null,
                                        initialized = null,
                                        viewer = if (useRemoteMeta) op.viewerFlags else null,
                                        episodeFlags = if (useRemoteMeta) op.episodeFlags else null,
                                        coverLastModified = null,
                                        dateAdded = null,
                                        animeId = existing._id,
                                        updateStrategy = null,
                                        version = null,
                                        isSyncing = 1L,
                                        fetchType = null,
                                        parentId = resolvedParentId,
                                        seasonFlags = if (useRemoteMeta) op.seasonFlags else null,
                                        seasonNumber = if (useRemoteMeta) op.seasonNumber else null,
                                        seasonSourceOrder = if (useRemoteMeta) op.seasonSourceOrder else null,
                                        backgroundUrl = null,
                                        backgroundLastModified = null,
                                    )
                                    if (useRemoteMeta) {
                                        anime_drive_syncQueries.upsertAnimeEntityTimestamp("anime", existing._id, "meta", op.updatedAt)
                                    }
                                }
                            }
                        }

                        if (settings.categories) {
                            val syncByUuid = anime_drive_syncQueries.getAllAnimeCategorySync()
                                .executeAsList()
                                .filter { it.category_id != null && it.deleted_at == null }
                                .associateBy { it.sync_id }
                            packet.animeCategoryLinks.forEach { linkOp ->
                                val anime = animesQueries.getAnimeByUrlAndSource(linkOp.url, linkOp.source)
                                    .executeAsOneOrNull() ?: return@forEach
                                val localCatTs = anime_drive_syncQueries.getAnimeEntityTimestamp("anime", anime._id, "categories")
                                    .executeAsOneOrNull() ?: 0L
                                if (linkOp.updatedAt >= localCatTs) {
                                    val resolvedCatIds = linkOp.categorySyncIds
                                        .mapNotNull { syncByUuid[it]?.category_id }
                                        .distinct()
                                    animes_categoriesQueries.deleteAnimeCategoryByAnimeId(anime._id)
                                    resolvedCatIds.forEach { catId ->
                                        animes_categoriesQueries.insert(anime._id, catId)
                                    }
                                    anime_drive_syncQueries.upsertAnimeEntityTimestamp(
                                        "anime",
                                        anime._id,
                                        "categories",
                                        linkOp.updatedAt,
                                    )
                                }
                            }
                        }

                        packet.episodes.forEach { epOp ->
                            val anime = animesQueries.getAnimeByUrlAndSource(epOp.animeUrl, epOp.animeSource)
                                .executeAsOneOrNull() ?: return@forEach
                            val existing = episodesQueries.getEpisodeByUrlAndAnimeId(epOp.url, anime._id)
                                .executeAsOneOrNull()
                            if (existing != null) {
                                val localTs = anime_drive_syncQueries.getAnimeEntityTimestamp("episode", existing._id, "progress")
                                    .executeAsOneOrNull() ?: (existing.last_modified_at * 1000L)
                                if (epOp.updatedAt >= localTs) {
                                    episodesQueries.update(
                                        animeId = null,
                                        url = null,
                                        name = null,
                                        scanlator = null,
                                        seen = epOp.seen,
                                        bookmark = epOp.bookmark,
                                        fillermark = epOp.fillermark,
                                        lastSecondSeen = epOp.lastSecondSeen,
                                        totalSeconds = epOp.totalSeconds,
                                        episodeNumber = null,
                                        dateFetch = null,
                                        sourceOrder = null,
                                        dateUpload = null,
                                        episodeId = existing._id,
                                        version = null,
                                        isSyncing = 1L,
                                        summary = null,
                                        previewUrl = null,
                                    )
                                    anime_drive_syncQueries.upsertAnimeEntityTimestamp("episode", existing._id, "progress", epOp.updatedAt)
                                }
                            }
                        }

                        if (settings.history) {
                            packet.animeHistory.forEach { hOp ->
                                val anime = animesQueries.getAnimeByUrlAndSource(hOp.parentUrl, hOp.parentSource)
                                    .executeAsOneOrNull() ?: return@forEach
                                val ep = episodesQueries.getEpisodeByUrlAndAnimeId(hOp.itemUrl, anime._id)
                                    .executeAsOneOrNull() ?: return@forEach
                                val existing = animehistoryQueries.getHistoryByEpisodeUrl(ep.url)
                                    .executeAsList().firstOrNull()
                                val mergedLastSeen = max(existing?.last_seen?.time ?: 0L, hOp.lastRead)
                                val mergedDuration = max(existing?.watch_duration ?: 0L, hOp.timeRead)
                                if (mergedLastSeen > 0L) {
                                    animehistoryQueries.upsert(ep._id, Date(mergedLastSeen), mergedDuration)
                                }
                            }
                        }
                    }
                    animesQueries.resetIsSyncing()
                    episodesQueries.resetIsSyncing()
                } finally {
                    anime_drive_syncQueries.setAnimeApplyingRemote(0L)
                }
            }
        }

        // 3. Auxiliary tables, Anki profiles, profile overrides, preferences, and remapped stats
        auxiliaryStore.applyAuxiliary(packets, settings, nowMs)
    }

    override suspend fun resetLocalSyncState() {
        mainHandler.await(inTransaction = true) {
            drive_syncQueries.clearAllOutbox()
            drive_syncQueries.clearAllAppliedDeltas()
            drive_syncQueries.clearAllSyncKv()
            drive_syncQueries.clearAllEntityTimestamps()
        }
        animeHandler.await(inTransaction = true) {
            anime_drive_syncQueries.clearAllAnimeOutbox()
            anime_drive_syncQueries.clearAllAnimeEntityTimestamps()
        }
    }

    companion object {
        const val DOMAIN_MANGA = "manga"
        const val DOMAIN_NOVEL = "novel"
        const val DOMAIN_ANIME = "anime"
    }
}
