package tachiyomi.domain.novel.model

data class LibraryNovel(
    val novel: Novel,
    val categories: List<Long>,
    val totalChapters: Long,
    val readCount: Long,
    val bookmarkCount: Long,
    val latestUpload: Long,
    val chapterFetchedAt: Long,
    val lastRead: Long,
    val totalCharacters: Long = 0L,
    val exploredCharacters: Long = 0L,
    val startedCount: Long = 0L,
) {
    val id: Long = novel.id

    val unreadCount: Long
        get() = (totalChapters - readCount).coerceAtLeast(0L)

    val hasBookmarks: Boolean
        get() = bookmarkCount > 0L

    val hasStarted: Boolean
        get() = readCount > 0L || startedCount > 0L

    val isCompleted: Boolean
        get() = totalChapters > 0L && readCount >= totalChapters

    val isLocal: Boolean
        get() = novel.isLocal || novel.source == Novel.LOCAL_SOURCE_ID

    val readingProgress: Double
        get() = when {
            isCompleted -> 1.0
            totalChapters <= 1L && totalCharacters > 0L ->
                (exploredCharacters.toDouble() / totalCharacters).coerceIn(0.0, 1.0)
            totalChapters > 0L ->
                (readCount.toDouble() / totalChapters).coerceIn(0.0, 1.0)
            else -> 0.0
        }
}
