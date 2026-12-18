package eu.kanade.tachiyomi.data.backup.restore.restorers

import android.content.Context
import chimahon.novel.data.BookStorage
import chimahon.novel.data.NovelCategory
import chimahon.novel.interactor.RegisterLocalNovelHome
import eu.kanade.tachiyomi.data.backup.models.BackupNovel
import eu.kanade.tachiyomi.data.backup.models.BackupNovelCategory
import eu.kanade.tachiyomi.data.backup.models.BackupNovelHistory
import eu.kanade.tachiyomi.data.backup.models.BackupStatEntry
import eu.kanade.tachiyomi.data.backup.models.toNovelChapter
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.novel.model.Novel
import tachiyomi.domain.novel.model.NovelChapterUpdate
import tachiyomi.domain.novel.model.NovelUpdate
import tachiyomi.domain.novel.repository.NovelCategoryRepository
import tachiyomi.domain.novel.repository.NovelChapterRepository
import tachiyomi.domain.novel.repository.NovelHistoryRepository
import tachiyomi.domain.novel.repository.NovelReadingStatsRepository
import tachiyomi.domain.novel.repository.NovelRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class NovelRestorer(
    private val context: Context,
) {

    suspend fun restore(
        backupNovels: List<BackupNovel>,
        categoryIdMap: Map<String, String> = emptyMap(),
    ) {
        for (backupNovel in backupNovels) {
            restoreNovel(backupNovel, categoryIdMap)
        }
    }

    suspend fun restoreNovel(
        backupNovel: BackupNovel,
        categoryIdMap: Map<String, String> = emptyMap(),
    ) {
        // DB category longs for the payload string ids ("default" and legacy
        // uuids that never mapped simply drop to the default bucket).
        val dbCategoryIds = normalizeCategoryIds(
            backupNovel.categoryIds.mapNotNull { categoryIdMap[it] },
        ).mapNotNull {
            if (it == NovelCategory.UNCATEGORIZED_ID) null else it.toLongOrNull()
        }

        // Rows first, always: files present or not, the payload wins into
        // the DB. EPUB content itself is never in backups.
        val folder = restoreNovelRow(backupNovel, dbCategoryIds)

        // Files present (Title folder — the same dir restoreNovelRow links via
        // localFolder): register the home now so the spine syncs straight
        // away instead of waiting for the next library scan. Readability is
        // content-or-epub (epub-only public dirs extract on demand here).
        // No files: rows alone are enough.
        val readableDir = chimahon.novel.source.LocalNovelFiles.ensureReadableDir(context, folder)
        if (readableDir != null) {
            runCatching {
                RegisterLocalNovelHome().register(folder, addToLibrary = false)
            }.onFailure {
                logcat(LogPriority.WARN, it) { "Novel restore home registration failed for $folder" }
            }
        }
    }

    private suspend fun restoreNovelRow(backupNovel: BackupNovel, dbCategoryIds: List<Long>): String {
        val novelRepository: NovelRepository = Injekt.get()
        val novelChapterRepository: NovelChapterRepository = Injekt.get()
        val novelHistoryRepository: NovelHistoryRepository = Injekt.get()

        val requested = BookStorage.sanitizeFileName(backupNovel.localFolder ?: backupNovel.title)
        val now = System.currentTimeMillis()
        val locals = novelRepository.getNovelsBySourceId(Novel.LOCAL_SOURCE_ID)
        val matching = locals.filter {
            it.title.equals(backupNovel.title, ignoreCase = true) &&
                it.author.orEmpty() == backupNovel.author.orEmpty()
        }
        val existing = matching.firstOrNull { it.localFolder == requested } ?: matching.singleOrNull()
        var folder = existing?.localFolder ?: requested
        if (existing == null) {
            var suffix = 0
            while (locals.any { it.url == "local://$folder" }) folder = "$requested (${++suffix})"
        }
        val url = "local://$folder"
        val novelId = if (existing == null) {
            novelRepository.insert(
                Novel.create().copy(
                    source = Novel.LOCAL_SOURCE_ID,
                    url = url,
                    title = backupNovel.title,
                    author = backupNovel.author,
                    thumbnailUrl = backupNovel.cover,
                    favorite = true,
                    dateAdded = now,
                    lastUpdate = now,
                    initialized = true,
                    isLocal = true,
                    localFolder = folder,
                ),
            )
        } else {
            novelRepository.update(
                NovelUpdate(
                    id = existing.id,
                    title = backupNovel.title,
                    author = backupNovel.author,
                    thumbnailUrl = backupNovel.cover,
                ),
            )
            existing.id
        }
        if (dbCategoryIds.isNotEmpty()) {
            Injekt.get<chimahon.novel.interactor.SetNovelCategories>().await(novelId, dbCategoryIds)
        }

        // Chapter URLs embed the folder. The receiving device can have a different
        // local folder for the same book (for example after resolving a title collision).
        fun localUrl(value: String): String {
            if (!value.startsWith("local://")) return value
            val path = value.removePrefix("local://").substringAfter('/', "")
            return if (path.isEmpty()) value else "$url/$path"
        }
        val existingChapters = novelChapterRepository.getChaptersByNovelId(novelId).associateBy { it.url }
        val incoming = backupNovel.chapters.groupBy { localUrl(it.url) }.map { (chapterUrl, versions) ->
            versions.maxWith(compareBy<eu.kanade.tachiyomi.data.backup.models.BackupChapter> { it.version }.thenBy { it.lastModifiedAt })
                .copy(url = chapterUrl)
        }
        val missing = incoming.filterNot { it.url in existingChapters }
        if (missing.isNotEmpty()) {
            novelChapterRepository.insertAll(missing.map { it.toNovelChapter(novelId) })
            check(novelRepository.update(NovelUpdate(id = novelId, totalChapters = existingChapters.size + missing.size)))
        }
        for (chapter in incoming) {
            val old = existingChapters[chapter.url] ?: continue
            if (old.version > chapter.version ||
                (old.version == chapter.version && old.lastModifiedAt > chapter.lastModifiedAt)
            ) continue
            if (old.read == chapter.read && old.bookmark == chapter.bookmark &&
                old.lastPageRead == chapter.lastPageRead && old.progress == chapter.progress &&
                old.version == chapter.version && old.name == chapter.name
            ) continue
            check(novelChapterRepository.update(NovelChapterUpdate(
                id = old.id, name = chapter.name, read = chapter.read, bookmark = chapter.bookmark,
                lastPageRead = chapter.lastPageRead, progress = chapter.progress, version = chapter.version,
            )))
        }

        val history = backupNovel.history.map { it.copy(chapterUrl = localUrl(it.chapterUrl)) }
        restoreNovelActivity(novelId, history, backupNovel.stats)

        if (backupNovel.lastModified > 0 && backupNovel.history.isEmpty()) {
            // Legacy bookmarks use the number-sorted spine.
            run {
                val ordered = novelChapterRepository.getChaptersByNovelId(novelId)
                    .sortedBy { it.chapterNumber }
                val target = ordered.getOrNull(backupNovel.chapterIndex) ?: return@run
                val prior = novelHistoryRepository.getHistoryByChapterId(target.id)
                if (prior == null || backupNovel.lastModified > prior.lastRead) {
                    if (backupNovel.chapters.isEmpty()) {
                        check(novelChapterRepository.update(NovelChapterUpdate(
                            id = target.id,
                            progress = backupNovel.progress,
                            lastPageRead = backupNovel.characterCount.toLong(),
                        )))
                    }
                    novelHistoryRepository.upsertHistory(
                        chapterId = target.id,
                        lastRead = backupNovel.lastModified,
                        timeRead = 0L,
                    )
                }
            }
        }

        return folder
    }

    suspend fun restoreCategories(backupCategories: List<BackupNovelCategory>): Map<String, String> {
        val novelCategoryRepository: NovelCategoryRepository = Injekt.get()
        val categoryIdMap = mutableMapOf(
            NovelCategory.UNCATEGORIZED_ID to NovelCategory.UNCATEGORIZED_ID,
        )
        if (backupCategories.isEmpty()) return categoryIdMap

        val byName = novelCategoryRepository.getAll().associateBy { categoryKey(it.name) }.toMutableMap()
        for (category in backupCategories) {
            if (category.id == "0" || category.id == NovelCategory.UNCATEGORIZED_ID) continue
            val key = categoryKey(category.name)
            val row = byName[key] ?: run {
                val id = novelCategoryRepository.create(category.name, category.order.toInt(), false)
                val created = novelCategoryRepository.getAll().first { it.id == id }.copy(flags = category.flags)
                novelCategoryRepository.update(created)
                byName[key] = created
                created
            }
            categoryIdMap[category.id] = row.id.toString()
        }
        return categoryIdMap
    }

    private fun normalizeCategoryIds(categoryIds: List<String>): List<String> {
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
}

internal suspend fun restoreNovelActivity(
    novelId: Long,
    history: List<BackupNovelHistory>,
    stats: List<BackupStatEntry>,
) {
    val novelChapterRepository: NovelChapterRepository = Injekt.get()
    val novelHistoryRepository: NovelHistoryRepository = Injekt.get()
    val novelReadingStatsRepository: NovelReadingStatsRepository = Injekt.get()
    val idByUrl = novelChapterRepository.getChaptersByNovelId(novelId).associate { it.url to it.id }
    for (row in history) {
        val chapterId = idByUrl[row.chapterUrl] ?: continue
        val current = novelHistoryRepository.getHistoryByChapterId(chapterId)
        val delta = (row.timeRead - (current?.timeRead ?: 0L)).coerceAtLeast(0)
        if (current == null || row.lastRead > current.lastRead || delta > 0) {
            novelHistoryRepository.upsertHistory(
                chapterId = chapterId,
                lastRead = maxOf(row.lastRead, current?.lastRead ?: 0L),
                timeRead = delta,
            )
        }
    }
    val currentStats = novelReadingStatsRepository.getByNovelId(novelId).associateBy { it.dateKey }
    for (stat in stats) {
        val current = currentStats[stat.dateKey]
        val charDelta = maxOf(0, stat.charactersRead - (current?.charactersRead ?: 0))
        val timeDelta = maxOf(0.0, stat.readingTime - (current?.readingTime ?: 0.0))
        if (charDelta == 0 && timeDelta == 0.0 && current != null) continue
        novelReadingStatsRepository.upsert(
            novelId = novelId,
            dateKey = stat.dateKey,
            charactersRead = charDelta,
            readingTime = timeDelta,
            minReadingSpeed = stat.minReadingSpeed,
            altMinReadingSpeed = stat.altMinReadingSpeed,
            lastReadingSpeed = stat.lastReadingSpeed,
            maxReadingSpeed = maxOf(stat.maxReadingSpeed, current?.maxReadingSpeed ?: 0),
            completedBook = current?.completedBook,
        )
    }
}
