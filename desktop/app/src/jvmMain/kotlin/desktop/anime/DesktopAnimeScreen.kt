package desktop.anime

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAll
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastMap
import coil3.compose.AsyncImage
import eu.kanade.presentation.entries.anime.components.AnimeSeasonListItem
import eu.kanade.presentation.entries.anime.components.EpisodeDownloadAction
import eu.kanade.presentation.entries.anime.components.EpisodeDownloadIndicator
import eu.kanade.presentation.entries.components.EntryBottomActionMenu
import eu.kanade.presentation.entries.components.EntryToolbar
import eu.kanade.presentation.entries.components.ItemHeader
import eu.kanade.presentation.entries.components.MissingItemCountListItem
import eu.kanade.presentation.util.AnimeScreenParams
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.data.animedownload.model.AnimeDownload
import eu.kanade.tachiyomi.source.getNameForAnimeInfo
import eu.kanade.tachiyomi.ui.entries.anime.EpisodeList
import tachiyomi.domain.entries.anime.model.SeasonDisplayMode
import tachiyomi.domain.entries.anime.model.asAnimeCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.FastScrollLazyVerticalGrid
import tachiyomi.presentation.core.components.VerticalFastScroller
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.selectedBackground
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class EpisodeQuickFilter(val label: String) {
    ALL("All"),
    UNWATCHED("Unwatched"),
    DOWNLOADED("Downloaded"),
    BOOKMARKED("Bookmarked"),
}

private val AnimeShortDateFormatter = DateTimeFormatter.ofPattern("M/d/yy")

/**
 * Wide two-column desktop Anime Details screen matching [desktop.manga.DesktopMangaScreen].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopAnimeScreen(params: AnimeScreenParams) {
    val state = params.state
    val anime = state.anime
    val episodes = state.processedEpisodes
    val listItems = state.episodeListItems
    val isAnySelected = state.isAnySelected
    val hasSeasons = anime.fetchType == FetchType.Seasons

    var quickFilter by remember { mutableStateOf(EpisodeQuickFilter.ALL) }
    var episodeQuery by remember { mutableStateOf("") }
    var descriptionExpanded by remember { mutableStateOf(false) }
    val episodeListState = rememberLazyListState()

    val filteredItems = remember(listItems, quickFilter, episodeQuery) {
        val q = episodeQuery.trim()
        listItems.filter { entry ->
            when (entry) {
                is EpisodeList.MissingCount -> q.isEmpty() && quickFilter == EpisodeQuickFilter.ALL
                is EpisodeList.Item -> {
                    val matchesFilter = when (quickFilter) {
                        EpisodeQuickFilter.ALL -> true
                        EpisodeQuickFilter.UNWATCHED -> !entry.episode.seen
                        EpisodeQuickFilter.DOWNLOADED -> entry.downloadState == AnimeDownload.State.DOWNLOADED
                        EpisodeQuickFilter.BOOKMARKED -> entry.episode.bookmark
                    }
                    val matchesQuery = q.isEmpty() ||
                        entry.episode.name.contains(q, ignoreCase = true) ||
                        (entry.episode.scanlator?.contains(q, ignoreCase = true) == true)
                    matchesFilter && matchesQuery
                }
            }
        }
    }

    val totalEpisodes = state.episodes.size
    val watchedEpisodes = remember(state.episodes) { state.episodes.count { it.episode.seen } }
    val latestUpdateMs = remember(state.episodes, anime.lastUpdate) {
        state.episodes.maxOfOrNull { it.episode.dateUpload }?.takeIf { it > 0L } ?: anime.lastUpdate
    }
    val hasUnwatched = remember(episodes) { episodes.fastAny { !it.episode.seen } }
    val isWatching = remember(state.episodes) { state.episodes.fastAny { it.episode.seen || it.episode.lastSecondSeen > 0L } }

    BackHandler(onBack = {
        if (isAnySelected) {
            params.onAllEpisodeSelected(false)
        } else {
            params.navigateUp()
        }
    })

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Blurred cover backdrop
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(300.dp),
        ) {
            AsyncImage(
                model = anime,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(26.dp)
                    .alpha(0.32f),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.background.copy(alpha = 0.20f),
                                MaterialTheme.colorScheme.background.copy(alpha = 0.72f),
                                MaterialTheme.colorScheme.background,
                            ),
                        ),
                    ),
            )
        }

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                val selectedCount = remember(episodes) { episodes.count { it.selected } }
                EntryToolbar(
                    title = anime.title,
                    hasFilters = state.filterActive,
                    navigateUp = params.navigateUp,
                    onClickFilter = params.onFilterButtonClicked,
                    onClickShare = params.onShareClicked,
                    onClickDownload = params.onDownloadActionClicked,
                    onClickEditCategory = params.onEditCategoryClicked,
                    onClickRefresh = params.onRefresh,
                    onClickMigrate = params.onMigrateClicked,
                    onClickSettings = params.onSettingsClicked,
                    changeAnimeSkipIntro = params.changeAnimeSkipIntro,
                    onClickDictionaryProfile = params.onClickDictionaryProfile,
                    onClickRelatedAnime = params.onRelatedAnimeScreenClick,
                    actionModeCounter = selectedCount,
                    onCancelActionMode = { params.onAllEpisodeSelected(false) },
                    onSelectAll = { params.onAllEpisodeSelected(true) },
                    onInvertSelection = params.onInvertSelection,
                    titleAlphaProvider = { 1f },
                    backgroundAlphaProvider = { 0f },
                    isManga = false,
                )
            },
            bottomBar = {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.BottomEnd,
                ) {
                    val selected = remember(episodes) { episodes.filter { it.selected } }
                    EntryBottomActionMenu(
                        visible = selected.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(0.55f),
                        isManga = false,
                        onBookmarkClicked = {
                            params.onMultiBookmarkClicked(selected.fastMap { it.episode }, true)
                        }.takeIf { selected.fastAny { !it.episode.bookmark } },
                        onRemoveBookmarkClicked = {
                            params.onMultiBookmarkClicked(selected.fastMap { it.episode }, false)
                        }.takeIf { selected.fastAll { it.episode.bookmark } },
                        onFillermarkClicked = {
                            params.onMultiFillermarkClicked(selected.fastMap { it.episode }, true)
                        }.takeIf { selected.fastAny { !it.episode.fillermark } },
                        onRemoveFillermarkClicked = {
                            params.onMultiFillermarkClicked(selected.fastMap { it.episode }, false)
                        }.takeIf { selected.fastAll { it.episode.fillermark } },
                        onMarkAsViewedClicked = {
                            params.onMultiMarkAsSeenClicked(selected.fastMap { it.episode }, true)
                        }.takeIf { selected.fastAny { !it.episode.seen } },
                        onMarkAsUnviewedClicked = {
                            params.onMultiMarkAsSeenClicked(selected.fastMap { it.episode }, false)
                        }.takeIf { selected.fastAny { it.episode.seen || it.episode.lastSecondSeen > 0L } },
                        onMarkPreviousAsViewedClicked = {
                            params.onMarkPreviousAsSeenClicked(selected[0].episode)
                        }.takeIf { selected.size == 1 },
                        onDownloadClicked = {
                            params.onDownloadEpisode!!(selected.toList(), EpisodeDownloadAction.START)
                        }.takeIf {
                            params.onDownloadEpisode != null &&
                                selected.fastAny { it.downloadState != AnimeDownload.State.DOWNLOADED }
                        },
                        onDeleteClicked = {
                            params.onMultiDeleteClicked(selected.fastMap { it.episode })
                        }.takeIf {
                            selected.fastAny { it.downloadState == AnimeDownload.State.DOWNLOADED }
                        },
                    )
                }
            },
            snackbarHost = { SnackbarHost(hostState = params.snackbarHostState) },
        ) { contentPadding ->
            PullRefresh(
                refreshing = state.isRefreshingData,
                onRefresh = params.onRefresh,
                enabled = !isAnySelected,
                indicatorPadding = contentPadding,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(contentPadding)
                        .padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(32.dp),
                ) {
                    // Left rail: cover, Watch/Resume CTA, Library/Tracking/WebView, metadata.
                    Column(
                        modifier = Modifier
                            .width(264.dp)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 6.dp, bottom = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.64f)
                                .aspectRatio(2f / 3f)
                                .shadow(8.dp, RoundedCornerShape(10.dp))
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable(onClick = params.onCoverClicked),
                        ) {
                            AsyncImage(
                                model = anime,
                                contentDescription = anime.title,
                                contentScale = ContentScale.Crop,
                                onSuccess = { params.onCoverLoaded(anime.asAnimeCover()) },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        if (!hasSeasons) {
                            Button(
                                onClick = params.onContinueWatching,
                                enabled = hasUnwatched,
                                shape = CircleShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(38.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(
                                        if (isWatching) MR.strings.action_resume else MR.strings.action_start,
                                    ),
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        AnimeRailActionButton(
                            icon = if (anime.favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            label = if (anime.favorite) {
                                stringResource(MR.strings.in_library)
                            } else {
                                stringResource(MR.strings.add_to_library)
                            },
                            active = anime.favorite,
                            onClick = params.onAddToLibraryClicked,
                        )
                        val onTracking = params.onTrackingClicked
                        if (onTracking != null) {
                            Spacer(modifier = Modifier.height(5.dp))
                            AnimeRailActionButton(
                                icon = Icons.Outlined.Sync,
                                label = if (state.trackingCount > 0) {
                                    "${stringResource(MR.strings.manga_tracking_tab)} (${state.trackingCount})"
                                } else {
                                    stringResource(MR.strings.manga_tracking_tab)
                                },
                                active = state.trackingCount > 0,
                                onClick = onTracking,
                            )
                        }
                        val onWebView = params.onWebViewClicked
                        if (onWebView != null) {
                            Spacer(modifier = Modifier.height(5.dp))
                            AnimeRailActionButton(
                                icon = Icons.Outlined.Public,
                                label = stringResource(MR.strings.action_web_view),
                                active = false,
                                onClick = onWebView,
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        val studioText = remember(anime.author, anime.artist) {
                            listOfNotNull(
                                anime.author?.takeIf { it.isNotBlank() },
                                anime.artist?.takeIf { it.isNotBlank() && it != anime.author },
                            ).joinToString(", ")
                        }
                        val sourceName = remember(state.source) {
                            state.source.getNameForAnimeInfo()
                        }
                        val sourceLang = remember(state.source, sourceName) {
                            state.source.lang
                                .takeIf { it.isNotBlank() && it != "other" && !sourceName.contains('(') }
                                ?.uppercase()
                        }

                        if (studioText.isNotEmpty()) {
                            AnimeMetadataRow(label = "Studio", value = studioText)
                        }
                        AnimeMetadataRow(
                            label = "Status",
                            value = animeStatusLabel(anime.status),
                            valueColor = if (anime.status == SAnime.ONGOING.toLong() ||
                                anime.status == SAnime.COMPLETED.toLong()
                            ) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        AnimeMetadataRow(
                            label = "Source",
                            value = sourceName,
                            suffix = sourceLang?.let { " ($it)" },
                        )
                        if (!hasSeasons) {
                            AnimeMetadataRow(
                                label = "Episodes",
                                value = "$watchedEpisodes / $totalEpisodes watched",
                            )
                        }
                        if (latestUpdateMs > 0L) {
                            AnimeMetadataRow(
                                label = "Updated",
                                value = formatAnimeShortDate(latestUpdateMs),
                            )
                        }
                    }

                    // Right column: title, synopsis, tags, search + filters, episode list.
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(top = 6.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                text = anime.title,
                                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val desc = anime.description?.trim().orEmpty()
                        if (desc.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateContentSize()
                                    .clickable { descriptionExpanded = !descriptionExpanded },
                            ) {
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (descriptionExpanded) Int.MAX_VALUE else 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (desc.length > 180) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(top = 2.dp),
                                    ) {
                                        Text(
                                            text = if (descriptionExpanded) "Less" else "More",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Icon(
                                            imageVector = if (descriptionExpanded) {
                                                Icons.Rounded.KeyboardArrowUp
                                            } else {
                                                Icons.Rounded.KeyboardArrowDown
                                            },
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }

                        val genres = anime.genre.orEmpty().filter { it.isNotBlank() }
                        if (genres.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                genres.forEach { tag ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.combinedClickable(
                                            onClick = { params.onTagSearch(tag) },
                                            onLongClick = { params.onCopyTagToClipboard(tag) },
                                        ),
                                    ) {
                                        Text(
                                            text = tag,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Spacer(modifier = Modifier.height(10.dp))

                        if (hasSeasons) {
                            DesktopSeasonGrid(params, Modifier.weight(1f))
                            return@Column
                        }

                        // Search + quick filter bar
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = if (totalEpisodes == 1) "1 episode" else "$totalEpisodes episodes",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            EpisodeQuickFilter.entries.forEach { filter ->
                                val selected = quickFilter == filter
                                Surface(
                                    shape = CircleShape,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { quickFilter = filter },
                                ) {
                                    Text(
                                        text = filter.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.width(220.dp).height(34.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Search,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Box(modifier = Modifier.weight(1f)) {
                                        if (episodeQuery.isEmpty()) {
                                            Text(
                                                text = "Filter episodes...",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        BasicTextField(
                                            value = episodeQuery,
                                            onValueChange = { episodeQuery = it },
                                            singleLine = true,
                                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                                color = MaterialTheme.colorScheme.onSurface,
                                            ),
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    if (episodeQuery.isNotEmpty()) {
                                        IconButton(
                                            onClick = { episodeQuery = "" },
                                            modifier = Modifier.size(20.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Close,
                                                contentDescription = "Clear",
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            VerticalFastScroller(
                                listState = episodeListState,
                                topContentPadding = 0.dp,
                                endContentPadding = 0.dp,
                            ) {
                                LazyColumn(
                                    state = episodeListState,
                                    contentPadding = PaddingValues(bottom = if (isAnySelected) 72.dp else 16.dp),
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    items(
                                        items = filteredItems,
                                        key = { entry ->
                                            when (entry) {
                                                is EpisodeList.MissingCount -> "missing-${entry.id}"
                                                is EpisodeList.Item -> "ep-${entry.episode.id}"
                                            }
                                        },
                                    ) { entry ->
                                        when (entry) {
                                            is EpisodeList.MissingCount -> {
                                                MissingItemCountListItem(count = entry.count)
                                            }
                                            is EpisodeList.Item -> {
                                                DesktopEpisodeRow(
                                                    item = entry,
                                                    isAnySelected = isAnySelected,
                                                    onClick = {
                                                        if (isAnySelected) {
                                                            params.onEpisodeSelected(entry, !entry.selected, true, false)
                                                        } else {
                                                            params.onEpisodeClicked(entry.episode, params.alwaysUseExternalPlayer)
                                                        }
                                                    },
                                                    onLongClick = {
                                                        params.onEpisodeSelected(entry, !entry.selected, true, true)
                                                    },
                                                    onDownload = params.onDownloadEpisode?.let { dl ->
                                                        { action -> dl(listOf(entry), action) }
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopSeasonGrid(params: AnimeScreenParams, modifier: Modifier = Modifier) {
    val anime = params.state.anime
    val seasons = params.state.processedSeasons
    val gridSize = anime.seasonDisplayGridSize

    ItemHeader(
        enabled = true,
        itemCount = seasons.size,
        missingItemsCount = 0,
        onClick = params.onFilterButtonClicked,
        isManga = false,
        fetchType = anime.fetchType,
    )
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val containerHeight = constraints.maxHeight
        FastScrollLazyVerticalGrid(
            columns = if (gridSize == 0) GridCells.Adaptive(128.dp) else GridCells.Fixed(gridSize),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            items(
                items = seasons,
                key = { it.seasonAnime.anime.id },
                span = {
                    GridItemSpan(if (anime.seasonDisplayGridMode == SeasonDisplayMode.List) maxLineSpan else 1)
                },
            ) { item ->
                AnimeSeasonListItem(
                    anime = anime,
                    item = item,
                    containerHeight = containerHeight,
                    onSeasonClicked = params.onSeasonClicked,
                    onClickContinueWatching = params.onContinueWatchingClicked,
                )
            }
        }
    }
}

@Composable
private fun DesktopEpisodeRow(
    item: EpisodeList.Item,
    isAnySelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownload: ((EpisodeDownloadAction) -> Unit)?,
) {
    val episode = item.episode
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val textAlpha = if (episode.seen) DISABLED_ALPHA else 1f

    val metaParts = remember(episode.dateUpload, episode.scanlator, episode.lastSecondSeen, episode.totalSeconds) {
        buildList {
            if (episode.dateUpload > 0L) add(formatAnimeShortDate(episode.dateUpload))
            if (!episode.seen && episode.lastSecondSeen > 0L && episode.totalSeconds > 0L) {
                val pct = ((episode.lastSecondSeen * 100L) / episode.totalSeconds).coerceIn(1, 99)
                add("$pct% watched")
            }
            episode.scanlator?.takeIf { it.isNotBlank() }?.let { add(it) }
        }.joinToString("  •  ")
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .selectedBackground(item.selected)
            .background(
                if (!item.selected && hovered) {
                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f)
                } else {
                    Color.Transparent
                },
            )
            .hoverable(interactionSource)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        if (episode.bookmark) {
            Icon(
                imageVector = Icons.Filled.Bookmark,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp).padding(end = 4.dp),
            )
        } else if (!episode.seen) {
            Icon(
                imageVector = Icons.Filled.Circle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(8.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
        } else {
            Spacer(modifier = Modifier.width(16.dp))
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = episode.name,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (!episode.seen) FontWeight.Medium else FontWeight.Normal,
                ),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = textAlpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = textAlpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (onDownload != null) {
            EpisodeDownloadIndicator(
                enabled = !isAnySelected,
                modifier = Modifier.padding(start = 6.dp),
                downloadStateProvider = { item.downloadState },
                downloadProgressProvider = { item.downloadProgress },
                onClick = onDownload,
                fileSize = null,
            )
        }
    }
}

@Composable
private fun AnimeRailActionButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (active) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AnimeMetadataRow(
    label: String,
    value: String,
    suffix: String? = null,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 10.dp),
        )
        Text(
            text = value + (suffix ?: ""),
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = valueColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun animeStatusLabel(status: Long): String = when (status.toInt()) {
    SAnime.ONGOING -> "Ongoing"
    SAnime.COMPLETED -> "Completed"
    SAnime.LICENSED -> "Licensed"
    SAnime.PUBLISHING_FINISHED -> "Finished"
    SAnime.CANCELLED -> "Cancelled"
    SAnime.ON_HIATUS -> "On Hiatus"
    else -> "Unknown"
}

private fun formatAnimeShortDate(epochMs: Long): String = runCatching {
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(AnimeShortDateFormatter)
}.getOrDefault("")
