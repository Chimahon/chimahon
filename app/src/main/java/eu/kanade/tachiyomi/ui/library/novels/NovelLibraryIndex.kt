package eu.kanade.tachiyomi.ui.library.novels

import androidx.compose.runtime.Immutable
import chimahon.novel.data.NovelCategory
import tachiyomi.core.common.preference.TriState
import tachiyomi.core.common.util.lang.compareToWithCollator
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

@Immutable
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
    val items: List<NovelLibraryItem>,
    val searchQuery: String?,
    val sortMode: NovelLibraryScreenModel.SortMode,
    val sortDescending: Boolean,
    val categorySortOverrides: Map<String, Pair<NovelLibraryScreenModel.SortMode, Boolean>> = emptyMap(),
    val filters: NovelLibraryFilters = NovelLibraryFilters(),
    val randomSeed: Long = 0L,
    val showHiddenCategories: Boolean,
)

internal fun buildNovelLibraryIndex(input: NovelLibraryIndexInput): NovelLibraryIndex {
    val query = input.searchQuery?.trim()?.takeIf { it.isNotEmpty() }
    val unfilteredItems = input.items

    fun matchesTriState(state: TriState, predicate: Boolean): Boolean = when (state) {
        TriState.DISABLED -> true
        TriState.ENABLED_IS -> predicate
        TriState.ENABLED_NOT -> !predicate
    }

    val searchedItems = if (query == null) {
        unfilteredItems
    } else {
        unfilteredItems.filter { item ->
            item.title.contains(query, ignoreCase = true) ||
                item.author?.contains(query, ignoreCase = true) == true ||
                item.novel.description?.contains(query, ignoreCase = true) == true ||
                item.novel.genre?.contains(query, ignoreCase = true) == true
        }
    }

    val allItems = if (!input.filters.hasActiveFilters) {
        searchedItems
    } else {
        searchedItems.filter { item ->
            val ln = item.libraryNovel
            val isDownloaded = ln.isLocal || item.downloadCount > 0L
            val hasUnread = if (ln.isLocal && ln.totalChapters == 0L) true else ln.unreadCount > 0L
            matchesTriState(input.filters.downloaded, isDownloaded) &&
                matchesTriState(input.filters.unread, hasUnread) &&
                matchesTriState(input.filters.started, ln.hasStarted) &&
                matchesTriState(input.filters.bookmarked, ln.hasBookmarks) &&
                matchesTriState(input.filters.completed, ln.isCompleted) &&
                matchesTriState(input.filters.local, ln.isLocal)
        }
    }

    val tieBreaker = Comparator<NovelLibraryItem> { a, b ->
        val cmp = a.title.lowercase().compareToWithCollator(b.title.lowercase())
        if (cmp != 0) cmp else a.id.compareTo(b.id)
    }

    val itemsByCategoryId = input.categories.associate { category ->
        val (catSortMode, catSortDescending) = input.categorySortOverrides[category.id]
            ?: (input.sortMode to input.sortDescending)

        val filtered = allItems.filter { it.isInCategory(category) }
        val sorted = if (catSortMode == NovelLibraryScreenModel.SortMode.Random) {
            filtered.shuffled(Random(input.randomSeed + category.id.hashCode()))
        } else {
            val comparator: Comparator<NovelLibraryItem> = when (catSortMode) {
                NovelLibraryScreenModel.SortMode.Alphabetical -> tieBreaker
                NovelLibraryScreenModel.SortMode.DateAdded -> compareBy { it.novel.dateAdded }
                NovelLibraryScreenModel.SortMode.LastRead -> compareBy { it.libraryNovel.lastRead }
                NovelLibraryScreenModel.SortMode.UnreadCount -> Comparator { a, b ->
                    val aUnread = a.libraryNovel.unreadCount
                    val bUnread = b.libraryNovel.unreadCount
                    when {
                        aUnread == bUnread -> 0
                        aUnread == 0L -> if (catSortDescending) -1 else 1
                        bUnread == 0L -> if (catSortDescending) 1 else -1
                        else -> aUnread.compareTo(bUnread)
                    }
                }
                NovelLibraryScreenModel.SortMode.TotalChapters -> compareBy { it.libraryNovel.totalChapters }
                NovelLibraryScreenModel.SortMode.ReadingProgress -> compareBy { it.libraryNovel.readingProgress }
                NovelLibraryScreenModel.SortMode.CharacterCount -> compareBy { item ->
                    val chars = item.libraryNovel.totalCharacters
                    // Unknown (0) always sorts last in both ascending and descending order.
                    if (chars > 0L) chars else if (catSortDescending) Long.MIN_VALUE else Long.MAX_VALUE
                }
                NovelLibraryScreenModel.SortMode.LastUpdate -> compareBy { item ->
                    maxOf(item.libraryNovel.latestUpload, item.novel.lastUpdate, item.novel.dateAdded)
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
                    unfilteredItems.none { it.isInCategory(category) }
                }
        }
        .filterNot { it.hidden && !input.showHiddenCategories }

    return NovelLibraryIndex(displayedCategories, itemsByCategoryId, allItems.size)
}

private fun NovelLibraryItem.isInCategory(category: NovelCategory): Boolean {
    // Absence of join rows (or 0L) = Default/system category (Manga convention)
    val ids = libraryNovel.categories.filter { it > 0L }
    return if (category.isSystemCategory) {
        ids.isEmpty()
    } else {
        val dbId = category.id.toLongOrNull()
        dbId != null && ids.contains(dbId)
    }
}
