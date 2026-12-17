package desktop.reader

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import desktop.input.DesktopReaderInput
import desktop.view.DesktopViewHost
import desktop.view.desktopTouchInput
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.reader.ChapterListDialog
import eu.kanade.presentation.reader.OrientationSelectDialog
import eu.kanade.presentation.reader.ReaderPageActionsDialog
import eu.kanade.presentation.reader.ReaderPageIndicator
import eu.kanade.presentation.reader.ReadingModeSelectDialog
import eu.kanade.presentation.reader.appbars.NavBarType
import eu.kanade.presentation.reader.appbars.ReaderAppBars
import eu.kanade.presentation.reader.settings.ReaderSettingsDialog
import eu.kanade.presentation.reader.stats.MangaStatsSheet
import eu.kanade.tachiyomi.databinding.ReaderActivityBinding
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel
import eu.kanade.tachiyomi.ui.reader.ReaderNavigationOverlayView
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.HttpPageLoader
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonViewer
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Desktop reader host: the real [ReaderViewModel] drives all reading logic
 * (chapter loading, auto webtoon/pager detection, page progress, bookmarks,
 * dialogs, adjacent chapters) and the real Chimahon pager/webtoon viewers
 * (created by the real `ReadingMode.toViewer` factory) render pages through
 * SSIV into a Skia surface. The real Compose app bars/dialogs render VM state
 * on top. No Chimahon code is modified; this host only supplies the desktop
 * `ReaderActivity` leaf and the Android-view embedding surface.
 */
@Composable
fun DesktopReaderScreen(mangaId: Long, chapterId: Long, onBack: () -> Unit = {}) {
    val vm = remember { ReaderViewModel(androidx.lifecycle.SavedStateHandle()) }
    val state by vm.state.collectAsState()
    val scope = rememberCoroutineScope()
    val prefs = vm.readerPreferences
    val context = LocalContext.current

    var currentViewer by remember { mutableStateOf<Viewer?>(null) }
    var initError by remember { mutableStateOf<String?>(null) }
    var assistUrl by remember { mutableStateOf<String?>(null) }
    var frameTick by remember { mutableIntStateOf(0) }

    val viewerContainer = remember { FrameLayout(context) }
    val navigationOverlay = remember {
        // Empty AttributeSet (all defaults) for the overlay's (context, attrs) ctor.
        val emptyAttrs = java.lang.reflect.Proxy.newProxyInstance(
            context.javaClass.classLoader,
            arrayOf(android.util.AttributeSet::class.java),
        ) { _, method, _ ->
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                java.lang.Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                java.lang.Float.TYPE -> 0f
                java.lang.Double.TYPE -> 0.0
                else -> null
            }
        } as android.util.AttributeSet
        ReaderNavigationOverlayView(context, emptyAttrs)
    }
    val rootFrame = remember {
        FrameLayout(context).apply {
            addView(viewerContainer)
            addView(navigationOverlay)
        }
    }

    val activity = remember {
        ReaderActivity().apply {
            viewModel = vm
            binding = ReaderActivityBinding().apply {
                this.navigationOverlay = navigationOverlay
                this.viewerContainer = viewerContainer
            }
        }
    }

    val host = remember {
        ReaderHost(
            root = rootFrame,
            getViewer = { currentViewer },
            activity = activity,
            getVm = { vm },
        )
    }

    DisposableEffect(host) {
        DesktopReaderInput.keyHandler = { host.key(it) }
        desktopand.ViewHooks.setInvalidateHook { frameTick++ }
        desktopand.ViewHooks.setLayoutHook {
            host.markLayout()
            frameTick++
        }
        onDispose {
            desktopand.ViewHooks.setInvalidateHook(null)
            desktopand.ViewHooks.setLayoutHook(null)
            DesktopReaderInput.keyHandler = null
            currentViewer?.destroy()
            runCatching { vm.onActivityFinish() }
        }
    }

    LaunchedEffect(mangaId, chapterId) {
        val result = vm.init(mangaId, chapterId, null)
        if (result.isFailure) {
            initError = result.exceptionOrNull()?.message ?: "Failed to load chapter"
        }
    }

    val resolvedMode = if (state.manga != null) vm.getMangaReadingMode() else -1
    var activeMode by remember { mutableIntStateOf(-1) }
    DisposableEffect(state.manga?.id, resolvedMode) {
        if (state.manga != null && resolvedMode >= 0) {
            activeMode = resolvedMode
            val newViewer = ReadingMode.toViewer(resolvedMode, activity, null)
            currentViewer?.destroy()
            viewerContainer.removeAllViews()
            currentViewer = newViewer
            vm.onViewerLoaded(newViewer)
            viewerContainer.addView(newViewer.getView())
            host.relayout()
            frameTick++
        }
        onDispose { }
    }

    // Collect ViewModel events continuously so rendezvous `eventChannel.send(...)`
    // calls inside ReaderViewModel (e.g. setMangaReadingMode / setMangaOrientationType)
    // never deadlock the UI thread, and preloaded/reloaded chapters update live.
    LaunchedEffect(vm, activity) {
        vm.eventFlow.collect { event ->
            when (event) {
                is ReaderViewModel.Event.ReloadViewerChapters -> {
                    val latestMode = if (vm.state.value.manga != null) vm.getMangaReadingMode() else -1
                    if (latestMode == activeMode) {
                        vm.state.value.viewerChapters?.let { chapters ->
                            currentViewer?.setChapters(chapters)
                            host.relayout()
                            frameTick++
                        }
                    }
                }
                is ReaderViewModel.Event.PageChanged -> frameTick++
                else -> Unit
            }
        }
    }

    LaunchedEffect(state.viewerChapters, currentViewer) {
        val chapters = state.viewerChapters ?: return@LaunchedEffect
        currentViewer?.setChapters(chapters)
        host.relayout()
        frameTick++
        assistUrl = withContext(Dispatchers.IO) {
            runCatching { vm.getChapterUrl() }.getOrNull()
        }
    }

    val openAssistUrl: () -> Unit = {
        assistUrl?.let { url ->
            runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
        }
    }
    val copyAssistUrl: () -> Unit = {
        assistUrl?.let { url ->
            runCatching {
                java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(
                    java.awt.datatransfer.StringSelection(url),
                    null,
                )
            }
        }
    }

    val pages = state.currentChapter?.pages.orEmpty()
    val readingMode = ReadingMode.fromPreference(
        if (state.manga != null) vm.getMangaReadingMode(resolveDefault = true) else ReadingMode.DEFAULT.flagValue
    )
    val rawReadingMode = ReadingMode.fromPreference(
        if (state.manga != null) vm.getMangaReadingMode(resolveDefault = false) else ReadingMode.DEFAULT.flagValue
    )
    val orientation = ReaderOrientation.fromPreference(
        if (state.manga != null) vm.getMangaOrientation(resolveDefault = false) else ReaderOrientation.DEFAULT.flagValue
    )
    val enabledButtons by prefs.readerBottomButtons().changes()
        .map { it.toImmutableSet() }
        .collectAsState(initial = prefs.readerBottomButtons().get().toImmutableSet())
    val showPageNumber by prefs.showPageNumber().changes()
        .collectAsState(initial = prefs.showPageNumber().get())
    val cropPaged by prefs.cropBorders().changes().collectAsState(initial = prefs.cropBorders().get())
    val cropWebtoon by prefs.cropBordersWebtoon().changes().collectAsState(initial = prefs.cropBordersWebtoon().get())
    val cropContinuous by prefs.cropBordersContinuousVertical().changes()
        .collectAsState(initial = prefs.cropBordersContinuousVertical().get())
    val dualPageSplit by prefs.dualPageSplitPaged().changes()
        .collectAsState(initial = prefs.dualPageSplitPaged().get())

    val isPager = readingMode.type is ReadingMode.ViewerType.Pager
    val cropEnabled = when {
        isPager -> cropPaged
        readingMode == ReadingMode.WEBTOON -> cropWebtoon
        else -> cropContinuous
    }
    val settingsScreenModel = remember {
        ReaderSettingsScreenModel(
            readerState = vm.state,
            onChangeReadingMode = vm::setMangaReadingMode,
            onChangeOrientation = vm::setMangaOrientationType,
        )
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (initError != null) {
            Text(
                text = initError.orEmpty(),
                color = Color.White,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            )
        } else if (state.viewerChapters == null || currentViewer == null) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        } else {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { host.layout(it.width, it.height) }
                    .desktopTouchInput(host.viewHost, onEvent = { frameTick++ }, onScroll = host::wheel),
            ) {
                // Reading frameTick in the draw phase makes viewer invalidates
                // redraw without recomposing the Compose tree.
                frameTick
                val w = size.width.toInt().coerceAtLeast(1)
                val h = size.height.toInt().coerceAtLeast(1)
                drawIntoCanvas { canvas ->
                    host.render(canvas.nativeCanvas, w, h)
                }
            }
        }

        if (state.menuVisible) {
            ReaderAppBars(
                visible = true,
                mangaTitle = state.manga?.title,
                chapterTitle = state.currentChapter?.chapter?.name,
                navigateUp = onBack,
                onClickTopAppBar = {},
                bookmarked = state.bookmarked,
                onToggleBookmarked = vm::toggleChapterBookmark,
                onOpenInWebView = if (assistUrl != null) openAssistUrl else null,
                onOpenInBrowser = if (assistUrl != null) openAssistUrl else null,
                onShare = if (assistUrl != null) copyAssistUrl else null,
                viewer = state.viewer,
                onNextChapter = {
                    scope.launch {
                        vm.loadNextChapter()
                        activity.moveToPageIndex(0)
                    }
                },
                enabledNext = state.viewerChapters?.nextChapter != null,
                onPreviousChapter = {
                    scope.launch {
                        vm.loadPreviousChapter()
                        activity.moveToPageIndex(0)
                    }
                },
                enabledPrevious = state.viewerChapters?.prevChapter != null,
                currentPage = state.currentPage,
                totalPages = pages.size,
                onPageIndexChange = { index ->
                    activity.isScrollingThroughPages = true
                    activity.moveToPageIndex(index)
                },
                readingMode = rawReadingMode,
                onClickReadingMode = vm::openReadingModeSelectDialog,
                orientation = orientation,
                onClickOrientation = vm::openOrientationModeSelectDialog,
                cropEnabled = cropEnabled,
                onClickCropBorder = { vm.toggleCropBorders() },
                onClickSettings = vm::openSettingsDialog,
                onClickMangaStats = vm::openMangaStatsSheet,
                isExhToolsVisible = state.ehUtilsVisible,
                onSetExhUtilsVisibility = vm::showEhUtils,
                isAutoScroll = state.autoScroll,
                isAutoScrollEnabled = state.isAutoScrollEnabled,
                onToggleAutoscroll = vm::toggleAutoScroll,
                autoScrollFrequency = state.ehAutoscrollFreq,
                onSetAutoScrollFrequency = vm::setAutoScrollFrequency,
                onClickAutoScrollHelp = vm::openAutoScrollHelpDialog,
                onClickRetryAll = {
                    val currentIndex = (state.currentPage - 1).coerceAtLeast(0)
                    pages.filter { it.status is Page.State.Error }.forEach { page ->
                        page.status = Page.State.Queue
                        val loader = page.chapter.pageLoader
                        if (page.index == currentIndex && loader is HttpPageLoader) {
                            loader.boostPage(page)
                        } else {
                            loader?.retryPage(page)
                        }
                    }
                    host.relayout()
                    frameTick++
                },
                onClickRetryAllHelp = vm::openRetryAllHelp,
                onClickBoostPage = {
                    val currentPage = pages.getOrNull((state.currentPage - 1).coerceAtLeast(0))
                    val loader = currentPage?.chapter?.pageLoader as? HttpPageLoader
                    if (currentPage != null && loader != null && currentPage.status !is Page.State.Error) {
                        loader.boostPage(currentPage)
                    }
                },
                onClickBoostPageHelp = vm::openBoostPageHelp,
                navBarType = NavBarType.Bottom,
                currentPageText = state.currentPageText,
                enabledButtons = enabledButtons,
                currentReadingMode = readingMode,
                dualPageSplitEnabled = dualPageSplit,
                doublePages = state.doublePages,
                onClickChapterList = vm::openChapterListDialog,
                onClickPageLayout = { vm.setDoublePages(!state.doublePages) },
                onClickShiftPage = activity::shiftDoublePages,
                onCropReOcr = null,
            )
        }

        if (!state.menuVisible && showPageNumber && pages.isNotEmpty()) {
            ReaderPageIndicator(
                currentPage = state.currentPageText.ifEmpty { "${state.currentPage.coerceAtLeast(1)}" },
                totalPages = pages.size,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
            )
        }

        when (val dialog = state.dialog) {
            is ReaderViewModel.Dialog.Loading -> {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = {},
                    confirmButton = {},
                    text = {
                        androidx.compose.foundation.layout.Row(
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator()
                            Text(tachiyomi.presentation.core.i18n.stringResource(tachiyomi.i18n.MR.strings.loading))
                        }
                    },
                )
            }
            is ReaderViewModel.Dialog.Settings -> {
                ReaderSettingsDialog(
                    onDismissRequest = vm::closeDialog,
                    onShowMenus = { vm.showMenus(true) },
                    onHideMenus = { vm.showMenus(false) },
                    screenModel = settingsScreenModel,
                )
            }
            is ReaderViewModel.Dialog.ReadingModeSelect -> {
                ReadingModeSelectDialog(
                    onDismissRequest = vm::closeDialog,
                    screenModel = settingsScreenModel,
                    onChange = {},
                )
            }
            is ReaderViewModel.Dialog.OrientationModeSelect -> {
                OrientationSelectDialog(
                    onDismissRequest = vm::closeDialog,
                    screenModel = settingsScreenModel,
                    onChange = {},
                )
            }
            is ReaderViewModel.Dialog.PageActions -> {
                ReaderPageActionsDialog(
                    onDismissRequest = vm::closeDialog,
                    onSetAsCover = vm::setAsCover,
                    onShare = vm::shareImage,
                    onSave = vm::saveImage,
                    onShareCombined = vm::shareImages,
                    onSaveCombined = { vm.saveImages() },
                    hasExtraPage = dialog.extraPage != null,
                    onCropReOcr = null,
                )
            }
            is ReaderViewModel.Dialog.ChapterList -> {
                var chapters by remember {
                    mutableStateOf(vm.getChapters().toImmutableList())
                }
                ChapterListDialog(
                    onDismissRequest = vm::closeDialog,
                    screenModel = settingsScreenModel,
                    chapters = chapters,
                    onClickChapter = {
                        vm.loadNewChapterFromDialog(it)
                        vm.closeDialog()
                    },
                    onBookmark = { chapter ->
                        vm.toggleBookmark(chapter.id, !chapter.bookmark)
                        chapters = chapters.map {
                            if (it.chapter.id == chapter.id) {
                                it.copy(chapter = chapter.copy(bookmark = !chapter.bookmark))
                            } else {
                                it
                            }
                        }.toImmutableList()
                    },
                    dateRelativeTime = state.dateRelativeTime,
                    onDownloadAction = { chapter, action -> vm.handleDownloadAction(chapter, action) },
                )
            }
            else -> Unit
        }

        if (vm.showMangaStats && state.manga != null) {
            MangaStatsSheet(
                context = context,
                mangaId = state.manga!!.id,
                sessionCharacters = vm.mangaStatsSessionCharacters,
                sessionTimeMs = vm.mangaStatsSessionTimeMs,
                estimate = vm.mangaStatsEstimate,
                isTracking = vm.mangaStatsTracking,
                onToggleTracking = vm::toggleMangaStatsTracking,
                onDismiss = vm::closeMangaStatsSheet,
            )
        }
    }
}

/**
 * Voyager wrapper so the reader lives on the app's navigation stack like the
 * Android `ReaderActivity` does in the activity task: pushed on top of the
 * current screen (Manga/History/Browse/...) and popped on exit, returning to
 * exactly that screen. As the root screen (verification `reader:` route)
 * there is nothing to pop to, so exit falls back to [onExitAtRoot].
 */
class DesktopReaderVoyagerScreen(
    val mangaId: Long,
    val chapterId: Long,
    private val onExitAtRoot: () -> Unit = {},
) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        DesktopReaderScreen(
            mangaId = mangaId,
            chapterId = chapterId,
            onBack = {
                if (navigator.canPop) navigator.pop() else onExitAtRoot()
            },
        )
    }
}

/**
 * Android view hierarchy host: measures/lays out on demand and renders the
 * real pager/webtoon views into a Skia raster image that Compose draws on its
 * own Skia canvas (no Swing/AWT compositing or pixel readback).
 */
private class ReaderHost(
    private val root: ViewGroup,
    private val getViewer: () -> Viewer?,
    private val activity: ReaderActivity,
    private val getVm: () -> ReaderViewModel,
) {

    val viewHost = DesktopViewHost(root)

    fun markLayout() = viewHost.markLayout()

    fun layout(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val syncResources: (android.content.res.Resources) -> Unit = { resources ->
            val metrics = resources.displayMetrics
            metrics.widthPixels = w
            metrics.heightPixels = h
            resources.configuration.apply {
                orientation = if (w > h) {
                    android.content.res.Configuration.ORIENTATION_LANDSCAPE
                } else {
                    android.content.res.Configuration.ORIENTATION_PORTRAIT
                }
                screenWidthDp = (w / metrics.density).toInt()
                screenHeightDp = (h / metrics.density).toInt()
                smallestScreenWidthDp = minOf(screenWidthDp, screenHeightDp)
            }
        }
        root.context?.resources?.let(syncResources)
        syncResources(android.content.res.Resources.getSystem())
        viewHost.layout(w, h)
    }

    fun relayout() = viewHost.relayout()

    fun render(skiaCanvas: org.jetbrains.skia.Canvas, w: Int, h: Int) = viewHost.render(skiaCanvas, w, h)

    fun wheel(delta: Float) {
        val rotation = if (delta > 0f) 1 else if (delta < 0f) -1 else 0
        if (rotation == 0) return
        val viewer = getViewer()
        if (viewer is WebtoonViewer) {
            viewer.recycler.scrollBy(0, (delta * 120f).toInt().let { if (it == 0) rotation * 120 else it })
        } else {
            val vm = getVm()
            val total = vm.state.value.totalPages
            if (total > 0) {
                val currentIndex = (vm.state.value.currentPage - 1).coerceIn(0, total - 1)
                activity.moveToPageIndex((currentIndex + rotation).coerceIn(0, total - 1))
            }
        }
    }

    fun key(key: Key): Boolean {
        val androidCode = androidKeyCode(key)
        val viewer = getViewer()
        if (viewer != null) {
            // Real viewers act on ACTION_UP (see PagerViewer.handleKeyEvent);
            // dispatch Down+Up like the Android key pipeline does.
            val downHandled = viewer.handleKeyEvent(
                android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, androidCode),
            )
            val upHandled = viewer.handleKeyEvent(
                android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, androidCode),
            )
            if (downHandled || upHandled) return true
        }
        val vm = getVm()
        val total = vm.state.value.totalPages
        if (total <= 0) return false
        val currentIndex = (vm.state.value.currentPage - 1).coerceIn(0, total - 1)
        when (key) {
            Key.DirectionRight, Key.DirectionDown, Key.PageDown, Key.Spacebar ->
                if (currentIndex < total - 1) activity.moveToPageIndex(currentIndex + 1)
            Key.DirectionLeft, Key.DirectionUp, Key.PageUp ->
                if (currentIndex > 0) activity.moveToPageIndex(currentIndex - 1)
            Key.MoveHome -> activity.moveToPageIndex(0)
            Key.MoveEnd -> activity.moveToPageIndex(total - 1)
            Key.Escape -> activity.toggleMenu()
            else -> return false
        }
        relayout()
        return true
    }

    private fun androidKeyCode(key: Key): Int = when (key) {
        Key.DirectionLeft -> android.view.KeyEvent.KEYCODE_DPAD_LEFT
        Key.DirectionRight -> android.view.KeyEvent.KEYCODE_DPAD_RIGHT
        Key.DirectionUp -> android.view.KeyEvent.KEYCODE_DPAD_UP
        Key.DirectionDown -> android.view.KeyEvent.KEYCODE_DPAD_DOWN
        Key.PageUp -> android.view.KeyEvent.KEYCODE_PAGE_UP
        Key.PageDown -> android.view.KeyEvent.KEYCODE_PAGE_DOWN
        Key.Spacebar -> android.view.KeyEvent.KEYCODE_SPACE
        Key.Escape -> android.view.KeyEvent.KEYCODE_ESCAPE
        Key.MoveHome -> android.view.KeyEvent.KEYCODE_MOVE_HOME
        Key.MoveEnd -> android.view.KeyEvent.KEYCODE_MOVE_END
        else -> 0
    }
}
