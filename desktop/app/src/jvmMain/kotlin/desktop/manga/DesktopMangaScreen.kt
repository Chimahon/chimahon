package desktop.manga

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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastAll
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastMap
import coil3.compose.AsyncImage
import dev.chrisbanes.haze.hazeSource
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.browse.RelatedMangaTitle
import eu.kanade.presentation.components.relativeDateText
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.presentation.manga.components.ChapterDownloadIndicator
import eu.kanade.presentation.manga.components.MangaBottomActionMenu
import eu.kanade.presentation.manga.components.MangaInfoButtons
import eu.kanade.presentation.manga.components.MangaToolbar
import eu.kanade.presentation.manga.components.MissingChapterCountListItem
import eu.kanade.presentation.manga.components.OutlinedButtonWithArrow
import eu.kanade.presentation.manga.components.PagePreviews
import eu.kanade.presentation.manga.components.RelatedMangasRow
import eu.kanade.presentation.manga.metadataDescription
import eu.kanade.presentation.util.MangaScreenParams
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.getNameForMangaInfo
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.ui.manga.ChapterList
import eu.kanade.tachiyomi.ui.manga.PagePreviewState
import eu.kanade.tachiyomi.ui.manga.pendingDownloadedOcrChapters
import exh.metadata.MetadataUtil
import exh.source.MERGED_SOURCE_ID
import exh.source.isEhBasedManga
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.source.model.StubSource
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.VerticalFastScroller
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.presentation.core.util.selectedBackground
import tachiyomi.source.local.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

private enum class ChapterQuickFilter(val label: String) {
    ALL("All"),
    UNREAD("Unread"),
    DOWNLOADED("Downloaded"),
    BOOKMARKED("Bookmarked"),
}

private val ShortDateFormatter = DateTimeFormatter.ofPattern("M/d/yy")

/**
 * Wide two-column desktop Manga Details screen backed by upstream
 * [eu.kanade.tachiyomi.ui.manga.MangaScreenModel.State.Success] and dialogs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopMangaScreen(params: MangaScreenParams) {
    val state = params.state
    val manga = state.manga
    val chapters = state.processedChapters
    val listItems = state.chapterListItems
    val isAnySelected = state.isAnySelected

    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    val relatedMangasEnabled by Injekt.get<SourcePreferences>().relatedMangas().collectAsState()
    val expandRelatedMangas by uiPreferences.expandRelatedMangas().collectAsState()
    val showRelatedMangasInOverflow by uiPreferences.relatedMangasInOverflow().collectAsState()
    val metadataDescription = metadataDescription(state.source)

    var selectedTab by remember { mutableIntStateOf(0) }
    var quickFilter by remember { mutableStateOf(ChapterQuickFilter.ALL) }
    var chapterQuery by remember { mutableStateOf("") }
    var descriptionExpanded by remember { mutableStateOf(false) }
    val chapterListState = rememberLazyListState()

    val filteredItems = remember(listItems, quickFilter, chapterQuery) {
        val q = chapterQuery.trim()
        listItems.filter { entry ->
            when (entry) {
                is ChapterList.MissingCount -> q.isEmpty() && quickFilter == ChapterQuickFilter.ALL
                is ChapterList.Item -> {
                    val matchesFilter = when (quickFilter) {
                        ChapterQuickFilter.ALL -> true
                        ChapterQuickFilter.UNREAD -> !entry.chapter.read
                        ChapterQuickFilter.DOWNLOADED -> entry.downloadState == Download.State.DOWNLOADED
                        ChapterQuickFilter.BOOKMARKED -> entry.chapter.bookmark
                    }
                    val matchesQuery = q.isEmpty() ||
                        entry.chapter.name.contains(q, ignoreCase = true) ||
                        (entry.chapter.scanlator?.contains(q, ignoreCase = true) == true)
                    matchesFilter && matchesQuery
                }
            }
        }
    }

    val totalChapters = state.chapters.size
    val readChapters = remember(state.chapters) { state.chapters.count { it.chapter.read } }
    val latestUpdateMs = remember(state.chapters, manga.lastUpdate) {
        state.chapters.maxOfOrNull { it.chapter.dateUpload }?.takeIf { it > 0L } ?: manga.lastUpdate
    }
    val hasUnread = remember(chapters) { chapters.fastAny { !it.chapter.read } }
    val isReading = remember(state.chapters) { state.chapters.fastAny { it.chapter.read } }

    BackHandler(onBack = {
        if (isAnySelected) {
            params.onAllChapterSelected(false)
        } else {
            params.navigateUp()
        }
    })

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .hazeSource(state = params.hazeState),
    ) {
        // Blurred cover backdrop behind the toolbar and upper header.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(300.dp),
        ) {
            AsyncImage(
                model = manga,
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
                val selectedChapterCount = remember(chapters) { chapters.count { it.selected } }
                MangaToolbar(
                    title = manga.title,
                    hasFilters = state.filterActive,
                    navigateUp = params.navigateUp,
                    onClickFilter = params.onFilterButtonClicked,
                    onClickShare = params.onShareClicked,
                    onClickDownload = params.onDownloadActionClicked,
                    onClickEditCategory = params.onEditCategoryClicked,
                    onClickRefresh = params.onRefresh,
                    onClickMigrate = params.onMigrateClicked,
                    onClickEditNotes = params.onEditNotesClicked,
                    onClickEditInfo = params.onEditInfoClicked.takeIf { manga.favorite },
                    onClickSourceSettings = params.onClickSourceSettingsClicked,
                    onClearManga = params.onClearManga,
                    onClearOcrCache = params.onClearOcrCache,
                    onOpenMangaFolder = params.onOpenMangaFolder,
                    onClickRelatedMangas = params.onRelatedMangasScreenClick.takeIf {
                        !expandRelatedMangas &&
                            showRelatedMangasInOverflow &&
                            manga.source != MERGED_SOURCE_ID
                    },
                    onClickRecommend = params.onRecommendClicked.takeIf { state.showRecommendationsInOverflow },
                    onClickMergedSettings = params.onMergedSettingsClicked.takeIf { manga.source == MERGED_SOURCE_ID },
                    onClickMerge = params.onMergeClicked.takeIf { state.showMergeInOverflow },
                    actionModeCounter = selectedChapterCount,
                    onCancelActionMode = { params.onAllChapterSelected(false) },
                    onSelectAll = { params.onAllChapterSelected(true) },
                    onInvertSelection = params.onInvertSelection,
                    titleAlphaProvider = { 1f },
                    backgroundAlphaProvider = { 0f },
                    onPaletteScreenClick = params.onPaletteScreenClick,
                    onClickDictionaryProfile = params.onClickDictionaryProfile,
                    onClickPreOcr = params.onClickPreOcr,
                    onClickMangaStats = params.onClickMangaStats,
                )
            },
            bottomBar = {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.BottomEnd,
                ) {
                    val selectedChapters = remember(chapters) { chapters.filter { it.selected } }
                    MangaBottomActionMenu(
                        visible = selectedChapters.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(0.55f),
                        onBookmarkClicked = {
                            params.onMultiBookmarkClicked(selectedChapters.fastMap { it.chapter }, true)
                        }.takeIf { selectedChapters.fastAny { !it.chapter.bookmark } },
                        onRemoveBookmarkClicked = {
                            params.onMultiBookmarkClicked(selectedChapters.fastMap { it.chapter }, false)
                        }.takeIf { selectedChapters.fastAll { it.chapter.bookmark } },
                        onMarkAsReadClicked = {
                            params.onMultiMarkAsReadClicked(selectedChapters.fastMap { it.chapter }, true)
                        }.takeIf { selectedChapters.fastAny { !it.chapter.read } },
                        onMarkAsUnreadClicked = {
                            params.onMultiMarkAsReadClicked(selectedChapters.fastMap { it.chapter }, false)
                        }.takeIf { selectedChapters.fastAny { it.chapter.read || it.chapter.lastPageRead > 0L } },
                        onMarkPreviousAsReadClicked = {
                            params.onMarkPreviousAsReadClicked(selectedChapters[0].chapter)
                        }.takeIf { selectedChapters.size == 1 },
                        onRunOcrClicked = {
                            params.onOcrChapters!!(selectedChapters.pendingDownloadedOcrChapters())
                        }.takeIf {
                            params.onOcrChapters != null && selectedChapters.pendingDownloadedOcrChapters().isNotEmpty()
                        },
                        onExportMokuroClicked = {
                            params.onExportMokuro!!(selectedChapters[0])
                        }.takeIf {
                            params.onExportMokuro != null && selectedChapters.size == 1 && selectedChapters[0].isOcrReady
                        },
                        onDownloadClicked = {
                            params.onDownloadChapter!!(selectedChapters.toList(), ChapterDownloadAction.START)
                        }.takeIf {
                            params.onDownloadChapter != null &&
                                selectedChapters.fastAny { it.downloadState != Download.State.DOWNLOADED }
                        },
                        onDeleteClicked = {
                            params.onMultiDeleteClicked(selectedChapters.fastMap { it.chapter })
                        }.takeIf {
                            selectedChapters.fastAny { it.downloadState == Download.State.DOWNLOADED }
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
                    // Left rail: cover, primary CTA, action buttons, metadata table.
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
                                model = manga,
                                contentDescription = manga.title,
                                contentScale = ContentScale.Crop,
                                onSuccess = { params.onCoverLoaded(manga.asMangaCover()) },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Button(
                            onClick = params.onContinueReading,
                            enabled = hasUnread,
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
                                    if (isReading) MR.strings.action_resume else MR.strings.action_start,
                                ),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        RailActionButton(
                            icon = if (manga.favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            label = if (manga.favorite) {
                                stringResource(MR.strings.in_library)
                            } else {
                                stringResource(MR.strings.add_to_library)
                            },
                            active = manga.favorite,
                            onClick = params.onAddToLibraryClicked,
                        )
                        Spacer(modifier = Modifier.height(5.dp))
                        RailActionButton(
                            icon = Icons.Outlined.Sync,
                            label = if (state.trackingCount > 0) {
                                "${stringResource(MR.strings.manga_tracking_tab)} (${state.trackingCount})"
                            } else {
                                stringResource(MR.strings.manga_tracking_tab)
                            },
                            active = state.trackingCount > 0,
                            onClick = params.onTrackingClicked,
                        )
                        val onWebView = params.onWebViewClicked
                        if (onWebView != null) {
                            Spacer(modifier = Modifier.height(5.dp))
                            RailActionButton(
                                icon = Icons.Outlined.Public,
                                label = stringResource(MR.strings.action_web_view),
                                active = false,
                                onClick = onWebView,
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Metadata key-value table matching desktop reference.
                        val statusText = statusLabel(manga.status)
                        val sourceName = remember(state.source, state.mergedData) {
                            state.source.getNameForMangaInfo(state.mergedData?.sources)
                        }
                        val sourceLang = remember(state.source, sourceName) {
                            state.source.lang
                                .takeIf { it.isNotBlank() && it != "other" && !sourceName.contains('(') }
                                ?.uppercase()
                        }
                        val authorText = remember(manga.author, manga.artist) {
                            listOfNotNull(
                                manga.author?.takeIf { it.isNotBlank() },
                                manga.artist?.takeIf { it.isNotBlank() && it != manga.author },
                            ).joinToString(", ")
                        }

                        if (authorText.isNotEmpty()) {
                            MetadataRow(label = "Author", value = authorText)
                        }
                        MetadataRow(
                            label = "Status",
                            value = statusText,
                            valueColor = if (manga.status == SManga.ONGOING.toLong() ||
                                manga.status == SManga.COMPLETED.toLong()
                            ) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        MetadataRow(
                            label = "Source",
                            value = sourceName,
                            suffix = sourceLang?.let { " ($it)" },
                            onClick = params.onSourceClick,
                        )
                        MetadataRow(label = "Chapters", value = totalChapters.toString())
                        MetadataRow(label = "Progress", value = "$readChapters / $totalChapters")
                        if (latestUpdateMs > 0L) {
                            MetadataRow(label = "Updated", value = relativeDateText(latestUpdateMs))
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = params.onRecommendClicked)
                                .padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "See Recommendations",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        metadataDescription?.invoke(
                            state,
                            params.onMetadataViewerClicked,
                        ) {
                            params.onSearch(it, false)
                        }

                        if (state.showMergeWithAnother) {
                            Spacer(modifier = Modifier.height(8.dp))
                            MangaInfoButtons(
                                showRecommendsButton = false,
                                showMergeWithAnotherButton = true,
                                onRecommendClicked = params.onRecommendClicked,
                                onMergeWithAnotherClicked = params.onMergeWithAnotherClicked,
                            )
                        }

                        if (state.pagePreviewsState !is PagePreviewState.Unused && params.previewsRowCount > 0) {
                            Spacer(modifier = Modifier.height(12.dp))
                            PagePreviews(
                                pagePreviewState = state.pagePreviewsState,
                                onOpenPage = params.onOpenPagePreview,
                                onMorePreviewsClicked = params.onMorePreviewsClicked,
                                rowCount = params.previewsRowCount,
                            )
                        }
                    }

                    // Right pane: header, tags, description, tabs, filters/search, chapter list.
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(top = 12.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                text = manga.title,
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.3).sp,
                                ),
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val genres = manga.genre.orEmpty().filter { it.isNotBlank() }
                        if (genres.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                genres.forEach { tag ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .combinedClickable(
                                                onClick = { params.onTagSearch(tag) },
                                                onLongClick = { params.onCopyTagToClipboard(tag) },
                                            ),
                                    ) {
                                        Text(
                                            text = tag,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }

                        val descriptionText = manga.description?.trim().orEmpty()
                        val notesText = manga.notes.trim()
                        if (descriptionText.isNotEmpty() || notesText.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateContentSize(),
                            ) {
                                if (descriptionText.isNotEmpty()) {
                                    Text(
                                        text = descriptionText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.86f),
                                        maxLines = if (descriptionExpanded) Int.MAX_VALUE else 4,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (notesText.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = notesText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = if (descriptionExpanded) Int.MAX_VALUE else 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { descriptionExpanded = !descriptionExpanded }
                                        .padding(vertical = 2.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = if (descriptionExpanded) {
                                            Icons.Rounded.KeyboardArrowUp
                                        } else {
                                            Icons.Rounded.KeyboardArrowDown
                                        },
                                        contentDescription = stringResource(
                                            if (descriptionExpanded) {
                                                MR.strings.manga_info_collapse
                                            } else {
                                                MR.strings.manga_info_expand
                                            },
                                        ),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        // Tabs: Chapters (count) | Suggestions
                        val suggestionsCount = state.relatedMangasSorted?.size ?: 0
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            TabHeader(
                                title = "Chapters",
                                badgeCount = chapters.size,
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                            )
                            TabHeader(
                                title = "Suggestions",
                                badgeCount = suggestionsCount.takeIf { it > 0 },
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                        if (selectedTab == 0) {
                            // Inline quick-filter pills + search input
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ChapterQuickFilter.entries.forEach { filter ->
                                        val isActive = quickFilter == filter
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (isActive) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.50f)
                                            },
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { quickFilter = filter },
                                        ) {
                                            Text(
                                                text = filter.label,
                                                style = MaterialTheme.typography.labelLarge.copy(
                                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                                                ),
                                                color = if (isActive) {
                                                    MaterialTheme.colorScheme.onPrimary
                                                } else {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                },
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }

                                SearchChaptersField(
                                    query = chapterQuery,
                                    onQueryChange = { chapterQuery = it },
                                    modifier = Modifier.width(240.dp),
                                )
                            }

                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                VerticalFastScroller(listState = chapterListState) {
                                    LazyColumn(
                                        state = chapterListState,
                                        modifier = Modifier.fillMaxSize(),
                                        contentPadding = PaddingValues(bottom = 24.dp),
                                    ) {
                                        items(
                                            items = filteredItems,
                                            key = { item ->
                                                when (item) {
                                                    is ChapterList.MissingCount -> "missing-${item.hashCode()}"
                                                    is ChapterList.Item -> "chapter-${item.id}"
                                                }
                                            },
                                        ) { item ->
                                            when (item) {
                                                is ChapterList.MissingCount -> {
                                                    MissingChapterCountListItem(count = item.count)
                                                }
                                                is ChapterList.Item -> {
                                                    DesktopChapterRow(
                                                        item = item,
                                                        manga = manga,
                                                        alwaysShowReadingProgress = state.alwaysShowReadingProgress,
                                                        isAnyChapterSelected = isAnySelected,
                                                        downloadIndicatorEnabled = !isAnySelected &&
                                                            !(state.mergedData?.manga?.get(item.chapter.mangaId) ?: manga).isLocal(),
                                                        onClick = {
                                                            when {
                                                                item.selected -> params.onChapterSelected(item, false, false)
                                                                isAnySelected -> params.onChapterSelected(item, true, false)
                                                                else -> params.onChapterClicked(item.chapter)
                                                            }
                                                        },
                                                        onLongClick = {
                                                            params.onChapterSelected(item, !item.selected, true)
                                                        },
                                                        onDownloadClick = params.onDownloadChapter?.let { dl ->
                                                            { action -> dl(listOf(item), action) }
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            // Suggestions tab
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(vertical = 12.dp),
                            ) {
                                if (state.source !is StubSource &&
                                    relatedMangasEnabled &&
                                    manga.source != MERGED_SOURCE_ID
                                ) {
                                    if (expandRelatedMangas && state.relatedMangasSorted?.isNotEmpty() == true) {
                                        RelatedMangaTitle(
                                            title = stringResource(KMR.strings.pref_source_related_mangas),
                                            subtitle = null,
                                            onClick = params.onRelatedMangasScreenClick,
                                            onLongClick = null,
                                        )
                                        RelatedMangasRow(
                                            relatedMangas = state.relatedMangasSorted,
                                            getMangaState = params.getMangaState,
                                            onMangaClick = params.onRelatedMangaClick,
                                            onMangaLongClick = params.onRelatedMangaLongClick,
                                        )
                                    } else {
                                        OutlinedButtonWithArrow(
                                            text = stringResource(KMR.strings.pref_source_related_mangas),
                                            onClick = params.onRelatedMangasScreenClick,
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "No suggestions available for this source.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 24.dp),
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

@Composable
private fun RailActionButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (active) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        },
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MetadataRow(
    label: String,
    value: String,
    suffix: String? = null,
    valueColor: Color = MaterialTheme.colorScheme.onBackground,
    onClick: (() -> Unit)? = null,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(onClick = onClick)
                    } else {
                        Modifier
                    },
                )
                .padding(vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = valueColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (suffix != null) {
                    Text(
                        text = suffix,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    }
}

@Composable
private fun TabHeader(
    title: String,
    badgeCount: Int?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
            .clickable(onClick = onClick)
            .padding(top = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(bottom = 8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                ),
                color = if (selected) {
                    MaterialTheme.colorScheme.onBackground
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (badgeCount != null) {
                Surface(
                    shape = CircleShape,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                ) {
                    Text(
                        text = badgeCount.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .width(if (selected) 72.dp else 0.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent),
        )
    }
}

@Composable
private fun SearchChaptersField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.50f),
        modifier = modifier.height(32.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        text = "Search chapters...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onBackground,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.size(18.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopChapterRow(
    item: ChapterList.Item,
    manga: Manga,
    alwaysShowReadingProgress: Boolean,
    isAnyChapterSelected: Boolean,
    downloadIndicatorEnabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownloadClick: ((ChapterDownloadAction) -> Unit)?,
) {
    val chapter = item.chapter
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()

    val title = if (manga.displayMode == Manga.CHAPTER_DISPLAY_NUMBER) {
        stringResource(MR.strings.display_mode_chapter, formatChapterNumber(chapter.chapterNumber))
    } else {
        chapter.name
    }

    val dateText = chapter.dateUpload.takeIf { it > 0L }?.let { ms ->
        if (manga.isEhBasedManga()) {
            MetadataUtil.EX_DATE_FORMAT.format(ZonedDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()))
        } else {
            val ageMs = System.currentTimeMillis() - ms
            if (ageMs in 0L..(7L * 86_400_000L)) {
                relativeDateText(ms)
            } else {
                ShortDateFormatter.format(ZonedDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()))
            }
        }
    }

    val pageText = chapter.lastPageRead
        .takeIf { (!chapter.read || alwaysShowReadingProgress) && it > 0L }
        ?.let { stringResource(MR.strings.chapter_progress, it + 1) }

    val metaText = listOfNotNull(dateText, pageText).joinToString(" · ")
    val textAlpha = if (chapter.read) DISABLED_ALPHA else 1f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .selectedBackground(item.selected)
            .background(
                if (hovered && !item.selected) {
                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f)
                } else {
                    Color.Transparent
                },
            )
            .hoverable(interactionSource)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.width(16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (!chapter.read) {
                Icon(
                    imageVector = Icons.Filled.Circle,
                    contentDescription = stringResource(MR.strings.unread),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(7.dp),
                )
            }
        }
        if (chapter.bookmark) {
            Icon(
                imageVector = Icons.Filled.Bookmark,
                contentDescription = stringResource(MR.strings.action_filter_bookmarked),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(end = 6.dp)
                    .size(15.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (!chapter.read) FontWeight.Medium else FontWeight.Normal,
                ),
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = textAlpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val scanlator = chapter.scanlator?.takeIf { it.isNotBlank() && item.showScanlator }
            val subLine = listOfNotNull(item.sourceName, scanlator).joinToString(" · ")
            if (subLine.isNotEmpty()) {
                Text(
                    text = subLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = textAlpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (metaText.isNotEmpty()) {
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = metaText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = textAlpha),
                maxLines = 1,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        ChapterDownloadIndicator(
            enabled = downloadIndicatorEnabled,
            downloadStateProvider = { item.downloadState },
            downloadProgressProvider = { item.downloadProgress },
            onClick = { onDownloadClick?.invoke(it) },
            isOcrReady = item.isOcrReady,
            isOcrRunning = item.isOcrRunning,
        )
    }
}

@Composable
private fun statusLabel(status: Long): String = when (status) {
    SManga.ONGOING.toLong() -> stringResource(MR.strings.ongoing)
    SManga.COMPLETED.toLong() -> stringResource(MR.strings.completed)
    SManga.LICENSED.toLong() -> stringResource(MR.strings.licensed)
    SManga.PUBLISHING_FINISHED.toLong() -> stringResource(MR.strings.publishing_finished)
    SManga.CANCELLED.toLong() -> stringResource(MR.strings.cancelled)
    SManga.ON_HIATUS.toLong() -> stringResource(MR.strings.on_hiatus)
    else -> stringResource(MR.strings.unknown)
}
