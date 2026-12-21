package eu.kanade.tachiyomi.data.backup.create.creators

import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.models.BackupSourceNovel
import eu.kanade.tachiyomi.data.backup.models.toBackupChapter
import eu.kanade.tachiyomi.data.backup.models.toBackupHighlight
import tachiyomi.domain.novel.model.Novel
import tachiyomi.domain.novel.repository.NovelCategoryRepository
import tachiyomi.domain.novel.repository.NovelChapterRepository
import tachiyomi.domain.novel.repository.NovelHighlightRepository
import tachiyomi.domain.novel.repository.NovelRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class SourceNovelBackupCreator(
    private val novelRepository: NovelRepository = Injekt.get(),
    private val novelChapterRepository: NovelChapterRepository = Injekt.get(),
    private val novelHighlightRepository: NovelHighlightRepository = Injekt.get(),
    private val categories: NovelCategoryRepository = Injekt.get(),
) {

    suspend operator fun invoke(options: BackupOptions): List<BackupSourceNovel> {
        if (!options.sourceNovelLibrary) return emptyList()

        val favorites = novelRepository.getFavorites().filterNot { it.source == Novel.LOCAL_SOURCE_ID }
        if (favorites.isEmpty()) return emptyList()
        val names = if (options.categories) {
            categories.getAll().filterNot { it.isSystemCategory || it.order < 0 }.associate { it.id to it.name }
        } else {
            emptyMap()
        }
        val assignments = if (names.isEmpty()) {
            emptyMap()
        } else {
            favorites.map { it.id }.chunked(900).fold(mutableMapOf<Long, List<Long>>()) { result, ids ->
                result.apply { putAll(categories.getCategoryIdsByNovelIds(ids)) }
            }
        }
        return favorites.map { novel ->
            val categoryNames = assignments[novel.id].orEmpty().mapNotNull(names::get).distinct()
            backupNovel(novel, options).copy(categoryNames = categoryNames)
        }
    }

    private suspend fun backupNovel(novel: Novel, options: BackupOptions): BackupSourceNovel {
        return novel.toBackupSourceNovel().also { backupNovel ->
            if (options.chapters) {
                backupNovel.chapters = novelChapterRepository.getChaptersByNovelId(novel.id)
                    .map { it.toBackupChapter() }
            }
            backupNovel.highlights = novelHighlightRepository.getByNovelIdIncludingDeleted(novel.id)
                .map { it.toBackupHighlight() }
        }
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
