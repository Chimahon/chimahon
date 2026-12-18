package eu.kanade.tachiyomi.data.backup.create.creators

import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.models.BackupNovelHistory
import eu.kanade.tachiyomi.data.backup.models.BackupSourceNovel
import eu.kanade.tachiyomi.data.backup.models.BackupStatEntry
import eu.kanade.tachiyomi.data.backup.models.toBackupChapter
import tachiyomi.domain.novel.model.Novel
import tachiyomi.domain.novel.repository.NovelCategoryRepository
import tachiyomi.domain.novel.repository.NovelChapterRepository
import tachiyomi.domain.novel.repository.NovelHistoryRepository
import tachiyomi.domain.novel.repository.NovelReadingStatsRepository
import tachiyomi.domain.novel.repository.NovelRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class SourceNovelBackupCreator(
    private val novelRepository: NovelRepository = Injekt.get(),
    private val novelChapterRepository: NovelChapterRepository = Injekt.get(),
) {

    suspend operator fun invoke(options: BackupOptions): List<BackupSourceNovel> {
        if (!options.sourceNovelLibrary) return emptyList()

        return novelRepository.getFavorites()
            .filter { it.source != Novel.LOCAL_SOURCE_ID }
            .map { backupNovel(it, options) }
    }

    private suspend fun backupNovel(novel: Novel, options: BackupOptions): BackupSourceNovel {
        val chapters = if (options.chapters || options.history) {
            novelChapterRepository.getChaptersByNovelId(novel.id)
        } else emptyList()
        val urls = chapters.associate { it.id to it.url }
        return novel.toBackupSourceNovel().copy(
            chapters = if (options.chapters) chapters.map { it.toBackupChapter() } else emptyList(),
            history = if (options.history) {
                Injekt.get<NovelHistoryRepository>().getHistoryByNovelId(novel.id).mapNotNull { row ->
                    urls[row.chapterId]?.let { BackupNovelHistory(it, row.lastRead, row.timeRead) }
                }
            } else emptyList(),
            stats = Injekt.get<NovelReadingStatsRepository>().getByNovelId(novel.id).map { row ->
                BackupStatEntry(
                    row.dateKey, row.charactersRead, row.readingTime, row.minReadingSpeed, row.altMinReadingSpeed,
                    row.lastReadingSpeed, row.maxReadingSpeed, 0L,
                )
            },
            categoryNames = if (options.categories) {
                Injekt.get<NovelCategoryRepository>().getByNovelId(novel.id).filterNot { it.isSystemCategory }.map { it.name }
            } else emptyList(),
        )
    }
}

private fun Novel.toBackupSourceNovel() =
    BackupSourceNovel(
        source = source,
        url = url,
        title = title,
        artist = artist,
        author = author,
        description = description,
        genre = genre,
        status = status,
        thumbnailUrl = thumbnailUrl,
        favorite = favorite,
        lastUpdate = lastUpdate,
        nextUpdate = nextUpdate,
        fetchInterval = fetchInterval,
        dateAdded = dateAdded,
        coverLastModified = coverLastModified,
        initialized = initialized,
        totalChapters = totalChapters,
        lastModifiedAt = lastModifiedAt,
        favoriteModifiedAt = favoriteModifiedAt,
        version = version,
        notes = notes,
    )
