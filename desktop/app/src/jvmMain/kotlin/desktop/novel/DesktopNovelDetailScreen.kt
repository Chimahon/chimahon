package desktop.novel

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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import chimahon.novel.ui.detail.Dialog
import chimahon.novel.ui.detail.FileDownloadState
import chimahon.novel.ui.detail.NovelChapterItem
import chimahon.novel.ui.detail.NovelSort
import coil3.compose.AsyncImage
import eu.kanade.presentation.entries.DownloadAction
import eu.kanade.presentation.entries.components.EntryBottomActionMenu
import eu.kanade.presentation.entries.components.EntryToolbar
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.presentation.manga.components.ChapterDownloadIndicator
import eu.kanade.presentation.util.NovelDetailScreenParams
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.sourcenovel.model.SNNovel
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.VerticalFastScroller
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.selectedBackground
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class NovelQuickFilter(val label: String) {
    ALL("All"),
    UNREAD("Unread"),
    DOWNLOADED("Downloaded"),
    BOOKMARKED("Bookmarked"),
}

private val NovelShortDateFormatter = DateTimeFormatter.ofPattern("M/d/yy")

/**
 * Wide two-column desktop Novel Details screen matching [desktop.manga.DesktopMangaScreen].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopNovelDetailScreen(params: NovelDetailScreenParams) {
    val state = params.state
    val novel = state.novel
    val chapters = state.chapters
    val isAnySelected = state.selectionMode
    val screenModel = params.screenModel
    val downloadManager = params.downloadManager
    val downloadQueue by downloadManager.queueState.collectAsState()

    var quickFilter by remember { mutableStateOf(NovelQuickFilter.ALL) }
    var chapterQuery by remember { mutableStateOf("") }
    var descriptionExpanded by remember { mutableStateOf(false) }
    val chapterListState = rememberLazyListState()

    val filteredChapters = remember(params.visibleChapters, quickFilter, chapterQuery, downloadQueue) {
        val q = chapterQuery.trim()
        params.visibleChapters.filter { item ->
            val downloaded = downloadManager.isDownloaded(item.id)
            val matchesFilter = when (quickFilter) {
                NovelQuickFilter.ALL -> true
                NovelQuickFilter.UNREAD -> !item.isRead
                NovelQuickFilter.DOWNLOADED -> downloaded
                NovelQuickFilter.BOOKMARKED -> item.isBookmarked
            }
            val matchesQuery = q.isEmpty() ||
                item.snChapter.name.contains(q, ignoreCase = true) ||
                (item.snChapter.scanlator?.contains(q, ignoreCase = true) == true)
            matchesFilter && matchesQuery
        }
    }

    val totalChapters = chapters.size
    val readChapters = remember(chapters) { chapters.count { it.isRead } }
    val hasUnread = remember(chapters) { chapters.fastAny { !it.isRead } }
    val isReading = remember(chapters) { chapters.fastAny { it.isRead || it.lastPageRead > 0L } }
    val selectedChapterCount = remember(chapters, state.selectedChapters) {
        chapters.count { it.id in state.selectedChapters }
    }

    BackHandler(enabled = isAnySelected) {
        screenModel.clearSelection()
    }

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
                model = novel.thumbnail_url,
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
                EntryToolbar(
                    title = novel.title,
                    hasFilters = state.sortMode != NovelSort.SORT_SOURCE || !state.sortDescending ||
                        state.downloadedOnly || state.unreadOnly || state.bookmarkedOnly,
                    navigateUp = params.navigateUp,
                    onClickFilter = params.onShowChapterSettings,
                    onClickShare = params.onShare,
                    onClickDownload = (
                        { action: DownloadAction -> screenModel.downloadChapters(action) }
                        ).takeIf { state.dbNovel != null && !params.isLocalSource && !state.isDownloadSource },
                    onClickEditCategory = params.onEditCategory,
                    onClickRefresh = { screenModel.refresh() },
                    onClickMigrate = null,
                    onClickSettings = null,
                    changeAnimeSkipIntro = null,
                    onClickDictionaryProfile = { screenModel.showSetDictionaryProfileDialog() },
                    onClickRelatedAnime = null,
                    actionModeCounter = selectedChapterCount,
                    onCancelActionMode = screenModel::clearSelection,
                    onSelectAll = screenModel::selectAll,
                    onInvertSelection = screenModel::invertSelection,
                    titleAlphaProvider = { 1f },
                    backgroundAlphaProvider = { 0f },
                    isManga = true,
                )
            },
            bottomBar = {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.BottomEnd,
                ) {
                    val selectedItems = remember(chapters, state.selectedChapters) {
                        chapters.filter { it.id in state.selectedChapters }
                    }
                    EntryBottomActionMenu(
                        visible = isAnySelected,
                        modifier = Modifier.fillMaxWidth(0.55f),
                        isManga = true,
                        onBookmarkClicked = {
                            screenModel.markSelectedChaptersBookmark(true)
                        }.takeIf { selectedItems.fastAny { !it.isBookmarked } },
                        onRemoveBookmarkClicked = {
                            screenModel.markSelectedChaptersBookmark(false)
                        }.takeIf { selectedItems.fastAll { it.isBookmarked } },
                        onMarkAsViewedClicked = {
                            screenModel.markSelectedChaptersRead(true)
                        }.takeIf { selectedItems.fastAny { !it.isRead } },
                        onMarkAsUnviewedClicked = {
                            screenModel.markSelectedChaptersRead(false)
                        }.takeIf { selectedItems.fastAny { it.isRead || it.lastPageRead > 0L } },
                        onMarkPreviousAsViewedClicked = {
                            screenModel.markSelectedPreviousAsRead()
                        },
                        onDownloadClicked = {
                            screenModel.downloadSelectedChapters()
                        }.takeIf {
                            state.dbNovel != null && !params.isLocalSource && !state.isDownloadSource &&
                                selectedItems.fastAny { !downloadManager.isDownloaded(it.id) }
                        },
                        onDeleteClicked = {
                            screenModel.showDialog(Dialog.DeleteChapters)
                        }.takeIf {
                            state.dbNovel != null && !params.isLocalSource && !state.isDownloadSource &&
                                selectedItems.fastAny { downloadManager.isDownloaded(it.id) }
                        },
                    )
                }
            },
            snackbarHost = { SnackbarHost(hostState = params.snackbarHostState) },
        ) { contentPadding ->
            PullRefresh(
                refreshing = state.isRefreshingData,
                onRefresh = { screenModel.refresh() },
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
                    // Left rail: cover, Start/Resume CTA, Library/WebView, metadata.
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
                                .clickable(onClick = params.onOpenCover),
                        ) {
                            AsyncImage(
                                model = novel.thumbnail_url,
                                contentDescription = novel.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        if (state.isDownloadSource) {
                            val dl = state.fileDownload
                            Button(
                                onClick = { screenModel.downloadBookFile() },
                                enabled = dl !is FileDownloadState.Downloading,
                                shape = CircleShape,
                                modifier = Modifier.fillMaxWidth().height(38.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = when (dl) {
                                        is FileDownloadState.Downloading -> "Downloading..."
                                        is FileDownloadState.Done -> "Downloaded"
                                        else -> "Download Book"
                                    },
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                )
                            }
                            if (dl is FileDownloadState.Downloading) {
                                Spacer(modifier = Modifier.height(6.dp))
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        } else {
                            Button(
                                onClick = params.onContinueReading,
                                enabled = hasUnread && !params.openingChapter,
                                shape = CircleShape,
                                modifier = Modifier.fillMaxWidth().height(38.dp),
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
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        NovelRailActionButton(
                            icon = if (state.isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            label = if (state.isFavorite) {
                                stringResource(MR.strings.in_library)
                            } else {
                                stringResource(MR.strings.add_to_library)
                            },
                            active = state.isFavorite,
                            onClick = { screenModel.toggleFavorite() },
                        )
                        val onWebView = params.onOpenWebView
                        if (onWebView != null) {
                            Spacer(modifier = Modifier.height(5.dp))
                            NovelRailActionButton(
                                icon = Icons.Outlined.Public,
                                label = stringResource(MR.strings.action_web_view),
                                active = false,
                                onClick = onWebView,
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        val authorText = remember(novel.author, novel.artist) {
                            listOfNotNull(
                                novel.author?.takeIf { it.isNotBlank() },
                                novel.artist?.takeIf { it.isNotBlank() && it != novel.author },
                            ).joinToString(", ")
                        }
                        if (authorText.isNotEmpty()) {
                            NovelMetadataRow(label = "Author", value = authorText)
                        }
                        NovelMetadataRow(
                            label = "Status",
                            value = novelStatusLabel(novel.status),
                            valueColor = if (novel.status == SNNovel.ONGOING || novel.status == SNNovel.COMPLETED) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        NovelMetadataRow(
                            label = "Source",
                            value = params.source.name,
                            suffix = params.source.lang.takeIf { it.isNotBlank() && it != "other" }
                                ?.uppercase()?.let { " ($it)" },
                        )
                        if (!state.isDownloadSource) {
                            NovelMetadataRow(
                                label = "Chapters",
                                value = "$readChapters / $totalChapters read",
                            )
                        }
                        if (novel.lastUpdate > 0L) {
                            NovelMetadataRow(
                                label = "Updated",
                                value = formatNovelShortDate(novel.lastUpdate),
                            )
                        }
                    }

                    // Right column: title, synopsis, tags, search + filters, chapter list.
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(top = 6.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                text = novel.title,
                                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val desc = novel.description?.trim().orEmpty()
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

                        val genres = remember(novel.genre) {
                            novel.genre?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()
                        }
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
                                            onLongClick = { params.onCopyTag(tag) },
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

                        if (state.isDownloadSource) {
                            Text(
                                text = "Use the Download Book button on the left to save this novel to your local library.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            // Search + quick filter bar
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = if (totalChapters == 1) "1 chapter" else "$totalChapters chapters",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                NovelQuickFilter.entries.forEach { filter ->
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
                                            if (chapterQuery.isEmpty()) {
                                                Text(
                                                    text = "Filter chapters...",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            BasicTextField(
                                                value = chapterQuery,
                                                onValueChange = { chapterQuery = it },
                                                singleLine = true,
                                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                ),
                                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                        if (chapterQuery.isNotEmpty()) {
                                            IconButton(
                                                onClick = { chapterQuery = "" },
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
                                    listState = chapterListState,
                                    topContentPadding = 0.dp,
                                    endContentPadding = 0.dp,
                                ) {
                                    LazyColumn(
                                        state = chapterListState,
                                        contentPadding = PaddingValues(bottom = if (isAnySelected) 72.dp else 16.dp),
                                        modifier = Modifier.fillMaxSize(),
                                    ) {
                                        items(
                                            items = filteredChapters,
                                            key = { "novel-ch-${it.id}" },
                                        ) { item ->
                                            val isSelected = item.id in state.selectedChapters
                                            val dlState = when {
                                                downloadManager.isDownloaded(item.id) -> Download.State.DOWNLOADED
                                                downloadQueue.any { it.chapterId == item.id } -> Download.State.DOWNLOADING
                                                else -> Download.State.NOT_DOWNLOADED
                                            }
                                            DesktopNovelChapterRow(
                                                item = item,
                                                selected = isSelected,
                                                isAnySelected = isAnySelected,
                                                downloadState = dlState,
                                                showDownload = state.dbNovel != null && !params.isLocalSource,
                                                onClick = {
                                                    if (isAnySelected) {
                                                        screenModel.toggleChapterSelection(item.id)
                                                    } else {
                                                        params.onOpenChapter(item)
                                                    }
                                                },
                                                onLongClick = { screenModel.toggleChapterSelection(item.id, fromLongPress = true) },
                                                onDownload = { action ->
                                                    when (action) {
                                                        ChapterDownloadAction.START -> screenModel.downloadChapter(item)
                                                        ChapterDownloadAction.START_NOW -> screenModel.downloadChapter(item, startNow = true)
                                                        ChapterDownloadAction.CANCEL -> screenModel.cancelChapterDownload(item)
                                                        ChapterDownloadAction.DELETE -> screenModel.deleteChapterDownload(item)
                                                        else -> Unit
                                                    }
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

@Composable
private fun DesktopNovelChapterRow(
    item: NovelChapterItem,
    selected: Boolean,
    isAnySelected: Boolean,
    downloadState: Download.State,
    showDownload: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownload: (ChapterDownloadAction) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val textAlpha = if (item.isRead) DISABLED_ALPHA else 1f
    val metaParts = remember(item.snChapter.date_upload, item.snChapter.scanlator) {
        buildList {
            if (item.snChapter.date_upload > 0L) add(formatNovelShortDate(item.snChapter.date_upload))
            item.snChapter.scanlator?.takeIf { it.isNotBlank() }?.let { add(it) }
        }.joinToString("  •  ")
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .selectedBackground(selected)
            .background(
                if (!selected && hovered) {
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
        if (item.isBookmarked) {
            Icon(
                imageVector = Icons.Filled.Bookmark,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp).padding(end = 4.dp),
            )
        } else if (!item.isRead) {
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
                text = item.snChapter.name,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (!item.isRead) FontWeight.Medium else FontWeight.Normal,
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

        if (showDownload) {
            ChapterDownloadIndicator(
                enabled = !isAnySelected,
                modifier = Modifier.padding(start = 6.dp),
                downloadStateProvider = { downloadState },
                downloadProgressProvider = { 0 },
                onClick = onDownload,
            )
        }
    }
}

@Composable
private fun NovelRailActionButton(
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
private fun NovelMetadataRow(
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

private fun novelStatusLabel(status: Int): String = when (status) {
    SNNovel.ONGOING -> "Ongoing"
    SNNovel.COMPLETED -> "Completed"
    SNNovel.LICENSED -> "Licensed"
    SNNovel.PUBLISHING_FINISHED -> "Finished"
    SNNovel.CANCELLED -> "Cancelled"
    SNNovel.ON_HIATUS -> "On Hiatus"
    else -> "Unknown"
}

private fun formatNovelShortDate(epochMs: Long): String = runCatching {
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(NovelShortDateFormatter)
}.getOrDefault("")
