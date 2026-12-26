package chimahon.sync.drive

import android.content.Context
import com.canopus.chimareader.data.AnkiStats
import com.canopus.chimareader.data.AnkiStatsStorage
import com.canopus.chimareader.data.MangaStats
import com.canopus.chimareader.data.MangaStatsStorage
import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import tachiyomi.data.DatabaseHandler
import kotlinx.serialization.json.JsonObject
import tachiyomi.data.MemoColumnAdapter
import tachiyomi.data.UpdateStrategyColumnAdapter
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.data.handlers.anime.AnimeDatabaseHandler
import tachiyomi.domain.source.anime.service.AnimeSourceManager
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.manga.repository.CustomMangaRepository
import java.util.Date
import java.util.UUID
import kotlin.math.max

/**
 * Local SQLite + stats bridge for Google Drive delta sync.
 *
 * Isolates all SQLDelight queries and topological merge rules so [DriveSyncEngine]
 * stays purely focused on transport, ordering, and compaction.
 */
interface DriveSyncStore {
    suspend fun getAppliedDeltaSeqs(): Map<String, Long>
    suspend fun hasLocalData(): Boolean = false
    suspend fun clearOutboxUpToSeq(mainMaxSeq: Long, animeMaxSeq: Long)
    suspend fun commitSyncKv(updates: Map<String, String>, nowMs: Long) {}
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
    ): DriveSyncLocalStore.ExportedDelta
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
    private val animeSourceManager: AnimeSourceManager,
    private val customMangaRepository: CustomMangaRepository,
) : DriveSyncStore {
    private val auxiliaryStore = DriveSyncAuxiliaryStore(
        context = context,
        mainHandler = mainHandler,
        animeHandler = animeHandler,
        preferenceStore = preferenceStore,
        sourceManager = sourceManager,
        animeSourceManager = animeSourceManager,
        customMangaRepository = customMangaRepository,
    )
    data class ExportedDelta(
        val packet: DriveDeltaPacket,
        val mainMaxOutboxSeq: Long = 0L,
        val animeMaxOutboxSeq: Long = 0L,
        val pendingKvUpdates: Map<String, String> = emptyMap(),
    )

    override suspend fun getAppliedDeltaSeqs(): Map<String, Long> {
        return mainHandler.awaitList { drive_syncQueries.getAllAppliedDeltas() }
            .associate { it.device_id to it.last_seq }
    }

    override suspend fun hasLocalData(): Boolean {
        val hasMain = mainHandler.await {
            mangasQueries.getFavorites().executeAsList().isNotEmpty() ||
                novelsQueries.getFavorites().executeAsList().isNotEmpty()
        }
        if (hasMain) return true
        return animeHandler.await {
            animesQueries.getFavorites().executeAsList().isNotEmpty()
        }
    }

    suspend fun recordAppliedDelta(deviceId: String, seq: Long, nowMs: Long) {
        mainHandler.await(inTransaction = true) {
            val current = drive_syncQueries.getAppliedDeltaSeq(deviceId).executeAsOneOrNull() ?: 0L
            if (seq > current) {
                drive_syncQueries.upsertAppliedDelta(deviceId, seq, nowMs)
            }
        }
    }

    override suspend fun clearOutboxUpToSeq(mainMaxSeq: Long, animeMaxSeq: Long) {
        if (mainMaxSeq > 0L) {
            mainHandler.await(inTransaction = true) {
                drive_syncQueries.clearOutboxEntriesUpToSeq(mainMaxSeq)
            }
        }
        if (animeMaxSeq > 0L) {
            animeHandler.await(inTransaction = true) {
                anime_drive_syncQueries.clearAnimeOutboxEntriesUpToSeq(animeMaxSeq)
            }
        }
    }

    override suspend fun commitSyncKv(updates: Map<String, String>, nowMs: Long) {
        if (updates.isEmpty()) return
        mainHandler.await(inTransaction = true) {
            updates.forEach { (k, v) ->
                drive_syncQueries.upsertSyncKv(k, v, nowMs)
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
        var mainMaxSeq = 0L
        var animeMaxSeq = 0L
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
            mainMaxSeq = outbox.maxOf { it.seq }

            val byType = outbox.groupBy { it.entity_type }
            byType["manga_track"].orEmpty().forEach { dirtyMangaTrackIds.add(it.local_id) }
            byType["merged_manga"].orEmpty().forEach { dirtyMergedMangaIds.add(it.local_id) }
            byType["flat_metadata"].orEmpty().forEach { dirtyFlatMetadataMangaIds.add(it.local_id) }
            byType["novel_history"].orEmpty().forEach { dirtyNovelHistoryChapterIds.add(it.local_id) }
            byType["manga_excluded_scanlators"].orEmpty().forEach { dirtyMangaScanlatorIds.add(it.local_id) }
            val syncState = drive_syncQueries.getSyncState().executeAsOne()

            if (settings.categories && byType.containsKey("manga_category")) {
                val dirtyCatIds = byType["manga_category"].orEmpty().map { it.local_id }.toSet()
                val catById = categoriesQueries.getCategories().executeAsList().associateBy { it.id }
                val syncRows = drive_syncQueries.getCategorySyncByDomain(DOMAIN_MANGA).executeAsList()
                syncRows.forEach { row ->
                    val isDirty = (row.category_id != null && row.category_id in dirtyCatIds) ||
                        row.deleted_at != null
                    if (!isDirty) return@forEach
                    val live = row.category_id?.let { catById[it] }
                    val ts = if (row.updated_at > 0L) row.updated_at else mainMaxTs
                    mangaCategories.add(
                        DriveCategoryOp(
                            syncId = row.sync_id,
                            name = live?.name ?: row.name,
                            flags = live?.flags ?: 0L,
                            hidden = (live?.hidden ?: 0L) != 0L,
                            updatedAt = ts,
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
                    val lastReadMs = h?.last_read?.time ?: 0L
                    if (lastReadMs == 0L) {
                        drive_syncQueries.upsertEntityTimestamp("history", ch._id, "reset", entry.updated_at)
                    }
                    mangaHistory.add(
                        DriveHistoryOp(
                            parentSource = m.source,
                            parentUrl = m.url,
                            itemUrl = ch.url,
                            lastRead = lastReadMs,
                            timeRead = h?.time_read ?: 0L,
                            updatedAt = entry.updated_at,
                        ),
                    )
                }
            }

            if (settings.novels) {
                val novelCats = novel_categoriesQueries.getNovelCategories().executeAsList()
                val novelCatById = novelCats.associateBy { it._id }
                val novelSyncRows = drive_syncQueries.getCategorySyncByDomain(DOMAIN_NOVEL).executeAsList()
                val novelSyncByLocalId = novelSyncRows
                    .filter { it.category_id != null && it.deleted_at == null }
                    .associate { it.category_id!! to it.sync_id }

                if (settings.categories && byType.containsKey("novel_category")) {
                    val dirtyCatIds = byType["novel_category"].orEmpty().map { it.local_id }.toSet()
                    novelSyncRows.forEach { row ->
                        val isDirty = (row.category_id != null && row.category_id in dirtyCatIds) ||
                            row.deleted_at != null
                        if (!isDirty) return@forEach
                        val live = row.category_id?.let { novelCatById[it] }
                        val ts = if (row.updated_at > 0L) row.updated_at else mainMaxTs
                        novelCategories.add(
                            DriveCategoryOp(
                                syncId = row.sync_id,
                                name = live?.name ?: row.name,
                                flags = live?.flags ?: 0L,
                                hidden = (live?.hidden ?: 0L) != 0L,
                                updatedAt = ts,
                                deletedAt = if (live == null) row.deleted_at else null,
                            ),
                        )
                    }
                }

                if (settings.categories && byType.containsKey("novel_category_order")) {
                    val orderedIds = novelCats.filter { it._id > 0L }.sortedBy { it.order }
                        .mapNotNull { novelSyncByLocalId[it._id] }
                    novelCategoryOrder = DriveCategoryOrderOp(
                        orderedSyncIds = orderedIds,
                        updatedAt = max(syncState.novel_categories_order_updated_at, mainMaxTs),
                    )
                }

                val dirtyNovelIds = (byType["novel"].orEmpty() + byType["novel_categories_link"].orEmpty())
                    .map { it.local_id }
                    .distinct()
                dirtyNovelIds.forEach { novelId ->
                    val n = novelsQueries.getNovelById(novelId).executeAsOneOrNull() ?: return@forEach
                    val metaTs = drive_syncQueries.getEntityTimestamp("novel", novelId, "meta")
                        .executeAsOneOrNull() ?: max(n.last_modified_at * 1000L, mainMaxTs)
                    val favTs = (n.favorite_modified_at ?: 0L).let { if (it > 0L) it * 1000L else metaTs }
                    novels.add(
                        DriveNovelOp(
                            source = n.source,
                            url = n.url,
                            title = n.title,
                            author = n.author,
                            description = n.description,
                            thumbnailUrl = n.thumbnail_url,
                            favorite = n.favorite != 0L,
                            favoriteUpdatedAt = favTs,
                            notes = n.notes,
                            chapterSortMode = n.chapter_sort_mode,
                            chapterSortDescending = n.chapter_sort_descending != 0L,
                            isLocal = n.is_local != 0L,
                            updatedAt = max(metaTs, n.last_modified_at * 1000L),
                            localFolder = n.local_folder,
                            lang = n.lang,
                            artist = n.artist,
                            genre = n.genre,
                            status = n.status,
                            dateAdded = n.date_added,
                            totalChapters = n.total_chapters,
                        ),
                    )
                    if (settings.categories) {
                        val catIds = novel_categoriesQueries.getNovelCategoriesByNovelId(n._id).executeAsList()
                            .filter { it.id > 0L }
                            .mapNotNull { novelSyncByLocalId[it.id] }
                        val linkTs = drive_syncQueries.getEntityTimestamp("novel", n._id, "categories")
                            .executeAsOneOrNull() ?: mainMaxTs
                        novelCategoryLinks.add(DriveEntryCategoriesOp(n.source, n.url, catIds, linkTs))
                    }
                }

                if (settings.chapters) {
                    byType["novel_chapter"].orEmpty().forEach { entry ->
                        val ch = novel_chaptersQueries.getChapterById(entry.local_id).executeAsOneOrNull() ?: return@forEach
                        val n = novelsQueries.getNovelById(ch.novel_id).executeAsOneOrNull() ?: return@forEach
                        val ts = drive_syncQueries.getEntityTimestamp("novel_chapter", ch._id, "progress")
                            .executeAsOneOrNull() ?: max(ch.last_modified_at * 1000L, entry.updated_at)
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
                                updatedAt = ts,
                                spineIndex = ch.spine_index,
                                totalCharacters = ch.total_characters,
                            ),
                        )
                    }
                }

                byType["novel_highlight"].orEmpty().forEach { entry ->
                    val hl = novel_highlightsQueries.getHighlightById(entry.local_id).executeAsOneOrNull() ?: return@forEach
                    val n = novelsQueries.getNovelById(hl.novel_id).executeAsOneOrNull() ?: return@forEach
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
                            updatedAt = max(hl.updated_at, entry.updated_at),
                            deleted = hl.deleted != 0L,
                        ),
                    )
                }

                byType["novel_reading_stats"].orEmpty().forEach { entry ->
                    val st = drive_syncQueries.getNovelStatById(entry.local_id).executeAsOneOrNull() ?: return@forEach
                    val n = novelsQueries.getNovelById(st.novel_id).executeAsOneOrNull() ?: return@forEach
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
                animeMaxSeq = outbox.maxOf { it.seq }

                val byType = outbox.groupBy { it.entity_type }
                byType["anime_track"].orEmpty().forEach { dirtyAnimeTrackIds.add(it.local_id) }
                byType["merged_anime"].orEmpty().forEach { dirtyMergedAnimeIds.add(it.local_id) }
                byType["anime_excluded_scanlators"].orEmpty().forEach { dirtyAnimeScanlatorIds.add(it.local_id) }
                val syncState = anime_drive_syncQueries.getAnimeSyncState().executeAsOne()

                if (settings.categories && byType.containsKey("anime_category")) {
                    val dirtyCatIds = byType["anime_category"].orEmpty().map { it.local_id }.toSet()
                    val catById = categoriesQueries.getCategories().executeAsList().associateBy { it.id }
                    anime_drive_syncQueries.getAllAnimeCategorySync().executeAsList().forEach { row ->
                        val isDirty = (row.category_id != null && row.category_id in dirtyCatIds) ||
                            row.deleted_at != null
                        if (!isDirty) return@forEach
                        val live = row.category_id?.let { catById[it] }
                        val ts = if (row.updated_at > 0L) row.updated_at else animeMaxTs
                        animeCategories.add(
                            DriveCategoryOp(
                                syncId = row.sync_id,
                                name = live?.name ?: row.name,
                                flags = live?.flags ?: 0L,
                                hidden = (live?.hidden ?: 0L) != 0L,
                                updatedAt = ts,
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
                        val lastSeenMs = h?.last_seen?.time ?: 0L
                        if (lastSeenMs == 0L) {
                            anime_drive_syncQueries.upsertAnimeEntityTimestamp("anime_history", ep._id, "reset", entry.updated_at)
                        }
                        animeHistory.add(
                            DriveHistoryOp(
                                parentSource = a.source,
                                parentUrl = a.url,
                                itemUrl = ep.url,
                                lastRead = lastSeenMs,
                                timeRead = h?.watch_duration ?: 0L,
                                updatedAt = entry.updated_at,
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

        return ExportedDelta(
            packet = packet,
            mainMaxOutboxSeq = mainMaxSeq,
            animeMaxOutboxSeq = animeMaxSeq,
            pendingKvUpdates = aux.pendingKvUpdates,
        )
    }

    /**
     * Exports a complete snapshot of local library state for first-device bootstrap or compaction.
     */
    override suspend fun exportFullSnapshot(
        deviceId: String,
        seq: Long,
        nowMs: Long,
        settings: SyncSettings,
    ): ExportedDelta {
        ensureCategorySyncIds(nowMs)

        var mainMaxSeq = 0L
        var animeMaxSeq = 0L
        val mangaCategories = mutableListOf<DriveCategoryOp>()
        var mangaCategoryOrder: DriveCategoryOrderOp? = null
        val mangas = mutableListOf<DriveMangaOp>()
        val mangaCategoryLinks = mutableListOf<DriveEntryCategoriesOp>()
        val chapters = mutableListOf<DriveChapterOp>()
        val mangaHistory = mutableListOf<DriveHistoryOp>()

        mainHandler.await(inTransaction = true) {
            mainMaxSeq = drive_syncQueries.getAllOutboxEntries().executeAsList().maxOfOrNull { it.seq } ?: 0L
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
                drive_syncQueries.getSyncableMangas().executeAsList().forEach { m ->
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
                            .forEach { ch ->
                                val explicitTs = drive_syncQueries.getEntityTimestamp("chapter", ch._id, "progress")
                                    .executeAsOneOrNull()
                                if (!ch.read && !ch.bookmark && ch.last_page_read <= 0L && ch.memo.isEmpty() && explicitTs == null) {
                                    return@forEach
                                }
                                val chTs = explicitTs ?: (ch.last_modified_at * 1000L)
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
                    if (settings.history) {
                        chaptersQueries.getChaptersByMangaId(m._id, 0L, 0L, 0L).executeAsList().forEach { ch ->
                            val h = historyQueries.getHistoryByChapterUrl(m._id, ch.url).executeAsList().firstOrNull()
                            val resetTs = drive_syncQueries.getEntityTimestamp("history", ch._id, "reset").executeAsOneOrNull() ?: 0L
                            val lastReadMs = h?.last_read?.time ?: 0L
                            if (lastReadMs > 0L || resetTs > 0L) {
                                mangaHistory.add(
                                    DriveHistoryOp(
                                        parentSource = m.source,
                                        parentUrl = m.url,
                                        itemUrl = ch.url,
                                        lastRead = lastReadMs,
                                        timeRead = h?.time_read ?: 0L,
                                        updatedAt = max(lastReadMs, resetTs),
                                    ),
                                )
                            }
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
                animeMaxSeq = anime_drive_syncQueries.getAllAnimeOutboxEntries().executeAsList().maxOfOrNull { it.seq } ?: 0L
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
                anime_drive_syncQueries.getSyncableAnimes().executeAsList().forEach { a ->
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
                        .forEach { ep ->
                            val explicitTs = anime_drive_syncQueries.getAnimeEntityTimestamp("episode", ep._id, "progress")
                                .executeAsOneOrNull()
                            if (!ep.seen && !ep.bookmark && !ep.fillermark && ep.last_second_seen <= 0L && explicitTs == null) {
                                return@forEach
                            }
                            val epTs = explicitTs ?: (ep.last_modified_at * 1000L)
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
                        val resetTs = anime_drive_syncQueries.getAnimeEntityTimestamp("anime_history", ep._id, "reset").executeAsOneOrNull() ?: 0L
                        val lastSeenMs = h?.last_seen?.time ?: 0L
                        if (lastSeenMs > 0L || resetTs > 0L) {
                            animeHistory.add(
                                DriveHistoryOp(
                                    parentSource = a.source,
                                    parentUrl = a.url,
                                    itemUrl = ep.url,
                                    lastRead = lastSeenMs,
                                    timeRead = h?.watch_duration ?: 0L,
                                    updatedAt = max(lastSeenMs, resetTs),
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
                                hidden = (live?.hidden ?: 0L) != 0L,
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

                val syncableNovels = drive_syncQueries.getSyncableNovels().executeAsList()
                syncableNovels.forEach { n ->
                    val metaTs = drive_syncQueries.getEntityTimestamp("novel", n._id, "meta")
                        .executeAsOneOrNull() ?: (n.last_modified_at * 1000L)
                    val favTs = (n.favorite_modified_at ?: 0L).let { if (it > 0L) it * 1000L else metaTs }
                    novels.add(
                        DriveNovelOp(
                            source = n.source,
                            url = n.url,
                            title = n.title,
                            author = n.author,
                            description = n.description,
                            thumbnailUrl = n.thumbnail_url,
                            favorite = n.favorite != 0L,
                            favoriteUpdatedAt = favTs,
                            notes = n.notes,
                            chapterSortMode = n.chapter_sort_mode,
                            chapterSortDescending = n.chapter_sort_descending != 0L,
                            isLocal = n.is_local != 0L,
                            updatedAt = max(metaTs, n.last_modified_at * 1000L),
                            localFolder = n.local_folder,
                            lang = n.lang,
                            artist = n.artist,
                            genre = n.genre,
                            status = n.status,
                            dateAdded = n.date_added,
                            totalChapters = n.total_chapters,
                        ),
                    )
                    if (settings.categories) {
                        val catIds = novel_categoriesQueries.getNovelCategoriesByNovelId(n._id).executeAsList()
                            .filter { it.id > 0L }
                            .mapNotNull { novelSyncByLocalId[it.id] }
                        val linkTs = drive_syncQueries.getEntityTimestamp("novel", n._id, "categories")
                            .executeAsOneOrNull() ?: max(metaTs, n.last_modified_at * 1000L)
                        novelCategoryLinks.add(DriveEntryCategoriesOp(n.source, n.url, catIds, linkTs))
                    }

                    if (settings.chapters) {
                        novel_chaptersQueries.getChaptersByNovelId(n._id).executeAsList()
                            .forEach { ch ->
                                val explicitTs = drive_syncQueries.getEntityTimestamp("novel_chapter", ch._id, "progress")
                                    .executeAsOneOrNull()
                                if (ch.read == 0L && ch.bookmark == 0L && ch.last_page_read <= 0L && ch.progress <= 0.0 && explicitTs == null) {
                                    return@forEach
                                }
                                val chTs = explicitTs ?: (ch.last_modified_at * 1000L)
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
                                        updatedAt = max(chTs, ch.last_modified_at * 1000L),
                                        spineIndex = ch.spine_index,
                                        totalCharacters = ch.total_characters,
                                    ),
                                )
                            }
                    }

                    novel_highlightsQueries.getHighlightsByNovelIdIncludingDeleted(n._id).executeAsList().forEach { hl ->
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

        val snapshotPacket = DriveDeltaPacket(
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
        return ExportedDelta(
            packet = snapshotPacket,
            mainMaxOutboxSeq = mainMaxSeq,
            animeMaxOutboxSeq = animeMaxSeq,
            pendingKvUpdates = aux.pendingKvUpdates,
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
                                if (existingSync?.category_id == null && existingCatId != null && existingCatId > 0L) {
                                    drive_syncQueries.deleteCategorySyncByLocalId(DOMAIN_MANGA, existingCatId)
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
                                if (op.favoriteUpdatedAt > 0L) {
                                    drive_syncQueries.setMangaFavoriteModifiedAt(op.favoriteUpdatedAt / 1000L, insertedId)
                                }
                            } else {
                                val localFavTs = existing.favorite_modified_at?.times(1000L) ?: 0L
                                val localMetaTs = drive_syncQueries.getEntityTimestamp("manga", existing._id, "meta")
                                    .executeAsOneOrNull() ?: (existing.last_modified_at * 1000L)
                                val useRemoteFav = op.favoriteUpdatedAt >= localFavTs
                                val newFav = if (useRemoteFav) op.favorite else existing.favorite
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
                                        memo = if (useRemoteMeta) (op.memo ?: "{}").encodeToByteArray() else null,
                                    )
                                    if (useRemoteMeta) {
                                        drive_syncQueries.upsertEntityTimestamp("manga", existing._id, "meta", op.updatedAt)
                                    }
                                }
                                if (useRemoteFav && op.favoriteUpdatedAt > localFavTs) {
                                    drive_syncQueries.setMangaFavoriteModifiedAt(op.favoriteUpdatedAt / 1000L, existing._id)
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
                                        memo = (chOp.memo ?: "{}").encodeToByteArray(),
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
                            val localLastRead = existing?.last_read?.time ?: 0L
                            val localResetTs = drive_syncQueries.getEntityTimestamp("history", ch._id, "reset")
                                .executeAsOneOrNull() ?: 0L
                            val mergedTimeRead = max(existing?.time_read ?: 0L, hOp.timeRead)
                            if (hOp.lastRead == 0L && hOp.updatedAt > 0L) {
                                if (hOp.updatedAt >= max(localLastRead, localResetTs)) {
                                    if (existing != null) {
                                        historyQueries.upsert(ch._id, Date(0L), mergedTimeRead)
                                    }
                                    drive_syncQueries.upsertEntityTimestamp("history", ch._id, "reset", hOp.updatedAt)
                                }
                            } else if (hOp.lastRead > 0L && hOp.lastRead >= localResetTs) {
                                val mergedLastRead = max(localLastRead, hOp.lastRead)
                                historyQueries.upsert(ch._id, Date(mergedLastRead), mergedTimeRead)
                            }
                        }
                    }

                    if (settings.novels) {
                        if (settings.categories) {
                            packet.novelCategories.forEach { op ->
                                val existingSync = drive_syncQueries.getCategorySyncBySyncId(DOMAIN_NOVEL, op.syncId)
                                    .executeAsOneOrNull()
                                if (existingSync != null && existingSync.updated_at > op.updatedAt) {
                                    return@forEach
                                }
                                if (op.deletedAt != null) {
                                    existingSync?.category_id?.let { localId ->
                                        if (localId > 0L) novel_categoriesQueries.deleteNovelCategory(localId)
                                    }
                                    drive_syncQueries.upsertCategorySync(
                                        domain = DOMAIN_NOVEL,
                                        syncId = op.syncId,
                                        categoryId = null,
                                        name = op.name,
                                        updatedAt = op.updatedAt,
                                        deletedAt = op.deletedAt,
                                    )
                                } else {
                                    val existingCatId = existingSync?.category_id
                                        ?: novel_categoriesQueries.getNovelCategories().executeAsList()
                                            .firstOrNull { it._id > 0L && it.name == op.name }?._id
                                    val localCatId = if (existingCatId != null && existingCatId > 0L) {
                                        novel_categoriesQueries.updateNovelCategory(
                                            name = op.name,
                                            order = null,
                                            flags = op.flags,
                                            hidden = if (op.hidden) 1L else 0L,
                                            categoryId = existingCatId,
                                        )
                                        existingCatId
                                    } else {
                                        val nextOrder = (novel_categoriesQueries.getNovelCategories().executeAsList()
                                            .maxOfOrNull { it.order } ?: -1L) + 1L
                                        novel_categoriesQueries.insertNovelCategory(
                                            name = op.name,
                                            order = nextOrder,
                                            flags = op.flags,
                                            hidden = if (op.hidden) 1L else 0L,
                                        )
                                        novel_categoriesQueries.selectLastInsertedNovelCategoryId().executeAsOne()
                                    }
                                    if (existingSync?.category_id == null && existingCatId != null && existingCatId > 0L) {
                                        drive_syncQueries.deleteCategorySyncByLocalId(DOMAIN_NOVEL, existingCatId)
                                    }
                                    drive_syncQueries.upsertCategorySync(
                                        domain = DOMAIN_NOVEL,
                                        syncId = op.syncId,
                                        categoryId = localCatId,
                                        name = op.name,
                                        updatedAt = op.updatedAt,
                                        deletedAt = null,
                                    )
                                }
                            }

                            packet.novelCategoryOrder?.let { orderOp ->
                                val localOrderTs = drive_syncQueries.getSyncState().executeAsOne()
                                    .novel_categories_order_updated_at
                                if (orderOp.updatedAt >= localOrderTs && orderOp.orderedSyncIds.isNotEmpty()) {
                                    val syncByUuid = drive_syncQueries.getCategorySyncByDomain(DOMAIN_NOVEL)
                                        .executeAsList()
                                        .filter { it.category_id != null && it.deleted_at == null }
                                        .associateBy { it.sync_id }
                                    val assigned = linkedSetOf<Long>()
                                    var idx = 0L
                                    orderOp.orderedSyncIds.forEach { uuid ->
                                        val localId = syncByUuid[uuid]?.category_id ?: return@forEach
                                        if (localId > 0L && assigned.add(localId)) {
                                            novel_categoriesQueries.updateNovelCategory(
                                                name = null,
                                                order = idx++,
                                                flags = null,
                                                hidden = null,
                                                categoryId = localId,
                                            )
                                        }
                                    }
                                    novel_categoriesQueries.getNovelCategories().executeAsList()
                                        .filter { it._id > 0L && it._id !in assigned }
                                        .forEach { cat ->
                                            novel_categoriesQueries.updateNovelCategory(
                                                name = null,
                                                order = idx++,
                                                flags = null,
                                                hidden = null,
                                                categoryId = cat._id,
                                            )
                                        }
                                    drive_syncQueries.setNovelCategoriesOrderUpdatedAt(orderOp.updatedAt)
                                }
                            }
                        }

                        packet.novels.forEach { op ->
                            val existing = novelsQueries.getNovelByUrlAndSource(op.url, op.source)
                                .executeAsOneOrNull()
                            if (existing == null) {
                                novelsQueries.insert(
                                    source = op.source,
                                    url = op.url,
                                    title = op.title,
                                    artist = op.artist,
                                    author = op.author,
                                    description = op.description,
                                    genre = op.genre,
                                    status = op.status,
                                    thumbnailUrl = op.thumbnailUrl,
                                    favorite = if (op.favorite) 1L else 0L,
                                    lastUpdate = 0L,
                                    nextUpdate = 0L,
                                    initialized = if (op.isLocal) 1L else 0L,
                                    coverLastModified = 0L,
                                    dateAdded = op.dateAdded,
                                    totalChapters = op.totalChapters,
                                    version = 0L,
                                    notes = op.notes,
                                    isLocal = if (op.isLocal) 1L else 0L,
                                    localFolder = op.localFolder,
                                    chapterSortMode = op.chapterSortMode,
                                    chapterSortDescending = if (op.chapterSortDescending) 1L else 0L,
                                    chapterFilterUnread = 0L,
                                    chapterFilterBookmarked = 0L,
                                    lang = op.lang,
                                )
                                val insertedId = novelsQueries.selectLastInsertedRowId().executeAsOne()
                                drive_syncQueries.upsertEntityTimestamp("novel", insertedId, "meta", op.updatedAt)
                                if (op.favoriteUpdatedAt > 0L) {
                                    drive_syncQueries.setNovelFavoriteModifiedAt(op.favoriteUpdatedAt / 1000L, insertedId)
                                }
                            } else {
                                val localFavTs = existing.favorite_modified_at?.times(1000L) ?: 0L
                                val localMetaTs = drive_syncQueries.getEntityTimestamp("novel", existing._id, "meta")
                                    .executeAsOneOrNull() ?: (existing.last_modified_at * 1000L)
                                val existingFav = existing.favorite != 0L
                                val useRemoteFav = op.favoriteUpdatedAt >= localFavTs
                                val newFav = if (useRemoteFav) op.favorite else existingFav
                                val useRemoteMeta = op.updatedAt >= localMetaTs
                                if (newFav != existingFav || useRemoteMeta) {
                                    novelsQueries.update(
                                        source = null,
                                        url = null,
                                        title = if (useRemoteMeta && op.title.isNotBlank()) op.title else null,
                                        artist = if (useRemoteMeta) op.artist else null,
                                        author = if (useRemoteMeta) op.author else null,
                                        description = if (useRemoteMeta) op.description else null,
                                        genre = if (useRemoteMeta) op.genre else null,
                                        status = if (useRemoteMeta && op.status != 0L) op.status else null,
                                        thumbnailUrl = if (useRemoteMeta) op.thumbnailUrl else null,
                                        favorite = if (newFav) 1L else 0L,
                                        lastUpdate = null,
                                        nextUpdate = null,
                                        initialized = null,
                                        coverLastModified = null,
                                        dateAdded = null,
                                        totalChapters = if (useRemoteMeta && op.totalChapters > existing.total_chapters) op.totalChapters else null,
                                        fetchInterval = null,
                                        version = null,
                                        notes = if (useRemoteMeta) op.notes else null,
                                        isLocal = if (useRemoteMeta) (if (op.isLocal) 1L else 0L) else null,
                                        localFolder = if (useRemoteMeta) op.localFolder else null,
                                        chapterSortMode = if (useRemoteMeta) op.chapterSortMode else null,
                                        chapterSortDescending = if (useRemoteMeta) (if (op.chapterSortDescending) 1L else 0L) else null,
                                        chapterFilterUnread = null,
                                        chapterFilterBookmarked = null,
                                        lang = if (useRemoteMeta) op.lang else null,
                                        novelId = existing._id,
                                    )
                                    if (useRemoteMeta) {
                                        drive_syncQueries.upsertEntityTimestamp("novel", existing._id, "meta", op.updatedAt)
                                    }
                                }
                                if (useRemoteFav && op.favoriteUpdatedAt > localFavTs) {
                                    drive_syncQueries.setNovelFavoriteModifiedAt(op.favoriteUpdatedAt / 1000L, existing._id)
                                }
                            }
                        }

                        if (settings.categories) {
                            val syncByUuid = drive_syncQueries.getCategorySyncByDomain(DOMAIN_NOVEL)
                                .executeAsList()
                                .filter { it.category_id != null && it.deleted_at == null }
                                .associateBy { it.sync_id }
                            packet.novelCategoryLinks.forEach { linkOp ->
                                val novel = novelsQueries.getNovelByUrlAndSource(linkOp.url, linkOp.source)
                                    .executeAsOneOrNull() ?: return@forEach
                                val localCatTs = drive_syncQueries.getEntityTimestamp("novel", novel._id, "categories")
                                    .executeAsOneOrNull() ?: 0L
                                if (linkOp.updatedAt >= localCatTs) {
                                    val resolvedCatIds = linkOp.categorySyncIds
                                        .mapNotNull { syncByUuid[it]?.category_id }
                                        .distinct()
                                    novel_categoriesQueries.deleteNovelsCategoriesByNovelId(novel._id)
                                    resolvedCatIds.forEach { catId ->
                                        novel_categoriesQueries.insertNovelsCategories(novel._id, catId)
                                    }
                                    drive_syncQueries.upsertEntityTimestamp(
                                        "novel",
                                        novel._id,
                                        "categories",
                                        linkOp.updatedAt,
                                    )
                                }
                            }
                        }

                        if (settings.chapters) {
                            packet.novelChapters.forEach { chOp ->
                                val novel = novelsQueries.getNovelByUrlAndSource(chOp.novelUrl, chOp.novelSource)
                                    .executeAsOneOrNull() ?: return@forEach
                                val existing = novel_chaptersQueries.getChapterByUrlAndNovelId(chOp.url, novel._id)
                                    .executeAsOneOrNull()
                                if (existing == null) {
                                    novel_chaptersQueries.insert(
                                        novelId = novel._id,
                                        url = chOp.url,
                                        name = chOp.name,
                                        scanlator = null,
                                        read = if (chOp.read) 1L else 0L,
                                        bookmark = if (chOp.bookmark) 1L else 0L,
                                        lastPageRead = chOp.lastPageRead,
                                        chapterNumber = chOp.chapterNumber.toDouble(),
                                        sourceOrder = chOp.sourceOrder,
                                        dateFetch = 0L,
                                        dateUpload = 0L,
                                        version = 0L,
                                        progress = chOp.progress,
                                        spineIndex = chOp.spineIndex,
                                        totalCharacters = chOp.totalCharacters,
                                    )
                                    val insertedId = novel_chaptersQueries.selectLastInsertedRowId().executeAsOne()
                                    drive_syncQueries.upsertEntityTimestamp("novel_chapter", insertedId, "progress", chOp.updatedAt)
                                } else {
                                    val localTs = drive_syncQueries.getEntityTimestamp("novel_chapter", existing._id, "progress")
                                        .executeAsOneOrNull() ?: (existing.last_modified_at * 1000L)
                                    if (chOp.updatedAt >= localTs) {
                                        novel_chaptersQueries.update(
                                            novelId = null,
                                            url = null,
                                            name = null,
                                            scanlator = null,
                                            read = if (chOp.read) 1L else 0L,
                                            bookmark = if (chOp.bookmark) 1L else 0L,
                                            lastPageRead = chOp.lastPageRead,
                                            chapterNumber = null,
                                            sourceOrder = null,
                                            dateFetch = null,
                                            dateUpload = null,
                                            version = null,
                                            progress = chOp.progress,
                                            spineIndex = chOp.spineIndex,
                                            totalCharacters = chOp.totalCharacters.takeIf { it > 0L },
                                            chapterId = existing._id,
                                        )
                                        drive_syncQueries.upsertEntityTimestamp("novel_chapter", existing._id, "progress", chOp.updatedAt)
                                    }
                                }
                            }
                        }

                        if (packet.novelHighlights.isNotEmpty()) {
                            packet.novelHighlights.groupBy { it.novelSource to it.novelUrl }.forEach { (key, ops) ->
                                val novel = novelsQueries.getNovelByUrlAndSource(key.second, key.first)
                                    .executeAsOneOrNull() ?: return@forEach
                                val existingByKey = novel_highlightsQueries
                                    .getHighlightsByNovelIdIncludingDeleted(novel._id)
                                    .executeAsList()
                                    .associateByTo(mutableMapOf()) {
                                        listOf<Any>(it.chapter_url, it.spine, it.begin, it.end, it.text)
                                    }
                                ops.forEach { op ->
                                    val hlKey = listOf<Any>(op.chapterUrl, op.spine, op.begin, op.end, op.text)
                                    val existing = existingByKey[hlKey]
                                    if (existing == null) {
                                        novel_highlightsQueries.insert(
                                            novelId = novel._id,
                                            chapterUrl = op.chapterUrl,
                                            spine = op.spine,
                                            begin = op.begin,
                                            end = op.end,
                                            text = op.text,
                                            color = op.color,
                                            createdAt = op.createdAt,
                                            updatedAt = op.updatedAt,
                                            version = 0L,
                                            deleted = if (op.deleted) 1L else 0L,
                                        )
                                        val insertedId = novel_highlightsQueries.selectLastInsertedRowId().executeAsOne()
                                        novel_highlightsQueries.getHighlightById(insertedId).executeAsOneOrNull()?.let {
                                            existingByKey[hlKey] = it
                                        }
                                    } else if (op.updatedAt > existing.updated_at) {
                                        novel_highlightsQueries.update(
                                            chapterUrl = null,
                                            spine = null,
                                            begin = null,
                                            end = null,
                                            text = null,
                                            color = op.color,
                                            updatedAt = op.updatedAt,
                                            version = null,
                                            deleted = if (op.deleted) 1L else 0L,
                                            id = existing._id,
                                        )
                                    }
                                }
                            }
                        }

                        packet.novelStats.forEach { st ->
                            val novel = novelsQueries.getNovelByUrlAndSource(st.novelUrl, st.novelSource)
                                .executeAsOneOrNull() ?: return@forEach
                            drive_syncQueries.upsertNovelReadingStatsMax(
                                novelId = novel._id,
                                dateKey = st.dateKey,
                                charactersRead = st.charactersRead,
                                readingTime = st.readingTime.toDouble(),
                                completedBook = if (st.completedBook) 1L else null,
                            )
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
                                    if (existingSync?.category_id == null && existingCatId != null && existingCatId > 0L) {
                                        anime_drive_syncQueries.deleteAnimeCategorySyncByLocalId(existingCatId)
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
                            if (existing == null) {
                                animesQueries.insert(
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
                                    episodeFlags = op.episodeFlags,
                                    coverLastModified = 0L,
                                    dateAdded = op.dateAdded,
                                    updateStrategy = UpdateStrategy.ALWAYS_UPDATE,
                                    calculateInterval = 0L,
                                    version = 0L,
                                    fetchType = FetchType.entries.getOrNull(op.fetchType.toInt()) ?: FetchType.Episodes,
                                    parentId = resolvedParentId,
                                    seasonFlags = op.seasonFlags,
                                    seasonNumber = op.seasonNumber,
                                    seasonSourceOrder = op.seasonSourceOrder,
                                    backgroundUrl = null,
                                    backgroundLastModified = 0L,
                                )
                                val insertedId = animesQueries.selectLastInsertedRowId().executeAsOne()
                                anime_drive_syncQueries.upsertAnimeEntityTimestamp("anime", insertedId, "meta", op.updatedAt)
                                if (op.favoriteUpdatedAt > 0L) {
                                    anime_drive_syncQueries.setAnimeFavoriteModifiedAt(op.favoriteUpdatedAt / 1000L, insertedId)
                                }
                            } else {
                                val localFavTs = existing.favorite_modified_at?.times(1000L) ?: 0L
                                val localMetaTs = anime_drive_syncQueries.getAnimeEntityTimestamp("anime", existing._id, "meta")
                                    .executeAsOneOrNull() ?: (existing.last_modified_at * 1000L)
                                val useRemoteFav = op.favoriteUpdatedAt >= localFavTs
                                val newFav = if (useRemoteFav) op.favorite else existing.favorite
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
                                        fetchType = if (useRemoteMeta) op.fetchType else null,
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
                                if (useRemoteFav && op.favoriteUpdatedAt > localFavTs) {
                                    anime_drive_syncQueries.setAnimeFavoriteModifiedAt(op.favoriteUpdatedAt / 1000L, existing._id)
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
                            if (existing == null) {
                                episodesQueries.insert(
                                    animeId = anime._id,
                                    url = epOp.url,
                                    name = epOp.name,
                                    scanlator = epOp.scanlator,
                                    seen = epOp.seen,
                                    bookmark = epOp.bookmark,
                                    lastSecondSeen = epOp.lastSecondSeen,
                                    totalSeconds = epOp.totalSeconds,
                                    episodeNumber = epOp.episodeNumber.toDouble(),
                                    sourceOrder = epOp.sourceOrder,
                                    dateFetch = epOp.dateFetch,
                                    dateUpload = epOp.dateUpload,
                                    version = 0L,
                                    summary = null,
                                    previewUrl = null,
                                    fillermark = epOp.fillermark,
                                )
                                val insertedId = episodesQueries.selectLastInsertedRowId().executeAsOne()
                                anime_drive_syncQueries.upsertAnimeEntityTimestamp("episode", insertedId, "progress", epOp.updatedAt)
                            } else {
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
                                val localLastSeen = existing?.last_seen?.time ?: 0L
                                val localResetTs = anime_drive_syncQueries.getAnimeEntityTimestamp("anime_history", ep._id, "reset")
                                    .executeAsOneOrNull() ?: 0L
                                val mergedDuration = max(existing?.watch_duration ?: 0L, hOp.timeRead)
                                if (hOp.lastRead == 0L && hOp.updatedAt > 0L) {
                                    if (hOp.updatedAt >= max(localLastSeen, localResetTs)) {
                                        if (existing != null) {
                                            animehistoryQueries.upsert(ep._id, Date(0L), mergedDuration)
                                        }
                                        anime_drive_syncQueries.upsertAnimeEntityTimestamp("anime_history", ep._id, "reset", hOp.updatedAt)
                                    }
                                } else if (hOp.lastRead > 0L && hOp.lastRead >= localResetTs) {
                                    val mergedLastSeen = max(localLastSeen, hOp.lastRead)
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

        // 4. Mark packets as applied ONLY after Main DB, Anime DB, and Auxiliary Store all succeed
        mainHandler.await(inTransaction = true) {
            packets.forEach { packet ->
                if (packet.deviceId.isNotBlank() && packet.seq > 0L) {
                    val currentSeq = drive_syncQueries.getAppliedDeltaSeq(packet.deviceId)
                        .executeAsOneOrNull() ?: 0L
                    if (packet.seq > currentSeq) {
                        drive_syncQueries.upsertAppliedDelta(packet.deviceId, packet.seq, nowMs)
                    }
                }
            }
        }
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
