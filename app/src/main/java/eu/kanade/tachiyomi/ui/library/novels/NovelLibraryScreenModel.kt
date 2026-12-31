package eu.kanade.tachiyomi.ui.library.novels

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.Immutable
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import chimahon.novel.data.BookImporter
import chimahon.novel.data.BookStorage
import chimahon.novel.data.NovelCategory
import chimahon.novel.download.NovelDownloadManager
import chimahon.novel.interactor.MigrateNovelJsonData
import chimahon.novel.interactor.RegisterLocalNovelHome
import chimahon.novel.interactor.SetNovelCategories
import chimahon.novel.interactor.UpdateNovel
import chimahon.novel.manager.NovelSourceManager
import chimahon.novel.source.LocalNovelFiles
import chimahon.novel.source.NovelLocalSource
import eu.kanade.presentation.components.SEARCH_DEBOUNCE_MILLIS
import eu.kanade.presentation.library.components.LibraryToolbarTitle
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.core.common.preference.CheckboxState
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.TriState
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNonCancellable
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.library.service.NovelLibraryPreferences
import tachiyomi.domain.novel.model.Novel
import tachiyomi.domain.novel.model.NovelUpdate
import tachiyomi.domain.novel.repository.NovelCategoryRepository
import tachiyomi.domain.novel.repository.NovelChapterRepository
import tachiyomi.domain.novel.repository.NovelHistoryRepository
import tachiyomi.domain.novel.repository.NovelReadingStatsRepository
import tachiyomi.domain.novel.repository.NovelRepository
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.domain.novel.model.NovelCategory as DbNovelCategory

class NovelLibraryScreenModel(
    private val app: Application = Injekt.get(),
    private val novelChapterRepository: NovelChapterRepository = Injekt.get(),
    private val novelHistoryRepository: NovelHistoryRepository = Injekt.get(),
    private val libraryPreferences: NovelLibraryPreferences = Injekt.get(),
    private val novelRepository: NovelRepository = Injekt.get(),
    private val novelCategoryRepository: NovelCategoryRepository = Injekt.get(),
    private val migrateNovelJsonData: MigrateNovelJsonData = Injekt.get(),
) : StateScreenModel<NovelLibraryScreenModel.State>(State()) {

    private var syncJob: Job? = null
    private var syncRequested = false
    private val sortTrigger = MutableStateFlow(0L)

    init {
        screenModelScope.launch { migrateNovelJsonData.await() }

        mutableState.update {
            it.copy(
                activeCategoryIndex = libraryPreferences.lastUsedCategory().get(),
                sortMode = runCatching { SortMode.valueOf(libraryPreferences.sortMode().get()) }
                    .getOrDefault(SortMode.DateAdded),
                sortDescending = libraryPreferences.sortDescending().get(),
                filters = currentFiltersFromPrefs(),
                randomSeed = System.currentTimeMillis(),
            )
        }

        // Reactive pipeline mirroring Manga's LibraryScreenModel:
        // combine(favorites + downloadCache, categories, searchQuery, filters, sort/prefs)
        // -> build index off-main -> emit State.
        @OptIn(FlowPreview::class)
        screenModelScope.launchIO {
            val favoritesFlow = getFavoritesFlow()
            val categoriesFlow = novelCategoryRepository.subscribe()
                .map { list -> list.map { it.toUiCategory() } }
            val searchFlow = state.map { it.searchQuery }
                .distinctUntilChanged()
                .debounce(SEARCH_DEBOUNCE_MILLIS)
            val filtersFlow = getFiltersFlow()
            val prefsFlow = combine(
                libraryPreferences.showHiddenCategories().changes(),
                sortTrigger,
                ::Pair,
            )

            combine(
                combine(favoritesFlow, categoriesFlow, searchFlow, ::Triple),
                filtersFlow,
                prefsFlow,
            ) { (items, categories, query), filters, (showHiddenCategories, _) ->
                val defaultSortMode = runCatching { SortMode.valueOf(libraryPreferences.sortMode().get()) }
                    .getOrDefault(SortMode.DateAdded)
                val defaultSortDescending = libraryPreferences.sortDescending().get()
                val categoryOverrides = loadCategorySortOverrides(categories)
                val seed = mutableState.value.randomSeed

                val index = withContext(Dispatchers.Default) {
                    buildNovelLibraryIndex(
                        NovelLibraryIndexInput(
                            categories = categories,
                            items = items,
                            searchQuery = query,
                            sortMode = defaultSortMode,
                            sortDescending = defaultSortDescending,
                            categorySortOverrides = categoryOverrides,
                            filters = filters,
                            randomSeed = seed,
                            showHiddenCategories = showHiddenCategories,
                        ),
                    )
                }
                PipelineOutput(
                    categories = categories.toImmutableList(),
                    items = items.toImmutableList(),
                    sortMode = defaultSortMode,
                    sortDescending = defaultSortDescending,
                    categorySortOverrides = categoryOverrides.toImmutableMap(),
                    filters = filters,
                    showHiddenCategories = showHiddenCategories,
                    index = index,
                )
            }
                .collectLatest { out ->
                    mutableState.update { live ->
                        val activeCategoryId = live.activeCategory?.id
                        val activeCategoryIndex = out.index.displayedCategories
                            .indexOfFirst { category -> category.id == activeCategoryId }
                            .takeIf { it >= 0 }
                            ?: live.activeCategoryIndex.coerceIn(
                                0,
                                (out.index.displayedCategories.size - 1).coerceAtLeast(0),
                            )
                        live.copy(
                            isLoading = false,
                            categories = out.categories,
                            items = out.items,
                            sortMode = out.sortMode,
                            sortDescending = out.sortDescending,
                            categorySortOverrides = out.categorySortOverrides,
                            filters = out.filters,
                            showHiddenCategories = out.showHiddenCategories,
                            activeCategoryIndex = activeCategoryIndex,
                            index = out.index,
                        )
                    }
                }
        }

        // One-time lightweight background registration for any manually dropped
        // folders in localnovel/ not yet in the DB.
        syncLocalFolders()
    }

    private data class PipelineOutput(
        val categories: ImmutableList<NovelCategory>,
        val items: ImmutableList<NovelLibraryItem>,
        val sortMode: SortMode,
        val sortDescending: Boolean,
        val categorySortOverrides: Map<String, Pair<SortMode, Boolean>>,
        val filters: NovelLibraryFilters,
        val showHiddenCategories: Boolean,
        val index: NovelLibraryIndex,
    )

    private fun getFavoritesFlow(): Flow<List<NovelLibraryItem>> {
        val downloadChanges = runCatching { Injekt.get<NovelDownloadManager>().changes }
            .getOrNull()
            ?.onStart { emit(Unit) }
            ?: kotlinx.coroutines.flow.flowOf(Unit)

        return combine(
            novelRepository.getLibraryNovelsAsFlow(),
            downloadChanges,
        ) { libraryNovels, _ ->
            val dm = runCatching { Injekt.get<NovelDownloadManager>() }.getOrNull()
            libraryNovels.map { entry ->
                val downloadCount = if (entry.isLocal) {
                    0L
                } else {
                    val hasLocalEpub = entry.novel.localFolder
                        ?.takeIf { it.isNotBlank() }
                        ?.let { folder -> runCatching { BookStorage.hasReadableBookContent(app, folder) }.getOrDefault(false) }
                        ?: false
                    val chapterDownloads = if (dm == null) {
                        0L
                    } else {
                        runCatching {
                            val chapters = novelChapterRepository.getChaptersByNovelId(entry.id)
                            dm.getDownloadedCount(entry.id, chapters).toLong()
                        }.getOrDefault(0L)
                    }
                    if (hasLocalEpub && chapterDownloads == 0L) 1L else chapterDownloads
                }
                NovelLibraryItem(
                    libraryNovel = entry,
                    downloadCount = downloadCount,
                )
            }
        }
    }

    private fun getFiltersFlow(): Flow<NovelLibraryFilters> {
        return combine(
            combine(
                libraryPreferences.filterDownloaded().changes(),
                libraryPreferences.filterUnread().changes(),
                libraryPreferences.filterStarted().changes(),
                ::Triple,
            ),
            combine(
                libraryPreferences.filterBookmarked().changes(),
                libraryPreferences.filterCompleted().changes(),
                libraryPreferences.filterLocal().changes(),
                ::Triple,
            ),
        ) { (downloaded, unread, started), (bookmarked, completed, local) ->
            NovelLibraryFilters(
                downloaded = downloaded,
                unread = unread,
                started = started,
                bookmarked = bookmarked,
                completed = completed,
                local = local,
            )
        }.distinctUntilChanged()
    }

    private fun currentFiltersFromPrefs() = NovelLibraryFilters(
        downloaded = libraryPreferences.filterDownloaded().get(),
        unread = libraryPreferences.filterUnread().get(),
        started = libraryPreferences.filterStarted().get(),
        bookmarked = libraryPreferences.filterBookmarked().get(),
        completed = libraryPreferences.filterCompleted().get(),
        local = libraryPreferences.filterLocal().get(),
    )

    private fun loadCategorySortOverrides(categories: List<NovelCategory>): Map<String, Pair<SortMode, Boolean>> {
        return categories.mapNotNull { cat ->
            val raw = libraryPreferences.categorySortMode(cat.id).get()
            if (raw.isBlank()) return@mapNotNull null
            val mode = runCatching { SortMode.valueOf(raw) }.getOrNull() ?: return@mapNotNull null
            val desc = libraryPreferences.categorySortDescending(cat.id).get()
            cat.id to (mode to desc)
        }.toMap()
    }

    fun loadLibrary() {
        syncLocalFolders()
    }

    /**
     * Lightweight background sync that discovers manually dropped folders in
     * `localnovel/` (or private storage) not yet registered in `novels` (or
     * missing a cover) and registers them. Newly registered rows appear in the
     * UI automatically via [NovelRepository.getLibraryNovelsAsFlow].
     */
    private fun syncLocalFolders() {
        if (syncJob?.isActive == true) {
            syncRequested = true
            return
        }
        syncJob = screenModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val allNovels = novelRepository.getAll()
                        val existingLocal = allNovels.filter { it.source == Novel.LOCAL_SOURCE_ID }
                        val ownedByExtensionFolders = buildSet {
                            allNovels
                                .filter { it.source != Novel.LOCAL_SOURCE_ID }
                                .forEach { novel ->
                                    novel.localFolder?.takeIf { it.isNotBlank() }?.let(::add)
                                    libraryPreferences.downloadedBookFolder(novel.id).get()
                                        .takeIf { it.isNotBlank() }
                                        ?.let(::add)
                                }
                        }
                        val registeredFolders = existingLocal
                            .mapNotNull { it.localFolder?.takeIf { f -> f.isNotBlank() } }
                            .toSet()
                        val coverlessFolders = existingLocal
                            .filter { it.thumbnailUrl.isNullOrBlank() }
                            .mapNotNull { it.localFolder?.takeIf { f -> f.isNotBlank() } }
                            .toSet()
                        val publicFolders = LocalNovelFiles.foldersWithEpub(app)
                        val privateFolders = BookStorage.getBooksDirectory(app)
                            .listFiles()
                            ?.filter {
                                it.isDirectory &&
                                    !it.name.startsWith("src_") &&
                                    !it.name.endsWith(".tmp") &&
                                    !it.name.endsWith(".bak") &&
                                    BookStorage.hasReadableBookContent(app, it.name)
                            }
                            ?.map { it.name }
                            .orEmpty()
                            .toSet()
                        val allLiveFolders = publicFolders + privateFolders
                        BookStorage.pruneCaches(app, allLiveFolders + registeredFolders + ownedByExtensionFolders)

                        val registrar = Injekt.get<RegisterLocalNovelHome>()
                        allLiveFolders
                            .filter { it !in ownedByExtensionFolders && (it !in registeredFolders || it in coverlessFolders) }
                            .forEach { folder -> runCatching { registrar.register(folder) } }
                    }
                }
            } finally {
                syncJob = null
                if (syncRequested) {
                    syncRequested = false
                    syncLocalFolders()
                }
            }
        }
    }

    private fun DbNovelCategory.toUiCategory(): NovelCategory {
        return NovelCategory(
            id = if (id == 0L) "default" else id.toString(),
            name = name,
            order = order,
            flags = flags,
            hidden = hidden,
        )
    }

    fun search(query: String?) {
        mutableState.update { it.copy(searchQuery = query) }
    }

    fun updateActiveCategoryIndex(index: Int) {
        val newIndex = mutableState.updateAndGet { state ->
            state.copy(activeCategoryIndex = index)
        }.coercedActiveCategoryIndex
        libraryPreferences.lastUsedCategory().set(newIndex)
    }

    fun toggleSelection(novelId: Long) {
        mutableState.update { state ->
            val selection = state.selection.toMutableSet()
            if (!selection.remove(novelId)) {
                selection.add(novelId)
            }
            state.copy(selection = selection.toImmutableSet())
        }
    }

    fun clearSelection() {
        mutableState.update { it.copy(selection = persistentSetOf()) }
    }

    fun selectAll() {
        mutableState.update { state ->
            val ids = state.activeCategory?.let { state.getItemsForCategory(it).map { item -> item.id } }.orEmpty()
            state.copy(selection = (state.selection + ids).toImmutableSet())
        }
    }

    fun invertSelection() {
        mutableState.update { state ->
            val ids = state.activeCategory?.let { state.getItemsForCategory(it).map { item -> item.id } }.orEmpty().toSet()
            val newSelection = (state.selection.filterNot { it in ids } + (ids - state.selection)).toImmutableSet()
            state.copy(selection = newSelection)
        }
    }

    fun deleteSelected(deleteFromLibrary: Boolean = true, deleteDownloadedFiles: Boolean = false) {
        screenModelScope.launch {
            val selectedItems = mutableState.value.selectedItems
            if (deleteDownloadedFiles) {
                val downloadManager = runCatching { Injekt.get<NovelDownloadManager>() }.getOrNull()
                val sourceManager = runCatching { Injekt.get<NovelSourceManager>() }.getOrNull()
                selectedItems.forEach { item ->
                    if (item.isLocal) {
                        item.localFolder?.let { folder -> BookStorage.deleteBook(app, folder) }
                    } else if (downloadManager != null && sourceManager != null) {
                        val source = runCatching { sourceManager.getNovelSource(item.novel.source) }.getOrNull()
                        if (source != null) {
                            runCatching { downloadManager.deleteNovel(item.novel, source) }
                        }
                    }
                }
            }
            if (deleteFromLibrary) {
                val updateNovel = Injekt.get<UpdateNovel>()
                selectedItems.forEach { item ->
                    runCatching { updateNovel.awaitUpdateFavorite(item.id, false) }
                }
            }
            clearSelection()
        }
    }

    fun importBooks(uris: List<Uri>) {
        screenModelScope.launch {
            mutableState.update { it.copy(isImporting = true) }
            val currentCategory = mutableState.value.activeCategory
            val categoryIds = if (currentCategory != null && !currentCategory.isSystemCategory) {
                listOf(currentCategory.id)
            } else {
                null
            }
            var imported = 0
            var errors = 0
            uris.forEach { uri ->
                val result = BookImporter.importEpub(
                    app,
                    uri,
                    categoryIds,
                    targetRootUni = LocalNovelFiles.publicRootUni(app),
                )
                val metadata = result.metadata
                if (metadata != null) {
                    imported++
                    runCatching {
                        val novelId = Injekt.get<RegisterLocalNovelHome>()
                            .register(metadata.id)
                        if (novelId != null && categoryIds != null) {
                            val longIds = categoryIds
                                .filter { it.isNotBlank() }
                                .mapNotNull { if (it == "default") 0L else it.toLongOrNull() }
                            if (longIds.isNotEmpty()) {
                                Injekt.get<SetNovelCategories>()
                                    .await(novelId, longIds)
                            }
                        }
                    }
                } else {
                    errors++
                }
            }
            mutableState.update { it.copy(isImporting = false, importResult = Pair(imported, errors)) }
        }
    }

    fun resetStatsForSelected() {
        screenModelScope.launch {
            val selectedIds = mutableState.value.selection.toList()
            selectedIds.forEach { novelId ->
                runCatching {
                    Injekt.get<NovelReadingStatsRepository>().deleteByNovelId(novelId)
                    novelHistoryRepository.deleteHistoryByNovelIds(listOf(novelId))
                }
            }
            clearSelection()
        }
    }

    fun showChangeCategoryDialog() {
        val s = mutableState.value
        val userCategories = s.categories.filterNot { it.isSystemCategory }
        val novelIds = s.selection.toList()
        if (novelIds.isEmpty()) return
        screenModelScope.launch {
            val allSets = novelIds.map { novelCategoryRepository.getByNovelId(it).map { category -> category.id }.toSet() }
            val commonCategoryIds = if (allSets.isEmpty()) {
                emptySet()
            } else {
                allSets.reduce { set1, set2 -> set1.intersect(set2) }
            }
            val commonCategories = userCategories.filter { it.id.toLongOrNull() in commonCategoryIds }
            val mixCategoryIds = if (allSets.isEmpty()) {
                emptySet()
            } else {
                allSets.flatMap { it }.distinct().toSet() - commonCategoryIds
            }
            val mixCategories = userCategories.filter { it.id.toLongOrNull() in mixCategoryIds }

            val preselected = userCategories.map { cat ->
                val mapped = Category(
                    id = cat.id.toLong(),
                    name = cat.name,
                    order = cat.order.toLong(),
                    flags = cat.flags,
                    hidden = false,
                )
                when (cat) {
                    in commonCategories -> CheckboxState.State.Checked(mapped)
                    in mixCategories -> CheckboxState.TriState.Exclude(mapped)
                    else -> CheckboxState.State.None(mapped)
                }
            }.toImmutableList()

            mutableState.update {
                it.copy(dialog = Dialog.ChangeCategory(novelIds.toImmutableList(), preselected))
            }
        }
    }

    fun setNovelsCategories(
        novelIds: List<Long>,
        addCategories: List<Long>,
        removeCategories: List<Long>,
    ) {
        screenModelScope.launchNonCancellable {
            novelIds.distinct().forEach { novelId ->
                val current = novelCategoryRepository.getByNovelId(novelId).map { it.id }.toSet()
                Injekt.get<SetNovelCategories>()
                    .await(novelId, (current - removeCategories.toSet() + addCategories).toList())
            }
        }
    }

    fun showDeleteConfirmDialog() {
        mutableState.update { it.copy(dialog = Dialog.DeleteConfirm, deleteDialogDownloadFiles = false) }
    }

    fun toggleDeleteDialogDownloadFiles() {
        mutableState.update { it.copy(deleteDialogDownloadFiles = !it.deleteDialogDownloadFiles) }
    }

    fun showEditDialog() {
        val selected = mutableState.value.selectedItems
        if (selected.size == 1) {
            mutableState.update { it.copy(dialog = Dialog.EditNovel(selected.first().novel)) }
        }
    }

    fun updateNovelMetadata(
        novel: Novel,
        title: String,
        author: String?,
        lang: String?,
        selectedOverride: String,
    ) {
        screenModelScope.launch {
            runCatching {
                Injekt.get<UpdateNovel>().await(
                    NovelUpdate(
                        id = novel.id,
                        title = title.ifBlank { novel.title },
                        author = author?.ifBlank { null },
                        lang = lang?.ifBlank { null },
                    ),
                )
            }

            val overrideTargetId = novel.localFolder?.takeIf { it.isNotBlank() } ?: novel.id.toString()
            val dictPrefs = Injekt.get<eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences>()
            val novelOverrideKey = chimahon.dictionary.DictionaryProfileResolver.novelOverrideKey(overrideTargetId)
            dictPrefs.rawProfileOverride(novelOverrideKey).set(selectedOverride)

            closeDialog()
        }
    }

    fun clearImportResult() {
        mutableState.update { it.copy(importResult = null) }
    }

    fun closeDialog() {
        mutableState.update { it.copy(dialog = null) }
    }

    enum class SortMode {
        Alphabetical,
        DateAdded,
        LastRead,
        UnreadCount,
        TotalChapters,
        ReadingProgress,
        CharacterCount,
        LastUpdate,
        Random,
    }

    sealed interface Dialog {
        data class ChangeCategory(
            val novelIds: ImmutableList<Long>,
            val initialSelection: ImmutableList<CheckboxState<Category>>,
        ) : Dialog
        data object DeleteConfirm : Dialog
        data object SortFilter : Dialog
        data object Settings : Dialog
        data class EditNovel(val novel: Novel) : Dialog
    }

    @Immutable
    data class State(
        val isLoading: Boolean = true,
        val categories: ImmutableList<NovelCategory> = persistentListOf(),
        val items: ImmutableList<NovelLibraryItem> = persistentListOf(),
        val searchQuery: String? = null,
        val selection: ImmutableSet<Long> = persistentSetOf(),
        val activeCategoryIndex: Int = 0,
        val dialog: Dialog? = null,
        val sortMode: SortMode = SortMode.DateAdded,
        val sortDescending: Boolean = true,
        val categorySortOverrides: Map<String, Pair<SortMode, Boolean>> = emptyMap(),
        val filters: NovelLibraryFilters = NovelLibraryFilters(),
        val randomSeed: Long = 0L,
        val isImporting: Boolean = false,
        val importResult: Pair<Int, Int>? = null,
        val showHiddenCategories: Boolean = false,
        val index: NovelLibraryIndex = NovelLibraryIndex.Empty,
        val deleteDialogDownloadFiles: Boolean = false,
    ) {
        val hasActiveFilters: Boolean
            get() = filters.hasActiveFilters
        val isLibraryEmpty: Boolean
            get() = items.isEmpty()
        val selectionMode: Boolean
            get() = selection.isNotEmpty()
        val selectedItems: List<NovelLibraryItem>
            get() = if (selection.isEmpty()) emptyList() else items.filter { it.id in selection }

        fun activeSortForCurrentCategory(): Pair<SortMode, Boolean> {
            val catId = activeCategory?.id
            return (catId?.let { categorySortOverrides[it] }) ?: (sortMode to sortDescending)
        }

        val displayedCategories: List<NovelCategory>
            get() = index.displayedCategories

        val coercedActiveCategoryIndex: Int
            get() = activeCategoryIndex.coerceIn(0, (displayedCategories.size - 1).coerceAtLeast(0))

        val activeCategory: NovelCategory?
            get() = displayedCategories.getOrNull(coercedActiveCategoryIndex)

        fun getItemsForCategory(category: NovelCategory): List<NovelLibraryItem> {
            return index.itemsFor(category)
        }

        fun getItemCountForCategory(category: NovelCategory): Int {
            return index.countFor(category)
        }

        fun getToolbarTitle(
            defaultTitle: String,
            defaultCategoryTitle: String,
            showTabs: Boolean,
            showCount: Boolean,
        ): LibraryToolbarTitle {
            val category = activeCategory
            val categoryName = when {
                category == null -> defaultTitle
                category.isSystemCategory -> defaultCategoryTitle
                else -> category.name
            }
            val title = if (showTabs) defaultTitle else categoryName
            val count = when {
                !showCount -> null
                !showTabs && category != null -> getItemCountForCategory(category)
                else -> index.totalItemCount
            }
            return LibraryToolbarTitle(title, count)
        }
    }

    fun setSort(mode: SortMode, descending: Boolean) {
        val catId = mutableState.value.activeCategory?.id
        if (mode == SortMode.Random) {
            mutableState.update { it.copy(randomSeed = System.currentTimeMillis()) }
        }
        if (catId != null) {
            libraryPreferences.categorySortMode(catId).set(mode.name)
            libraryPreferences.categorySortDescending(catId).set(descending)
        } else {
            libraryPreferences.sortMode().set(mode.name)
            libraryPreferences.sortDescending().set(descending)
        }
        sortTrigger.value = System.nanoTime()
    }

    fun toggleFilter(pref: (NovelLibraryPreferences) -> Preference<TriState>) {
        val target = pref(libraryPreferences)
        target.set(target.get().next())
    }

    fun filterDownloaded() = libraryPreferences.filterDownloaded()
    fun filterUnread() = libraryPreferences.filterUnread()
    fun filterStarted() = libraryPreferences.filterStarted()
    fun filterBookmarked() = libraryPreferences.filterBookmarked()
    fun filterCompleted() = libraryPreferences.filterCompleted()
    fun filterLocal() = libraryPreferences.filterLocal()

    fun downloadBadge() = libraryPreferences.downloadBadge()
    fun unreadBadge() = libraryPreferences.unreadBadge()
    fun localBadge() = libraryPreferences.localBadge()
    fun languageBadge() = libraryPreferences.languageBadge()
    fun progressBadge() = libraryPreferences.progressBadge()

    /** Resolves the target directory & chapter ID to jump straight into reading for Continue Reading. */
    suspend fun resolveContinueTarget(item: NovelLibraryItem): Triple<java.io.File, Long?, Long?>? {
        val folder = item.localFolder ?: return null
        return withContext(Dispatchers.IO) {
            val chapters = runCatching {
                novelChapterRepository.getChaptersByNovelId(item.id).sortedBy { ch -> ch.chapterNumber }
            }.getOrNull().orEmpty()
            val latestHistoryId = runCatching {
                novelHistoryRepository.getLatestHistoryByNovelId(item.id)?.chapterId
            }.getOrNull()
            val targetChapter = chapters.firstOrNull { it.id == latestHistoryId && !it.read }
                ?: chapters.firstOrNull { !it.read }
                ?: chapters.firstOrNull { it.id == latestHistoryId }
                ?: chapters.firstOrNull()
            val volumeFileName = targetChapter?.url
                ?.takeIf { NovelLocalSource.isVolumeChapterUrl(it) }
                ?.let { NovelLocalSource.splitChapterUrl(it).second }
            val dir = LocalNovelFiles.ensureReadableDir(app, folder, volumeFileName)
                ?: BookStorage.getBookDirectory(app, folder)
            if (BookStorage.hasImportedBookContent(dir)) {
                Triple(dir, item.id, targetChapter?.id)
            } else {
                null
            }
        }
    }

    fun showSortDialog() {
        mutableState.update { it.copy(dialog = Dialog.SortFilter) }
    }

    fun showSettingsDialog() {
        mutableState.update { it.copy(dialog = Dialog.Settings) }
    }

    fun getColumnsPreferenceForOrientation(isLandscape: Boolean) = if (isLandscape) {
        libraryPreferences.landscapeColumns()
    } else {
        libraryPreferences.portraitColumns()
    }

    fun getDisplayMode() = libraryPreferences.displayMode()

    fun setDisplayMode(mode: LibraryDisplayMode) {
        libraryPreferences.displayMode().set(mode)
    }

    fun showTabs() = libraryPreferences.categoryTabs()

    fun showNumberOfItems() = libraryPreferences.categoryNumberOfItems()

    fun showHiddenCategories() = libraryPreferences.showHiddenCategories()

    fun openSingleVolumeDirectly() = libraryPreferences.openSingleVolumeDirectly()

    fun showContinueReadingButton() = libraryPreferences.showContinueReadingButton()

    fun getRandomItemForCurrentCategory(): NovelLibraryItem? {
        val s = mutableState.value
        val category = s.activeCategory ?: return null
        return s.getItemsForCategory(category).randomOrNull()
    }
}
