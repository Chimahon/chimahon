package chimahon.novel.interactor

import android.app.Application
import chimahon.novel.source.NovelLocalSource
import eu.kanade.tachiyomi.sourcenovel.model.SNNovel
import tachiyomi.domain.novel.model.Novel
import tachiyomi.domain.novel.model.NovelChapterUpdate
import tachiyomi.domain.novel.model.NovelUpdate
import tachiyomi.domain.novel.repository.NovelChapterRepository
import tachiyomi.domain.novel.repository.NovelHistoryRepository
import tachiyomi.domain.novel.repository.NovelRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Database home for imported books (source [Novel.LOCAL_SOURCE_ID]): novel row
 * plus volume rows (1 `.epub` = 1 `novel_chapters` row), so progress, history,
 * updates, and the detail screen work per volume with Manga/Anime parity.
 * Idempotent (upserts by unique keys), never throws.
 */
class RegisterLocalNovelHome(
    private val novelRepository: NovelRepository = Injekt.get(),
    private val novelChapterRepository: NovelChapterRepository = Injekt.get(),
    private val novelHistoryRepository: NovelHistoryRepository = Injekt.get(),
    private val syncNovelChapters: SyncNovelChapters = Injekt.get(),
    private val app: Application = Injekt.get(),
) {

    suspend fun register(stableId: String, ensureFavorite: Boolean = true): Long? = runCatching {
        if (stableId.isBlank()) return@runCatching null
        val source = NovelLocalSource(app.applicationContext)
        val snNovel = source.getNovelDetails(SNNovel(url = NovelLocalSource.novelUrl(stableId)))
        if (snNovel.title.isBlank()) return@runCatching null

        val now = System.currentTimeMillis()
        val existing = novelRepository.getNovelByUrlAndSourceId(snNovel.url, Novel.LOCAL_SOURCE_ID)
            ?: novelRepository.getNovelByLocalFolder(stableId)?.takeIf { it.source == Novel.LOCAL_SOURCE_ID }
        val novelId = if (existing == null) {
            novelRepository.insert(
                Novel.fromSourceNovel(snNovel, Novel.LOCAL_SOURCE_ID).copy(
                    favorite = true,
                    dateAdded = now,
                    lastUpdate = now,
                    initialized = true,
                    isLocal = true,
                    localFolder = stableId,
                    // Cover is re-derived every register; bump the version so
                    // the Coil key (`id;lastModified`) busts stale covers.
                    coverLastModified = now,
                ),
            )
        } else {
            val coverChanged = snNovel.thumbnail_url != existing.thumbnailUrl
            novelRepository.update(
                NovelUpdate(
                    id = existing.id,
                    title = existing.title.ifBlank { snNovel.title },
                    author = existing.author?.takeIf { it.isNotBlank() } ?: snNovel.author,
                    thumbnailUrl = snNovel.thumbnail_url,
                    initialized = true,
                    isLocal = true,
                    localFolder = stableId,
                    // Re-registering (e.g. re-download after a library
                    // delete, which keeps the row unfavorited) must put the
                    // book back in the library, mirroring manga re-add.
                    favorite = if (ensureFavorite) true else existing.favorite,
                    dateAdded = if (existing.dateAdded > 0L) existing.dateAdded else now,
                    coverLastModified = if (coverChanged) now else existing.coverLastModified,
                    // Seed once: never overwrites an EPUB/import lang.
                    lang = snNovel.lang?.takeIf { it.isNotBlank() && existing.lang.isNullOrBlank() },
                ),
            )
            existing.id
        }

        // Preserve reading progress & history when migrating an existing
        // single-EPUB novel from legacy spine rows to a volume chapter row,
        // and clean up any leftover legacy spine rows (even ones with history
        // that SyncNovelChapters deliberately retains for remote sources).
        val existingChapters = novelChapterRepository.getChaptersByNovelId(novelId)
        val legacySpineRows = existingChapters.filterNot { NovelLocalSource.isVolumeChapterUrl(it.url) }
        val existingVolumeRows = existingChapters.filter { NovelLocalSource.isVolumeChapterUrl(it.url) }
        val volumeAlreadyHasProgress = existingVolumeRows.any {
            it.read || it.progress > 0.0 || it.lastPageRead > 0L || it.spineIndex > 0
        }
        val migratedState = legacySpineRows
            .takeIf { it.isNotEmpty() && !volumeAlreadyHasProgress }
            ?.let { rows ->
                val ordered = rows.sortedBy { it.chapterNumber }
                val legacyIds = ordered.map { it.id }.toSet()
                val historyRows = novelHistoryRepository.getHistoryByNovelId(novelId)
                    .filter { it.chapterId in legacyIds }
                val latestHistory = historyRows.maxByOrNull { it.lastRead }
                val totalTimeRead = historyRows.sumOf { it.timeRead }
                val latestRowIndex = latestHistory?.let { h ->
                    ordered.indexOfFirst { it.id == h.chapterId }.takeIf { it >= 0 }
                }
                val furthestIndex = ordered.indexOfLast { it.read || it.progress > 0.0 || it.lastPageRead > 0L }
                val resumeIndex = (latestRowIndex ?: furthestIndex).coerceAtLeast(0)
                val resumeRow = ordered.getOrNull(resumeIndex)
                val resolvedSpineIndex = resumeRow?.chapterNumber?.toInt()?.minus(1)?.takeIf { it >= 0 }
                    ?: resumeIndex
                val maxChars = ordered.maxOfOrNull { it.lastPageRead } ?: 0L
                val allRead = ordered.isNotEmpty() && existingVolumeRows.isEmpty() && ordered.all { it.read }
                LegacySpineProgress(
                    spineIndex = resolvedSpineIndex,
                    progress = resumeRow?.progress ?: 0.0,
                    lastPageRead = maxChars,
                    read = allRead,
                    lastRead = latestHistory?.lastRead ?: 0L,
                    timeRead = totalTimeRead,
                )
            }

        val chapters = source.getChapterList(snNovel)
        val synced = syncNovelChapters.await(novelId, chapters).chapters
        val volumeChapters = synced.filter { NovelLocalSource.isVolumeChapterUrl(it.url) }
        if (migratedState != null) {
            val target = volumeChapters.minByOrNull { it.chapterNumber }
            if (target != null && (migratedState.lastRead > 0L || migratedState.lastPageRead > 0L || migratedState.progress > 0.0 || migratedState.read)) {
                novelChapterRepository.update(
                    NovelChapterUpdate(
                        id = target.id,
                        read = migratedState.read,
                        progress = migratedState.progress,
                        lastPageRead = migratedState.lastPageRead,
                        spineIndex = migratedState.spineIndex,
                    ),
                )
                if (migratedState.lastRead > 0L) {
                    novelHistoryRepository.upsertHistory(
                        chapterId = target.id,
                        lastRead = migratedState.lastRead,
                        timeRead = migratedState.timeRead,
                    )
                }
            }
        }
        if (legacySpineRows.isNotEmpty() && volumeChapters.isNotEmpty()) {
            // Delete legacy spine rows explicitly; ON DELETE CASCADE cleans up
            // their old novel_history entries without touching the volume row.
            legacySpineRows.forEach { novelChapterRepository.deleteChapterById(it.id) }
        }
        val finalCount = if (legacySpineRows.isNotEmpty() && volumeChapters.isNotEmpty()) {
            volumeChapters.size
        } else {
            synced.size
        }
        novelRepository.update(NovelUpdate(id = novelId, totalChapters = finalCount))
        novelId
    }.getOrNull()

    private data class LegacySpineProgress(
        val spineIndex: Int,
        val progress: Double,
        val lastPageRead: Long,
        val read: Boolean,
        val lastRead: Long,
        val timeRead: Long,
    )
}
