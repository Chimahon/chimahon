package chimahon.novel.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.Highlight
import androidx.compose.material.icons.outlined.QueryStats
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material.icons.outlined.ViewDay
import androidx.compose.material.icons.outlined.ViewStream
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.reader.components.ChapterNavigator
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.theme.LocalEInkMode

private val novelBarsSlideSpec = tween<IntOffset>(200)
private val novelBarsFadeSpec = tween<Float>(150)

@Composable
fun NovelReaderAppBars(
    visible: Boolean,
    bookTitle: String,
    chapterTitle: String?,
    progress: Double,
    pageIndex: Int,
    pageCount: Int,
    verticalWriting: Boolean,
    continuousMode: Boolean,
    enabledPrevious: Boolean,
    enabledNext: Boolean,
    onBack: () -> Unit,
    onToggleHud: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onSeekPage: (Int) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenChapters: () -> Unit,
    onOpenHighlights: () -> Unit,
    onOpenStatistics: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleContinuousMode: () -> Unit,
    onToggleVerticalWriting: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val eInkMode = LocalEInkMode.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val backgroundColor = if (eInkMode) {
        MaterialTheme.colorScheme.surface
    } else {
        MaterialTheme.colorScheme
            .surfaceColorAtElevation(3.dp)
            .copy(alpha = if (isDark) 0.9f else 0.95f)
    }
    val iconColor = MaterialTheme.colorScheme.primary
    val safeTotalPages = pageCount.coerceAtLeast(1)
    val safeCurrentPage = (pageIndex + 1).coerceIn(1, safeTotalPages)
    val progressPercent = "${(progress.coerceIn(0.0, 1.0) * 100).toInt()}%"

    Column(modifier = modifier.fillMaxHeight()) {
        AnimatedVisibility(
            visible = visible,
            enter = if (eInkMode) {
                EnterTransition.None
            } else {
                slideInVertically(initialOffsetY = { -it }, animationSpec = novelBarsSlideSpec) +
                    fadeIn(animationSpec = novelBarsFadeSpec)
            },
            exit = if (eInkMode) {
                ExitTransition.None
            } else {
                slideOutVertically(targetOffsetY = { -it }, animationSpec = novelBarsSlideSpec) +
                    fadeOut(animationSpec = novelBarsFadeSpec)
            },
        ) {
            Column {
                AppBar(
                    modifier = Modifier
                        .background(backgroundColor)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onToggleHud() },
                    backgroundColor = Color.Transparent,
                    title = bookTitle,
                    subtitle = chapterTitle?.takeIf { it.isNotBlank() } ?: progressPercent,
                    navigateUp = onBack,
                    actions = {
                        AppBarActions(
                            actions = persistentListOf(
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_search),
                                    icon = Icons.Outlined.Search,
                                    onClick = onOpenSearch,
                                ),
                                AppBar.Action(
                                    title = stringResource(KMR.strings.novel_highlights),
                                    icon = Icons.Outlined.Highlight,
                                    onClick = onOpenHighlights,
                                ),
                            ),
                        )
                    },
                )
                if (eInkMode) {
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        AnimatedVisibility(
            visible = visible,
            enter = if (eInkMode) {
                EnterTransition.None
            } else {
                slideInVertically(initialOffsetY = { it }, animationSpec = novelBarsSlideSpec) +
                    fadeIn(animationSpec = novelBarsFadeSpec)
            },
            exit = if (eInkMode) {
                ExitTransition.None
            } else {
                slideOutVertically(targetOffsetY = { it }, animationSpec = novelBarsSlideSpec) +
                    fadeOut(animationSpec = novelBarsFadeSpec)
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                ChapterNavigator(
                    isRtl = verticalWriting,
                    isVerticalSlider = false,
                    onNextChapter = onNextChapter,
                    enabledNext = enabledNext,
                    onPreviousChapter = onPreviousChapter,
                    enabledPrevious = enabledPrevious,
                    currentPage = safeCurrentPage,
                    currentPageText = safeCurrentPage.toString(),
                    totalPages = safeTotalPages,
                    onPageIndexChange = onSeekPage,
                )

                Column(modifier = Modifier.fillMaxWidth()) {
                    if (eInkMode) {
                        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(backgroundColor)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onToggleHud() }
                            .padding(horizontal = MaterialTheme.padding.small)
                            .windowInsetsPadding(WindowInsets.navigationBars),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                    IconButton(onClick = onOpenChapters) {
                        Icon(
                            imageVector = Icons.Outlined.FormatListNumbered,
                            contentDescription = stringResource(MR.strings.chapters),
                            tint = iconColor,
                        )
                    }
                    IconButton(onClick = onToggleContinuousMode) {
                        Icon(
                            imageVector = if (continuousMode) Icons.Outlined.ViewStream else Icons.Outlined.AutoStories,
                            contentDescription = stringResource(
                                if (continuousMode) KMR.strings.novel_mode_continuous else KMR.strings.novel_mode_paginated,
                            ),
                            tint = iconColor,
                        )
                    }
                    IconButton(onClick = onToggleVerticalWriting) {
                        Icon(
                            imageVector = if (verticalWriting) Icons.Outlined.ViewColumn else Icons.Outlined.ViewDay,
                            contentDescription = stringResource(
                                if (verticalWriting) KMR.strings.novel_writing_vertical else KMR.strings.novel_writing_horizontal,
                            ),
                            tint = iconColor,
                        )
                    }
                    IconButton(onClick = onOpenStatistics) {
                        Icon(
                            imageVector = Icons.Outlined.QueryStats,
                            contentDescription = stringResource(MR.strings.label_stats),
                            tint = iconColor,
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = stringResource(MR.strings.action_settings),
                            tint = iconColor,
                        )
                    }
                    }
                }
            }
        }
    }
}
