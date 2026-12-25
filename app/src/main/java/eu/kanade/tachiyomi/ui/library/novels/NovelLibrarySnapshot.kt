package eu.kanade.tachiyomi.ui.library.novels

import androidx.compose.runtime.Immutable
import chimahon.novel.data.BookMetadata
import chimahon.novel.data.NovelCategory
import tachiyomi.domain.novel.model.Novel

@Immutable
data class NovelChapterStats(
    val totalCount: Int = 0,
    val readCount: Int = 0,
    val unreadCount: Int = 0,
    val bookmarkCount: Int = 0,
    val hasStarted: Boolean = false,
    val totalCharacters: Long = 0L,
    val exploredCharacters: Long = 0L,
    val latestUpload: Long = 0L,
) {
    val isCompleted: Boolean get() = totalCount > 0 && readCount >= totalCount
    val readingProgress: Double
        get() = when {
            isCompleted -> 1.0
            totalCount <= 1 && totalCharacters > 0L -> (exploredCharacters.toDouble() / totalCharacters).coerceIn(0.0, 1.0)
            totalCount > 0 -> (readCount.toDouble() / totalCount).coerceIn(0.0, 1.0)
            else -> 0.0
        }
}

/** One filesystem + database read of the novel library, taken off the main thread. */
internal data class NovelLibrarySnapshot(
    val categories: List<NovelCategory>,
    val books: List<BookMetadata>,
    val sourceNovels: List<Novel>,
    val unreadCounts: Map<Long, Long>,
    val downloadCounts: Map<Long, Long>,
    val lastReadTimestamps: Map<Long, Long>,
    val chapterStats: Map<Long, NovelChapterStats>,
    val novelCategoryIds: Map<Long, List<Long>>,
    val booksWithoutContent: Set<String>,
    val localNovelIds: Map<String, Long>,
    val linkedSourceNovelIds: Map<String, Long>,
    val localRows: List<Novel>,
)
