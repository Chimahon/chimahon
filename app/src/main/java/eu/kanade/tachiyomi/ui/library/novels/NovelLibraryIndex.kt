package eu.kanade.tachiyomi.ui.library.novels

import androidx.compose.runtime.Immutable
import chimahon.novel.data.BookMetadata
import chimahon.novel.data.NovelCategory
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.novel.model.Novel
import kotlin.random.Random

/**
 * Precomputed library contents: one ordered list per category instead of
 * re-filtering and re-sorting every item on each composition.
 */
@Immutable
data class NovelLibraryIndex(
    val displayedCategories: List<NovelCategory>,
    private val itemsByCategoryId: Map<String, List<NovelLibraryItem>>,
    val totalItemCount: Int = 0,
) {
    fun itemsFor(category: NovelCategory): List<NovelLibraryItem> {
        return itemsByCategoryId[category.id].orEmpty()
    }

    fun countFor(category: NovelCategory): Int {
        return itemsFor(category).size
    }

    companion object {
        val Empty = NovelLibraryIndex(emptyList(), emptyMap())
    }
}

data class NovelLibraryFilters(
    val downloaded: TriState = TriState.DISABLED,
    val unread: TriState = TriState.DISABLED,
    val started: TriState = TriState.DISABLED,
    val bookmarked: TriState = TriState.DISABLED,
    val completed: TriState = TriState.DISABLED,
    val local: TriState = TriState.DISABLED,
) {
    val hasActiveFilters: Boolean
        get() = downloaded != TriState.DISABLED ||
            unread != TriState.DISABLED ||
            started != TriState.DISABLED ||
            bookmarked != TriState.DISABLED ||
            completed != TriState.DISABLED ||
            local != TriState.DISABLED
}

internal data class NovelLibraryIndexInput(
    val categories: List<NovelCategory>,
    val books: List<BookMetadata>,
    val sourceNovels: List<Novel>,
    val searchQuery: String?,
    val sortMode: NovelLibraryScreenModel.SortMode,
    val sortDescending: Boolean,
    val categorySortOverrides: Map<String, Pair<NovelLibraryScreenModel.SortMode, Boolean>> = emptyMap(),
    val filters: NovelLibraryFilters = NovelLibraryFilters(),
    val randomSeed: Long = 0L,
    val showHiddenCategories: Boolean,
    val unreadCounts: Map<Long, Long>,
    val downloadCounts: Map<Long, Long>,
    val lastReadTimestamps: Map<Long, Long>,
    val chapterStats: Map<Long, NovelChapterStats> = emptyMap(),
    val booksWithoutContent: Set<String> = emptySet(),
    val novelCategoryIds: Map<Long, List<Long>>,
    val localNovelIds: Map<String, Long>,
    val linkedSourceNovelIds: Map<String, Long>,
)

internal fun buildNovelLibraryIndex(input: NovelLibraryIndexInput): NovelLibraryIndex {
    val query = input.searchQuery?.trim()?.takeIf { it.isNotEmpty() }
    val allLocalItems = input.books.map { NovelLibraryItem.LocalBook(it) }
    val linkedNovelIds = input.linkedSourceNovelIds.values.toSet()
    val allSourceItems = input.sourceNovels
        // Local-source rows are represented by the file-scan cards above
        // (LocalBook owns MISSING/add-files/folder routing); rendering both
        // showed every import twice.
        .filterNot { it.source == Novel.LOCAL_SOURCE_ID }
        .filterNot { it.id in linkedNovelIds }
        .map {
            NovelLibraryItem.SourceNovel(
                it,
                unreadCount = input.unreadCounts[it.id]?.toInt() ?: 0,
                downloadCount = input.downloadCounts[it.id]?.toInt() ?: 0,
            )
        }

    val knownCategoryIds = input.categories.map { it.id }.toSet()
    val unfilteredItems = allLocalItems + allSourceItems

    fun novelIdOf(item: NovelLibraryItem): Long? = when (item) {
        is NovelLibraryItem.LocalBook -> input.linkedSourceNovelIds[item.metadata.id]
            ?: input.localNovelIds[item.metadata.id]
        is NovelLibraryItem.SourceNovel -> item.novel.id
    }

    fun statsOf(item: NovelLibraryItem): NovelChapterStats {
        return novelIdOf(item)?.let { input.chapterStats[it] } ?: NovelChapterStats()
    }

    fun matchesTriState(state: TriState, predicate: Boolean): Boolean = when (state) {
        TriState.DISABLED -> true
        TriState.ENABLED_IS -> predicate
        TriState.ENABLED_NOT -> !predicate
    }

    val searchedItems = if (query == null) {
        unfilteredItems
    } else {
        unfilteredItems.filter { item ->
            when (item) {
                is NovelLibraryItem.LocalBook -> {
                    item.metadata.title?.contains(query, ignoreCase = true) == true ||
                        item.metadata.author?.contains(query, ignoreCase = true) == true ||
                        (item.metadata.title == null && item.metadata.id.contains(query, ignoreCase = true))
                }
                is NovelLibraryItem.SourceNovel -> {
                    item.novel.title.contains(query, ignoreCase = true) ||
                        item.novel.author?.contains(query, ignoreCase = true) == true
                }
            }
        }
    }

    val allItems = if (!input.filters.hasActiveFilters) {
        searchedItems
    } else {
        searchedItems.filter { item ->
            val stats = statsOf(item)
            val isLocal = item is NovelLibraryItem.LocalBook && item.metadata.id !in input.linkedSourceNovelIds
            val isDownloaded = when (item) {
                is NovelLibraryItem.LocalBook -> item.metadata.id !in input.booksWithoutContent
                is NovelLibraryItem.SourceNovel -> item.downloadCount > 0
            }
            val hasUnread = when (item) {
                is NovelLibraryItem.LocalBook -> if (stats.totalCount > 0) stats.unreadCount > 0 else true
                is NovelLibraryItem.SourceNovel -> item.unreadCount > 0 || stats.unreadCount > 0
            }
            matchesTriState(input.filters.downloaded, isDownloaded) &&
                matchesTriState(input.filters.unread, hasUnread) &&
                matchesTriState(input.filters.started, stats.hasStarted) &&
                matchesTriState(input.filters.bookmarked, stats.bookmarkCount > 0) &&
                matchesTriState(input.filters.completed, stats.isCompleted) &&
                matchesTriState(input.filters.local, isLocal)
        }
    }

    val tieBreaker = compareBy<NovelLibraryItem>({ it.title.lowercase() }, { it.id })

    val itemsByCategoryId = input.categories.associate { category ->
        val (catSortMode, catSortDescending) = input.categorySortOverrides[category.id]
            ?: (input.sortMode to input.sortDescending)

        val filtered = allItems.filter { it.isInCategory(category, input, knownCategoryIds) }
        val sorted = if (catSortMode == NovelLibraryScreenModel.SortMode.Random) {
            filtered.shuffled(Random(input.randomSeed + category.id.hashCode()))
        } else {
            val comparator: Comparator<NovelLibraryItem> = when (catSortMode) {
                NovelLibraryScreenModel.SortMode.Alphabetical -> compareBy({ it.title.lowercase() }, { it.id })
                NovelLibraryScreenModel.SortMode.DateAdded -> compareBy { item ->
                    when (item) {
                        is NovelLibraryItem.LocalBook -> item.metadata.dateAdded
                        is NovelLibraryItem.SourceNovel -> item.novel.dateAdded
                    }
                }
                NovelLibraryScreenModel.SortMode.LastRead -> compareBy { item ->
                    when (item) {
                        is NovelLibraryItem.LocalBook -> {
                            // Use the newest timestamp across both linked and local rows
                            // so history read before linking is not masked.
                            val linkedTs = input.linkedSourceNovelIds[item.metadata.id]
                                ?.let { input.lastReadTimestamps[it] } ?: 0L
                            val localTs = input.localNovelIds[item.metadata.id]
                                ?.let { input.lastReadTimestamps[it] } ?: 0L
                            maxOf(linkedTs, localTs)
                        }
                        is NovelLibraryItem.SourceNovel -> input.lastReadTimestamps[item.novel.id] ?: 0L
                    }
                }
                NovelLibraryScreenModel.SortMode.UnreadCount -> Comparator { a, b ->
                    val aUnread = statsOf(a).unreadCount
                    val bUnread = statsOf(b).unreadCount
                    when {
                        aUnread == bUnread -> 0
                        aUnread == 0 -> if (catSortDescending) -1 else 1
                        bUnread == 0 -> if (catSortDescending) 1 else -1
                        else -> aUnread.compareTo(bUnread)
                    }
                }
                NovelLibraryScreenModel.SortMode.TotalChapters -> compareBy { statsOf(it).totalCount }
                NovelLibraryScreenModel.SortMode.ReadingProgress -> compareBy { statsOf(it).readingProgress }
                NovelLibraryScreenModel.SortMode.CharacterCount -> compareBy { item ->
                    val chars = statsOf(item).totalCharacters
                    // Unknown (0) always sorts last in both ascending and descending order.
                    if (chars > 0L) chars else if (catSortDescending) Long.MIN_VALUE else Long.MAX_VALUE
                }
                NovelLibraryScreenModel.SortMode.LastUpdate -> compareBy { item ->
                    val latest = statsOf(item).latestUpload
                    when (item) {
                        is NovelLibraryItem.LocalBook -> maxOf(latest, item.metadata.dateAdded)
                        is NovelLibraryItem.SourceNovel -> maxOf(latest, item.novel.lastUpdate)
                    }
                }
                NovelLibraryScreenModel.SortMode.Random -> tieBreaker
            }
            if (catSortDescending) {
                filtered.sortedWith(comparator.reversed().then(tieBreaker))
            } else {
                filtered.sortedWith(comparator.then(tieBreaker))
            }
        }
        category.id to sorted
    }

    // Keep system (Default) category tab visible during active searches/filters if it owns any
    // unfiltered items, so a zero-match query shows "No results found" instead of a blank screen.
    val displayedCategories = input.categories
        .filterNot { category ->
            category.isSystemCategory &&
                if (query == null && !input.filters.hasActiveFilters) {
                    itemsByCategoryId[category.id].isNullOrEmpty()
                } else {
                    unfilteredItems.none { it.isInCategory(category, input, knownCategoryIds) }
                }
        }
        .filterNot { it.hidden && !input.showHiddenCategories }

    return NovelLibraryIndex(displayedCategories, itemsByCategoryId, allItems.size)
}

private fun NovelLibraryItem.isInCategory(
    category: NovelCategory,
    input: NovelLibraryIndexInput,
    knownCategoryIds: Set<String>,
): Boolean {
    return when (this) {
        is NovelLibraryItem.LocalBook -> {
            // Row joins win; the sidecar survives only for never-registered books.
            val novelId = input.linkedSourceNovelIds[metadata.id] ?: input.localNovelIds[metadata.id]
            if (novelId != null) {
                val rowIds = input.novelCategoryIds[novelId].orEmpty().filter { it > 0L }
                if (category.isSystemCategory) {
                    rowIds.isEmpty()
                } else {
                    val dbId = category.id.toLongOrNull()
                    dbId != null && rowIds.contains(dbId)
                }
            } else {
                val ids = metadata.normalizedCategoryIds(knownCategoryIds)
                if (category.isSystemCategory) {
                    ids.isEmpty() || ids.contains(NovelCategory.UNCATEGORIZED_ID)
                } else {
                    ids.contains(category.id)
                }
            }
        }
        is NovelLibraryItem.SourceNovel -> {
            // Absence of join rows = Default/system category (manga convention)
            val ids = input.novelCategoryIds[novel.id].orEmpty().filter { it > 0L }
            if (category.isSystemCategory) {
                ids.isEmpty()
            } else {
                val dbId = category.id.toLongOrNull()
                dbId != null && ids.contains(dbId)
            }
        }
    }
}

private fun BookMetadata.normalizedCategoryIds(knownCategoryIds: Set<String>): List<String> {
    val distinctIds = categoryIds
        .filter { it.isNotBlank() }
        .distinct()

    val nonDefaultIds = distinctIds.filterNot { it == NovelCategory.UNCATEGORIZED_ID }
    return if (nonDefaultIds.isNotEmpty()) {
        nonDefaultIds.filter { it in knownCategoryIds }
    } else {
        distinctIds
    }
}
