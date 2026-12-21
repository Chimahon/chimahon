package desktop.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.reader.appbars.ExhUtils
import eu.kanade.presentation.reader.appbars.NavBarType
import eu.kanade.presentation.reader.appbars.ReaderBottomBar
import eu.kanade.presentation.reader.appbars.ReaderTopBar
import eu.kanade.presentation.reader.components.ChapterNavigator
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOcrSource
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import eu.kanade.tachiyomi.ui.reader.viewer.pager.R2LPagerViewer
import kotlinx.collections.immutable.ImmutableSet
import tachiyomi.presentation.core.components.material.padding

private val desktopBarsSlideSpec = tween<IntOffset>(180)
private val desktopBarsFadeSpec = tween<Float>(140)

/**
 * Desktop arrangement of the standard reader app bars: keeps the exact
 * Material3 controls and colors from upstream while centering and rounding the
 * top and bottom bars and placing the vertical page progress slider on the side.
 */
@Composable
fun DesktopReaderAppBars(
    visible: Boolean,
    mangaTitle: String?,
    chapterTitle: String?,
    navigateUp: () -> Unit,
    onClickTopAppBar: () -> Unit,
    bookmarked: Boolean,
    onToggleBookmarked: () -> Unit,
    onOpenInWebView: (() -> Unit)?,
    onOpenInBrowser: (() -> Unit)?,
    onShare: (() -> Unit)?,
    viewer: Viewer?,
    onNextChapter: () -> Unit,
    enabledNext: Boolean,
    onPreviousChapter: () -> Unit,
    enabledPrevious: Boolean,
    currentPage: Int,
    totalPages: Int,
    onPageIndexChange: (Int) -> Unit,
    readingMode: ReadingMode,
    onClickReadingMode: () -> Unit,
    orientation: ReaderOrientation,
    onClickOrientation: () -> Unit,
    cropEnabled: Boolean,
    onClickCropBorder: () -> Unit,
    onClickSettings: () -> Unit,
    onClickMangaStats: (() -> Unit)?,
    isExhToolsVisible: Boolean,
    onSetExhUtilsVisibility: (Boolean) -> Unit,
    isAutoScroll: Boolean,
    isAutoScrollEnabled: Boolean,
    onToggleAutoscroll: (Boolean) -> Unit,
    autoScrollFrequency: String,
    onSetAutoScrollFrequency: (String) -> Unit,
    onClickAutoScrollHelp: () -> Unit,
    onClickRetryAll: () -> Unit,
    onClickRetryAllHelp: () -> Unit,
    onClickBoostPage: () -> Unit,
    onClickBoostPageHelp: () -> Unit,
    navBarType: NavBarType,
    currentPageText: String,
    enabledButtons: ImmutableSet<String>,
    currentReadingMode: ReadingMode,
    dualPageSplitEnabled: Boolean,
    doublePages: Boolean,
    onClickChapterList: () -> Unit,
    onClickPageLayout: () -> Unit,
    onClickShiftPage: () -> Unit,
    onCropReOcr: (() -> Unit)?,
    ocrEnabled: Boolean = false,
    ocrLoading: Boolean = false,
    ocrSource: ReaderOcrSource = ReaderOcrSource.AUTOMATIC,
    mokuroAvailable: Boolean = false,
    onToggleOcr: (() -> Unit)? = null,
    onSelectOcrSource: (ReaderOcrSource) -> Unit = {},
    onSearchOcr: (() -> Unit)? = null,
    onExportMokuro: (() -> Unit)? = null,
) {
    val isRtl = viewer is R2LPagerViewer
    val backgroundColor = MaterialTheme.colorScheme
        .surfaceColorAtElevation(3.dp)
        .copy(alpha = if (isSystemInDarkTheme()) 0.92f else 0.96f)

    Column(modifier = Modifier.fillMaxHeight()) {
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(initialOffsetY = { -it }, animationSpec = desktopBarsSlideSpec) +
                fadeIn(animationSpec = desktopBarsFadeSpec),
            exit = slideOutVertically(targetOffsetY = { -it }, animationSpec = desktopBarsSlideSpec) +
                fadeOut(animationSpec = desktopBarsFadeSpec),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = backgroundColor,
                    shadowElevation = 4.dp,
                ) {
                    Column {
                        ReaderTopBar(
                            modifier = Modifier
                                .clickable(onClick = onClickTopAppBar),
                            mangaTitle = mangaTitle,
                            chapterTitle = chapterTitle,
                            navigateUp = navigateUp,
                            bookmarked = bookmarked,
                            onToggleBookmarked = onToggleBookmarked,
                            onOpenInWebView = null,
                            onOpenInBrowser = null,
                            onShare = null,
                            ocrEnabled = ocrEnabled,
                            ocrLoading = ocrLoading,
                            ocrSource = ocrSource,
                            mokuroAvailable = mokuroAvailable,
                            onToggleOcr = onToggleOcr,
                            onSelectOcrSource = onSelectOcrSource,
                            onSearchOcr = onSearchOcr,
                            onExportMokuro = onExportMokuro,
                        )
                        ExhUtils(
                            isVisible = isExhToolsVisible,
                            onSetExhUtilsVisibility = onSetExhUtilsVisibility,
                            backgroundColor = backgroundColor,
                            isAutoScroll = isAutoScroll,
                            isAutoScrollEnabled = isAutoScrollEnabled,
                            onToggleAutoscroll = onToggleAutoscroll,
                            autoScrollFrequency = autoScrollFrequency,
                            onSetAutoScrollFrequency = onSetAutoScrollFrequency,
                            onClickAutoScrollHelp = onClickAutoScrollHelp,
                            onClickRetryAll = onClickRetryAll,
                            onClickRetryAllHelp = onClickRetryAllHelp,
                            onClickBoostPage = onClickBoostPage,
                            onClickBoostPageHelp = onClickBoostPageHelp,
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = visible,
                enter = slideInHorizontally(
                    initialOffsetX = { it },
                    animationSpec = desktopBarsSlideSpec,
                ) + fadeIn(animationSpec = desktopBarsFadeSpec),
                exit = slideOutHorizontally(
                    targetOffsetX = { it },
                    animationSpec = desktopBarsSlideSpec,
                ) + fadeOut(animationSpec = desktopBarsFadeSpec),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 8.dp),
            ) {
                ChapterNavigator(
                    isRtl = isRtl,
                    onNextChapter = onNextChapter,
                    enabledNext = enabledNext,
                    onPreviousChapter = onPreviousChapter,
                    enabledPrevious = enabledPrevious,
                    currentPage = currentPage,
                    totalPages = totalPages,
                    onPageIndexChange = onPageIndexChange,
                    isVerticalSlider = true,
                    currentPageText = currentPageText,
                )
            }
        }

        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(initialOffsetY = { it }, animationSpec = desktopBarsSlideSpec) +
                fadeIn(animationSpec = desktopBarsFadeSpec),
            exit = slideOutVertically(targetOffsetY = { it }, animationSpec = desktopBarsSlideSpec) +
                fadeOut(animationSpec = desktopBarsFadeSpec),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 520.dp)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = backgroundColor,
                    shadowElevation = 4.dp,
                ) {
                    ReaderBottomBar(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MaterialTheme.padding.small),
                        readingMode = readingMode,
                        onClickReadingMode = onClickReadingMode,
                        orientation = orientation,
                        onClickOrientation = onClickOrientation,
                        cropEnabled = cropEnabled,
                        onClickCropBorder = onClickCropBorder,
                        onClickSettings = onClickSettings,
                        onClickMangaStats = onClickMangaStats,
                        enabledButtons = enabledButtons,
                        currentReadingMode = currentReadingMode,
                        dualPageSplitEnabled = dualPageSplitEnabled,
                        doublePages = doublePages,
                        onClickChapterList = onClickChapterList,
                        onClickWebView = onOpenInWebView,
                        onClickBrowser = onOpenInBrowser,
                        onClickShare = onShare,
                        onClickPageLayout = onClickPageLayout,
                        onClickShiftPage = onClickShiftPage,
                        onCropReOcr = onCropReOcr,
                    )
                }
            }
        }
    }
}
