package chimahon.novel.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import chimahon.novel.manager.NovelSourceManager
import chimahon.novel.ui.detail.NovelDetailScreen
import eu.kanade.presentation.browse.components.InLibraryBadge
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.library.components.CommonMangaItemDefaults
import eu.kanade.presentation.library.components.MangaComfortableGridItem
import eu.kanade.presentation.library.components.MangaCompactGridItem
import eu.kanade.presentation.library.components.MangaListItem
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.sourcenovel.NovelSource
import eu.kanade.tachiyomi.sourcenovel.NovelsPageSource
import eu.kanade.tachiyomi.sourcenovel.model.SNNovel
import eu.kanade.tachiyomi.ui.browse.source.browse.SourceFilterDialog
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.plus
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.security.MessageDigest

data class BrowseNovelSourceScreen(
    private val serverId: String?,
    private val sourceId: Long,
    private val initialListing: BrowseNovelSourceScreenModel.Listing? = null,
) : Screen() {

    @Composable
    override fun Content() {
        if (sourceId == chimahon.novel.opds.OpdsSource.ID && initialListing !is BrowseNovelSourceScreenModel.Listing.Search) {
            chimahon.novel.opds.OpdsBrowseScreen().Content()
            return
        }
        val sourceManager = remember { Injekt.get<chimahon.novel.manager.NovelSourceManager>() }
        val sources by sourceManager.catalogueSources.collectAsState(initial = emptyList())
        val source = remember(sources, sourceId) { sources.find { it.id == sourceId } }
        val sourcesReady by sourceManager.isInitialized.collectAsState()
        val navigator = LocalNavigator.currentOrThrow
        if (source == null) {
            Scaffold(
                topBar = { scrollBehavior ->
                    AppBar(
                        title = sourceManager.getOrStub(sourceId).name,
                        navigateUp = navigator::pop,
                        scrollBehavior = scrollBehavior,
                    )
                },
            ) { paddingValues ->
                if (sourcesReady) {
                    EmptyScreen(
                        message = stringResource(MR.strings.source_not_installed, sourceManager.getOrStub(sourceId).name),
                        modifier = Modifier.padding(paddingValues),
                    )
                } else {
                    LoadingScreen(Modifier.padding(paddingValues))
                }
            }
            return
        }
        val screenModel = rememberScreenModel { BrowseNovelSourceScreenModel(sourceId, initialListing) }
        val state by screenModel.state.collectAsState()
        val libraryAction = novelBrowseLibraryActions()

        val snackbarHostState = remember { SnackbarHostState() }
        val retryLabel = stringResource(MR.strings.action_retry)
        LaunchedEffect(state.error) {
            val error = state.error ?: return@LaunchedEffect
            if (state.novels.isNotEmpty() && snackbarHostState.showSnackbar(
                    message = error,
                    actionLabel = retryLabel,
                    duration = SnackbarDuration.Indefinite,
                    withDismissAction = true,
                ) == SnackbarResult.ActionPerformed
            ) {
                screenModel.retry()
            }
        }

        // Manga parity: sources behind Cloudflare (e.g. hameln) come back
        // empty — opening the site in the WebView solves the challenge and
        // the bridge syncs the clearance cookies into plugin fetches.
        val openInWebView: () -> Unit = {
            val url = when (source) {
                is chimahon.novel.plugin.SimpleLNReaderSource -> source.baseUrl
                else -> null
            }
            if (!url.isNullOrBlank()) {
                navigator.push(
                    NovelWebViewScreen(
                        url = url,
                        initialTitle = source.name,
                    ),
                )
            }
        }
        val canOpenInWebView = source is chimahon.novel.plugin.SimpleLNReaderSource && source.baseUrl.isNotBlank()
        val hasSourceSettings by androidx.compose.runtime.produceState(initialValue = false, source.id) {
            value = when (source) {
                is chimahon.novel.plugin.SimpleLNReaderSource -> source.hasPluginSettings()
                is eu.kanade.tachiyomi.sourcenovel.NovelConfigurableSource -> true
                else -> false
            }
        }
        var searchQuery by rememberSaveable {
            mutableStateOf((initialListing as? BrowseNovelSourceScreenModel.Listing.Search)?.query)
        }

        Scaffold(
            topBar = {
                Column(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surface)
                        .pointerInput(Unit) {},
                ) {
                    BrowseNovelSourceToolbar(
                        searchQuery = searchQuery,
                        onSearchQueryChange = { query ->
                            searchQuery = query
                            if (query == null) {
                                screenModel.loadListing(BrowseNovelSourceScreenModel.Listing.Popular, reset = true)
                            }
                        },
                        source = source,
                        displayMode = screenModel.displayMode,
                        onDisplayModeChange = { screenModel.displayMode = it },
                        navigateUp = navigator::pop,
                        onSearch = screenModel::search,
                        onWebViewClick = openInWebView.takeIf { canOpenInWebView },
                        onSettingsClick = if (hasSourceSettings) {
                            {
                                navigator.push(
                                    eu.kanade.tachiyomi.ui.browse.novel.NovelSourcePreferencesScreen(source.id),
                                )
                            }
                        } else {
                            null
                        },
                    )

                    if (source is NovelsPageSource) {
                        var showFilterSheet by remember { mutableStateOf(false) }
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = MaterialTheme.padding.small),
                            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                        ) {
                            FilterChip(
                                selected = state.listing is BrowseNovelSourceScreenModel.Listing.Popular,
                                onClick = {
                                    searchQuery = null
                                    screenModel.resetFilters()
                                    screenModel.loadListing(BrowseNovelSourceScreenModel.Listing.Popular, reset = true)
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Favorite,
                                        contentDescription = null,
                                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                                    )
                                },
                                label = { Text(stringResource(MR.strings.popular)) },
                            )
                            if (source.supportsLatest) {
                                FilterChip(
                                    selected = state.listing is BrowseNovelSourceScreenModel.Listing.Latest,
                                    onClick = {
                                        searchQuery = null
                                        screenModel.resetFilters()
                                        screenModel.loadListing(BrowseNovelSourceScreenModel.Listing.Latest, reset = true)
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.NewReleases,
                                            contentDescription = null,
                                            modifier = Modifier.size(FilterChipDefaults.IconSize),
                                        )
                                    },
                                    label = { Text(stringResource(MR.strings.latest)) },
                                )
                            }
                            if (screenModel.currentFilters.isNotEmpty()) {
                                FilterChip(
                                    selected = false,
                                    onClick = { showFilterSheet = true },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.FilterList,
                                            contentDescription = null,
                                            modifier = Modifier.size(FilterChipDefaults.IconSize),
                                        )
                                    },
                                    label = { Text(stringResource(MR.strings.action_filter)) },
                                )
                            }
                        }
                        if (showFilterSheet) {
                            SourceFilterDialog(
                                onDismissRequest = { showFilterSheet = false },
                                filters = screenModel.currentFilters,
                                onReset = {
                                    screenModel.resetFilters()
                                },
                                onFilter = {
                                    val query = (screenModel.state.value.listing as? BrowseNovelSourceScreenModel.Listing.Search)?.query ?: ""
                                    screenModel.searchWithFilters(query, screenModel.currentFilters)
                                    showFilterSheet = false
                                },
                                onUpdate = {
                                    // Filters are mutated in-place; trigger recomposition by reassigning
                                    screenModel.setFilters(screenModel.currentFilters)
                                },
                                startExpanded = false,
                                savedSearches = persistentListOf(),
                                onSave = {},
                                onSavedSearch = {},
                                onSavedSearchPress = {},
                                onSavedSearchPressDesc = "",
                                shouldShowSavingButton = false,
                                openMangaDexRandom = null,
                                openMangaDexFollows = null,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            },
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        ) { paddingValues ->
            key(state.listingGeneration) {
                BrowseNovelSourceContent(
                    sourceId = source.id,
                    novels = state.novels,
                    isLoading = state.isLoading,
                    hasNextPage = state.hasNextPage,
                    loadedPage = state.loadedPage,
                    error = state.error,
                    columns = screenModel.getColumnsPreference(LocalConfiguration.current.orientation),
                    displayMode = screenModel.displayMode,
                    contentPadding = paddingValues,
                    onNovelClick = { navigator.push(NovelDetailScreen(it, sourceId)) },
                    onNovelLongClick = { libraryAction(it, source) },
                    onLoadMore = screenModel::loadNextPage,
                    onRequestCover = screenModel::requestCover,
                    onRetryClick = screenModel::retry,
                    onWebViewClick = openInWebView.takeIf { canOpenInWebView },
                    libraryUrls = state.libraryUrls,
                )
            }
        }
    }
}

@Composable
internal fun BrowseNovelSourceContent(
    sourceId: Long,
    novels: List<SNNovel>,
    isLoading: Boolean,
    hasNextPage: Boolean,
    error: String?,
    columns: GridCells,
    displayMode: LibraryDisplayMode,
    contentPadding: PaddingValues,
    onNovelClick: (SNNovel) -> Unit,
    onNovelLongClick: (SNNovel) -> Unit,
    onLoadMore: () -> Unit,
    onRequestCover: (SNNovel) -> Unit,
    onRetryClick: () -> Unit,
    onWebViewClick: (() -> Unit)? = null,
    loadedPage: Int = 0,
    libraryUrls: Set<String> = emptySet(),
) {
    val gridState = rememberLazyGridState()
    LaunchedEffect(
        gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index,
        novels.size,
        isLoading,
        hasNextPage,
        loadedPage,
        error,
        displayMode,
    ) {
        if ((displayMode == LibraryDisplayMode.List && novels.isNotEmpty()) || isLoading || !hasNextPage || error != null) {
            return@LaunchedEffect
        }
        val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        if (novels.isEmpty() || lastVisible >= novels.size - 3) onLoadMore()
    }
    if (novels.isEmpty() && isLoading) {
        LoadingScreen(Modifier.padding(contentPadding))
        return
    }

    if (novels.isEmpty()) {
        EmptyScreen(
            modifier = Modifier.padding(contentPadding),
            message = error ?: stringResource(MR.strings.no_results_found),
            // Same action set as manga browse: retry first, then WebView.
            actions = listOfNotNull(
                EmptyScreenAction(
                    stringRes = MR.strings.action_retry,
                    icon = Icons.Outlined.Refresh,
                    onClick = onRetryClick,
                ),
                if (onWebViewClick != null) {
                    EmptyScreenAction(
                        stringRes = MR.strings.action_open_in_web_view,
                        icon = Icons.Outlined.Public,
                        onClick = onWebViewClick,
                    )
                } else {
                    null
                },
            ).toImmutableList(),
        )
        return
    }

    when (displayMode) {
        LibraryDisplayMode.ComfortableGrid -> {
            BrowseNovelSourceComfortableGrid(
                novels = novels,
                gridState = gridState,
                sourceId = sourceId,
                columns = columns,
                contentPadding = contentPadding,
                isLoading = isLoading,
                onNovelClick = onNovelClick,
                onNovelLongClick = onNovelLongClick,
                onRequestCover = onRequestCover,
                usePanoramaCover = false,
                libraryUrls = libraryUrls,
            )
        }
        LibraryDisplayMode.ComfortableGridPanorama -> {
            BrowseNovelSourceComfortableGrid(
                novels = novels,
                gridState = gridState,
                sourceId = sourceId,
                columns = columns,
                contentPadding = contentPadding,
                isLoading = isLoading,
                onNovelClick = onNovelClick,
                onNovelLongClick = onNovelLongClick,
                onRequestCover = onRequestCover,
                usePanoramaCover = true,
                libraryUrls = libraryUrls,
            )
        }
        LibraryDisplayMode.List -> {
            BrowseNovelSourceList(
                novels = novels,
                sourceId = sourceId,
                contentPadding = contentPadding,
                isLoading = isLoading,
                hasNextPage = hasNextPage,
                onNovelClick = onNovelClick,
                onNovelLongClick = onNovelLongClick,
                onRequestCover = onRequestCover,
                onLoadMore = onLoadMore,
                loadedPage = loadedPage,
                error = error,
                libraryUrls = libraryUrls,
            )
        }
        else -> {
            BrowseNovelSourceCompactGrid(
                novels = novels,
                gridState = gridState,
                sourceId = sourceId,
                columns = columns,
                contentPadding = contentPadding,
                isLoading = isLoading,
                onNovelClick = onNovelClick,
                onNovelLongClick = onNovelLongClick,
                onRequestCover = onRequestCover,
                showTitle = displayMode != LibraryDisplayMode.CoverOnlyGrid,
                libraryUrls = libraryUrls,
            )
        }
    }
}

@Composable
private fun BrowseNovelSourceCompactGrid(
    novels: List<SNNovel>,
    gridState: LazyGridState,
    sourceId: Long,
    columns: GridCells,
    contentPadding: PaddingValues,
    isLoading: Boolean,
    onNovelClick: (SNNovel) -> Unit,
    onNovelLongClick: (SNNovel) -> Unit,
    onRequestCover: (SNNovel) -> Unit,
    showTitle: Boolean,
    libraryUrls: Set<String>,
) {
    LazyVerticalGrid(
        state = gridState,
        columns = columns,
        contentPadding = contentPadding + PaddingValues(8.dp),
        verticalArrangement = Arrangement.spacedBy(CommonMangaItemDefaults.GridVerticalSpacer),
        horizontalArrangement = Arrangement.spacedBy(CommonMangaItemDefaults.GridHorizontalSpacer),
    ) {
        items(novels, key = { it.url }) { novel ->
            LaunchedEffect(novel.url) { onRequestCover(novel) }
            MangaCompactGridItem(
                title = novel.title.takeIf { showTitle },
                coverData = MangaCover(
                    mangaId = stableStringHash(novel.url),
                    sourceId = sourceId,
                    isMangaFavorite = false,
                    ogUrl = novel.thumbnail_url,
                    lastModified = 0L,
                ),
                onClick = { onNovelClick(novel) },
                onLongClick = { onNovelLongClick(novel) },
                coverAlpha = if (novel.url in libraryUrls) CommonMangaItemDefaults.BrowseFavoriteCoverAlpha else 1f,
                coverBadgeStart = { InLibraryBadge(enabled = novel.url in libraryUrls) },
            )
        }
        if (isLoading) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

@Composable
private fun BrowseNovelSourceComfortableGrid(
    novels: List<SNNovel>,
    gridState: LazyGridState,
    sourceId: Long,
    columns: GridCells,
    contentPadding: PaddingValues,
    isLoading: Boolean,
    onNovelClick: (SNNovel) -> Unit,
    onNovelLongClick: (SNNovel) -> Unit,
    onRequestCover: (SNNovel) -> Unit,
    usePanoramaCover: Boolean,
    libraryUrls: Set<String>,
) {
    LazyVerticalGrid(
        state = gridState,
        columns = columns,
        contentPadding = contentPadding + PaddingValues(8.dp),
        verticalArrangement = Arrangement.spacedBy(CommonMangaItemDefaults.GridVerticalSpacer),
        horizontalArrangement = Arrangement.spacedBy(CommonMangaItemDefaults.GridHorizontalSpacer),
    ) {
        items(novels, key = { it.url }) { novel ->
            LaunchedEffect(novel.url) { onRequestCover(novel) }
            MangaComfortableGridItem(
                title = novel.title,
                coverData = MangaCover(
                    mangaId = stableStringHash(novel.url),
                    sourceId = sourceId,
                    isMangaFavorite = false,
                    ogUrl = novel.thumbnail_url,
                    lastModified = 0L,
                ),
                usePanoramaCover = usePanoramaCover,
                onClick = { onNovelClick(novel) },
                onLongClick = { onNovelLongClick(novel) },
                coverAlpha = if (novel.url in libraryUrls) CommonMangaItemDefaults.BrowseFavoriteCoverAlpha else 1f,
                coverBadgeStart = { InLibraryBadge(enabled = novel.url in libraryUrls) },
            )
        }
        if (isLoading) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

/**
 * Row-per-novel browse layout. Carries its own [androidx.compose.foundation.lazy.LazyListState]
 * and load-more effect: the grid state above belongs to a LazyGridState and observes nothing
 * while a list is showing, which is exactly how infinite scroll silently stops working.
 */
@Composable
private fun BrowseNovelSourceList(
    novels: List<SNNovel>,
    sourceId: Long,
    contentPadding: PaddingValues,
    isLoading: Boolean,
    hasNextPage: Boolean,
    onNovelClick: (SNNovel) -> Unit,
    onNovelLongClick: (SNNovel) -> Unit,
    onRequestCover: (SNNovel) -> Unit,
    onLoadMore: () -> Unit,
    loadedPage: Int,
    error: String?,
    libraryUrls: Set<String>,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(
        listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index,
        novels.size,
        isLoading,
        hasNextPage,
        loadedPage,
        error,
    ) {
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@LaunchedEffect
        if (lastVisible >= novels.size - 3 && hasNextPage && !isLoading && error == null) {
            onLoadMore()
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items(novels, key = { it.url }) { novel ->
            LaunchedEffect(novel.url) { onRequestCover(novel) }
            MangaListItem(
                title = novel.title,
                coverData = MangaCover(
                    mangaId = stableStringHash(novel.url),
                    sourceId = sourceId,
                    isMangaFavorite = false,
                    ogUrl = novel.thumbnail_url,
                    lastModified = 0L,
                ),
                badge = { InLibraryBadge(enabled = novel.url in libraryUrls) },
                coverAlpha = if (novel.url in libraryUrls) CommonMangaItemDefaults.BrowseFavoriteCoverAlpha else 1f,
                onClick = { onNovelClick(novel) },
                onLongClick = { onNovelLongClick(novel) },
            )
        }
        if (isLoading) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

private fun stableStringHash(input: String): Long {
    val hash = MessageDigest.getInstance("MD5").digest(input.toByteArray())
    return (0..7).fold(0L) { acc, i ->
        acc or ((hash[i].toLong() and 0xff) shl (8 * (7 - i)))
    } and Long.MAX_VALUE
}
