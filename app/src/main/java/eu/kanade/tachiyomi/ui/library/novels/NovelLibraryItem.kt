package eu.kanade.tachiyomi.ui.library.novels

import androidx.compose.runtime.Immutable
import tachiyomi.domain.novel.model.LibraryNovel
import tachiyomi.domain.novel.model.Novel

/**
 * Unified library item mirroring Manga's `LibraryItem(val libraryManga: LibraryManga)`.
 * Both local novels (`source == Novel.LOCAL_SOURCE_ID`) and online source novels flow
 * through `novel_libraryView` as [LibraryNovel].
 */
@Immutable
data class NovelLibraryItem(
    val libraryNovel: LibraryNovel,
    val downloadCount: Long = 0L,
) {
    val novel: Novel get() = libraryNovel.novel
    val id: Long get() = libraryNovel.id
    val title: String get() = novel.title
    val author: String? get() = novel.author
    val lang: String? get() = novel.lang
    val coverUrl: String? get() = novel.thumbnailUrl
    val coverLastModified: Long get() = novel.coverLastModified
    val isLocal: Boolean get() = libraryNovel.isLocal
    val localFolder: String? get() = novel.localFolder?.takeIf { it.isNotBlank() }
    val unreadCount: Long get() = libraryNovel.unreadCount
    val totalChapters: Long get() = libraryNovel.totalChapters
    val readingProgress: Double get() = libraryNovel.readingProgress
}

/** Legacy cover-cache key helper kept for reading older custom covers in [ChimaReaderActivity]. */
internal fun sourceNovelLibraryItemId(novelId: Long): String = "source_novel_$novelId"
