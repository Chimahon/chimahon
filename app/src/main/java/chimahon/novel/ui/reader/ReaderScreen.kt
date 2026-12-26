package chimahon.novel.ui.reader

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.*
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import chimahon.novel.data.BookImporter
import chimahon.novel.data.BookMetadata
import chimahon.novel.data.Statistics
import chimahon.novel.interactor.RegisterLocalNovelHome
import chimahon.novel.reader.assessTextDamage
import chimahon.novel.reader.cleanBrokenBookFiles
import chimahon.novel.source.LocalNovelFiles
import chimahon.novel.sync.ttu.SyncDirection
import chimahon.novel.sync.ttu.TtuBookRef
import chimahon.novel.sync.ttu.TtuSyncManager
import chimahon.ocr.OcrLanguage
import chimahon.ocr.OcrResult
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.core.common.i18n.stringResource as contextStringResource
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.roundToInt

private sealed interface ReaderLoadState {
    data object Loading : ReaderLoadState
    data class Error(val message: String, val showReimport: Boolean = false) : ReaderLoadState
    data class Ready(val viewModel: ReaderViewModel) : ReaderLoadState
}

enum class ActiveSheet {
    Appearance, Chapters, Statistics, Highlights, Search
}

private data class SelectionActionState(
    val begin: Int,
    val end: Int,
    val text: String,
    val anchorX: Float,
    val anchorY: Float,
    val anchorW: Float,
    val anchorH: Float,
)

@Composable
fun ReaderScreen(
    book: BookMetadata,
    novelId: Long? = null,
    chapterIndex: Int? = null,
    chapterId: Long? = null,
    explicitBookDir: java.io.File? = null,
    onBack: () -> Unit,
    showHud: Boolean = false,
    onShowHudChanged: (Boolean) -> Unit = {},
    onThemeChanged: (backgroundColor: Int) -> Unit = {},
    onLookupRequested: (String, String, Float, Float, Float, Float) -> Unit = { _, _, _, _, _, _ -> },
    onSentenceReady: (sentence: String) -> Unit = {},
    onDismissPopupRequested: () -> Unit = {},
    isPopupActive: Boolean = false,
    onViewModelReady: (ReaderViewModel?) -> Unit = {},
    additionalSettings: @Composable ColumnScope.() -> Unit = {},
    settingsNamespace: String? = null,
    onSelectionRectsReceived: ((String) -> Unit)? = null,
    scanWholeWord: Boolean = false,
    recognizeImage: suspend (Bitmap, OcrLanguage) -> List<OcrResult> = { _, _ -> emptyList() },
    onImageOcrLookupRequested: (String, String, Int, Float, Float, Float, Float, Boolean, Bitmap) -> Unit = { _, _, _, _, _, _, _, _, _ -> },
) {
    val context = LocalContext.current

    var focusMode by remember { mutableStateOf(false) }
    // Live value for captured callbacks.
    val showHudNow by rememberUpdatedState(showHud)
    var activeSheet by remember { mutableStateOf<ActiveSheet?>(null) }
    var isSliderPreviewing by remember { mutableStateOf(false) }
    var isAdjustingTapZone by remember { mutableStateOf(false) }
    var wallpaperOpacityPreview by remember { mutableStateOf<Float?>(null) }
    var wallpaperImporting by remember { mutableStateOf(false) }
    var tappedImageUri by remember { mutableStateOf<String?>(null) }
    var selectionAction by remember {
        mutableStateOf<SelectionActionState?>(null)
    }
    var rootPosInWindow by remember { mutableStateOf(Offset.Zero) }
    var showSearch by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val settings = remember(settingsNamespace) { chimahon.novel.data.NovelReaderSettings(context, settingsNamespace) }

    // Collect swipe and tap settings
    val chapterSwipeDistance by settings.chapterSwipeDistance.collectAsState(initial = 96)

    val currentTheme by settings.theme.collectAsState(initial = chimahon.novel.data.Theme.SYSTEM)
    val systemLightSepia by settings.systemLightSepia.collectAsState(initial = false)
    val customBg by settings.customBackgroundColor.collectAsState(initial = 0xFFF2E2C9.toInt())
    val customTxt by settings.customTextColor.collectAsState(initial = 0xFF000000.toInt())

    val initialSettings = remember(currentTheme, systemLightSepia, customBg, customTxt) {
        val (bg, txt) = when (currentTheme) {
            chimahon.novel.data.Theme.LIGHT -> 0xFFFFFFFF.toInt() to 0xFF000000.toInt()
            chimahon.novel.data.Theme.DARK -> 0xFF121212.toInt() to 0xFFE0E0E0.toInt()
            chimahon.novel.data.Theme.SEPIA -> 0xFFF2E2C9.toInt() to 0xFF3C2C1C.toInt()
            chimahon.novel.data.Theme.PURE_BLACK -> 0xFF000000.toInt() to 0xFFE0E0E0.toInt()
            chimahon.novel.data.Theme.CUSTOM -> customBg to customTxt
            chimahon.novel.data.Theme.SYSTEM -> {
                val isDark = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
                if (isDark) {
                    if (systemLightSepia) 0xFF1C140C.toInt() to 0xFFF2E2C9.toInt()
                    else 0xFF121212.toInt() to 0xFFE0E0E0.toInt()
                } else {
                    if (systemLightSepia) 0xFFF2E2C9.toInt() to 0xFF3C2C1C.toInt()
                    else 0xFFFFFFFF.toInt() to 0xFF000000.toInt()
                }
            }
        }
        ReaderSettings(backgroundColor = bg, textColor = txt)
    }

    var loadingMessage by remember { mutableStateOf(context.contextStringResource(KMR.strings.novel_opening)) }
    var reloadCounter by remember { mutableIntStateOf(0) }

    // Damaged-book recovery: reimport the EPUB into the same folder (the
    // row is reused by folder identity), then reload the whole pipeline.
    val epubPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri: android.net.Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val imported = runCatching {
                val result = BookImporter.importEpub(
                    context,
                    uri,
                    targetRootUni = LocalNovelFiles.publicRootUni(context),
                )
                val metadata = result.metadata ?: return@runCatching false
                Injekt.get<RegisterLocalNovelHome>().register(metadata.id)
                true
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                if (imported) {
                    reloadCounter++
                } else {
                    context.toast(context.contextStringResource(KMR.strings.novel_import_failed))
                }
            }
        }
    }

    val loadState by produceState<ReaderLoadState>(initialValue = ReaderLoadState.Loading, book.id, reloadCounter) {
        var loader: ReaderLoaderViewModel? = null
        var damageCleaned = false
        var healFailed = false
        value = try {
            // The loader resolves through the cache, never extracts; re-warm on
            // every open since widget/history/notification opens have no prior
            // staging. Marker keeps it a no-op once extracted.
            withContext(Dispatchers.IO) {
                if (explicitBookDir == null || !chimahon.novel.data.BookStorage.hasImportedBookContent(explicitBookDir)) {
                    book.folder?.let { LocalNovelFiles.ensureReadableDir(context, it) }
                }
            }
            val firstLoad = withContext(Dispatchers.IO) {
                ReaderLoaderViewModel(context, book, novelId, explicitRootDir = explicitBookDir)
            }
            loader = firstLoad
            val bootLoader = checkNotNull(loader)

            // Broken text (truncated extractions, failed migrations) resolves
            // blank: clean regenerable files once and reload. Unrecoverable
            // books fall through to the error card with a reimport action.
            val docToCheck = bootLoader.document
            val rootToCheck = bootLoader.rootUrl
            if (docToCheck != null && rootToCheck != null && docToCheck.extractedDir != null) {
                val damaged = withContext(Dispatchers.IO) {
                    assessTextDamage(docToCheck)
                }
                if (damaged) {
                    loadingMessage = context.contextStringResource(KMR.strings.novel_repairing_files)
                    val folder = book.folder ?: rootToCheck.name
                    val report = withContext(Dispatchers.IO) {
                        cleanBrokenBookFiles(context, folder, rootToCheck)
                    }
                    damageCleaned = true
                    Log.w(
                        "ReaderScreen",
                        "cleaned broken book '${book.title}': cacheDropped=${report.cacheDropped}, " +
                            "treePruned=${report.treePruned}, sourceEpubPresent=${report.sourceEpubPresent}",
                    )
                    if (report.sourceEpubPresent) {
                        // Re-warm before rebuilding: cleanup dropped the cache
                        // the loader resolves through.
                        withContext(Dispatchers.IO) {
                            LocalNovelFiles.ensureReadableDir(context, folder)
                        }
                        val healedLoader = withContext(Dispatchers.IO) {
                            ReaderLoaderViewModel(context, book, novelId, explicitRootDir = explicitBookDir)
                        }
                        loader = healedLoader
                        val healed = healedLoader.document
                        healFailed = healed == null || withContext(Dispatchers.IO) {
                            assessTextDamage(healed)
                        }
                    } else {
                        healFailed = true
                    }
                }
            }

            val doneLoader = checkNotNull(loader)
            val document = if (healFailed) {
                null
            } else {
                doneLoader.document
            } ?: error(context.contextStringResource(KMR.strings.novel_open_failed))
            val rootUrl = doneLoader.rootUrl ?: error(context.contextStringResource(KMR.strings.novel_missing_root_url))

            // TTU import-only sync (blocking): remote progress lands before
            // the VM seeds its resume position below.
            val ttuSyncManager = runCatching {
                Injekt.get<TtuSyncManager>()
            }.getOrNull()
            val incognitoMode = Injekt.get<eu.kanade.domain.source.interactor.GetIncognitoState>().await(null)
            if (!incognitoMode && ttuSyncManager?.isEnabled == true && ttuSyncManager.autoSyncOnOpen) {
                loadingMessage = context.contextStringResource(KMR.strings.novel_syncing_progress)
                withContext(Dispatchers.IO) {
                    val folder = book.folder ?: rootUrl.name
                    runCatching {
                        ttuSyncManager.syncBook(
                            TtuBookRef(folder, book.title ?: folder),
                            SyncDirection.AUTO,
                            importOnly = true,
                        )
                    }
                }
            }

            // Constructed off-main: init does disk reads (settings, bookmark,
            // statistics) that must never block the UI thread.
            val viewModel = withContext(Dispatchers.IO) {
                ReaderViewModel(
                    document = document,
                    rootUrl = rootUrl,
                    settings = settings,
                    scope = scope,
                    openNovelId = novelId,
                    openChapterIndex = chapterIndex,
                    openVolumeChapterId = chapterId,
                    incognitoMode = incognitoMode,
                )
            }
            ReaderLoadState.Ready(viewModel)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (damageCleaned) {
                ReaderLoadState.Error(
                    message = context.contextStringResource(KMR.strings.novel_damaged_reimport_message),
                    showReimport = true,
                )
            } else {
                // Parse failed with a readable root on disk: content problem,
                // so the reimport action applies here too.
                val contentProblem = loader?.rootUrl != null && loader?.document == null
                ReaderLoadState.Error(
                    message = error.message ?: context.contextStringResource(KMR.strings.novel_open_failed),
                    showReimport = contentProblem,
                )
            }
        }
    }

    val currentSettings = if (loadState is ReaderLoadState.Ready) {
        val vm = (loadState as ReaderLoadState.Ready).viewModel
        LaunchedEffect(vm) {
            onViewModelReady(vm)
            vm.startInitialChapter()
        }
        vm.getReaderSettings(context)
    } else {
        LaunchedEffect(Unit) {
            onViewModelReady(null)
        }
        initialSettings
    }

    val bgColor = Color(currentSettings.backgroundColor)
    // A translucent custom background must not blend with the Activity window
    // theme (which can change with system light/dark). Composite it once over
    // a deterministic base derived from its own brightness instead.
    val opaqueBgColor = remember(bgColor) { opaqueReaderBackground(bgColor) }
    val wallpaper by settings.wallpaper.collectAsState(initial = "")
    val opacity by settings.wallpaperOpacity.collectAsState(initial = 30)
    var wallpaperFailed by remember(wallpaper) { mutableStateOf(false) }
    val hasWallpaper = wallpaper.isNotBlank() && !wallpaperFailed
    val wallpaperAlpha = ((wallpaperOpacityPreview ?: opacity.toFloat()) / 100f).coerceIn(0f, 1f)
    // Drop the transient drag preview once the persisted opacity catches up.
    LaunchedEffect(opacity, wallpaperOpacityPreview) {
        val preview = wallpaperOpacityPreview
        if (preview != null && preview.roundToInt().coerceIn(0, 100) == opacity) {
            wallpaperOpacityPreview = null
        }
    }
    LaunchedEffect(wallpaper) {
        if (wallpaper.isBlank()) wallpaperOpacityPreview = null
    }
    // Paint the background once, below both paged and scrolling native surfaces.
    val pageBackground = if (hasWallpaper || bgColor.alpha < 1f) 0 else currentSettings.backgroundColor

    ReaderThemedArea(currentSettings) {
        // System bar icons sit over the HUD app bars when visible, so drive
        // their polarity from the actual bar surface composited onto the
        // reader background rather than raw (possibly translucent) theme RGB.
        val appBarSurface = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp)
        val systemBarBackground = appBarSurface
            .copy(alpha = if (appBarSurface.luminance() < 0.5f) 0.9f else 0.95f)
            .compositeOver(opaqueBgColor)
            .toArgb()
        LaunchedEffect(systemBarBackground) {
            onThemeChanged(systemBarBackground)
        }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { rootPosInWindow = it.positionInWindow() }
                .background(opaqueBgColor),
        ) {
            if (hasWallpaper) {
                coil3.compose.AsyncImage(
                    model = android.net.Uri.parse(wallpaper),
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    alpha = wallpaperAlpha,
                    onError = { wallpaperFailed = true },
                )
            }
            Log.d("ReaderScreen", "BoxWithConstraints: maxHeight=$maxHeight, maxWidth=$maxWidth")

            // The native reader sizes itself from the viewport; no fixed-height
            // capture is needed (that hack existed to stop the WebView resizing).

            when (val state = loadState) {
                ReaderLoadState.Loading -> ReaderMessage(loadingMessage, loading = true)
                is ReaderLoadState.Error -> Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ReaderMessage(state.message)
                    if (state.showReimport) {
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = { epubPicker.launch("application/epub+zip") }) {
                            Text(stringResource(KMR.strings.novel_choose_epub_file))
                        }
                    }
                }
                is ReaderLoadState.Ready -> {
                    val viewModel = state.viewModel

                    val view = LocalView.current
                    DisposableEffect(viewModel.keepScreenOn) {
                        view.keepScreenOn = viewModel.keepScreenOn
                        onDispose {
                            view.keepScreenOn = false
                        }
                    }

                    DisposableEffect(Unit) {
                        onDispose {
                            viewModel.flushReaderState()
                        }
                    }

                    LaunchedEffect(isPopupActive) {
                        if (!isPopupActive) {
                            viewModel.bridge.send(ReaderCommand.ClearSelection)
                        }
                    }

                    val einkRefreshHost = remember { EinkRefreshHost() }

                    // The novel reader is native-only: text chapters render
                    // through NativeReaderView (paginated or continuous);
                    // image-only chapters show their page image. There is no
                    // WebView fallback anymore.
                    if (viewModel.isCurrentChapterImageOnly) {
                        // Drain hardware/volume paginate commands on image-only chapters
                        // so volume/DPAD keys still turn chapters and never queue stale commands.
                        LaunchedEffect(viewModel.bridge) {
                            while (true) {
                                if (viewModel.bridge.pendingCommands.isEmpty()) {
                                    viewModel.bridge.awaitCommandSignal()
                                    continue
                                }
                                val pending = viewModel.bridge.pendingCommands.toList()
                                for (cmd in pending) {
                                    if (cmd is ReaderCommand.Paginate) {
                                        viewModel.bridge.pendingCommands.remove(cmd)
                                        viewModel.onChapterEdge(
                                            if (cmd.forward) NovelTurnDirection.NEXT else NovelTurnDirection.PREV,
                                        )
                                    }
                                }
                            }
                        }
                        NativeImageChapterView(
                            modifier = Modifier.fillMaxWidth(),
                            imageUrl = viewModel.currentImageUrl,
                            backgroundColor = pageBackground,
                            verticalWriting = viewModel.verticalWriting,
                            swipeThresholdPx = chapterSwipeDistance,
                            tapZonePercent = viewModel.tapZonePercent,
                            isPopupActive = isPopupActive,
                            onNextChapter = {
                                viewModel.onChapterEdge(NovelTurnDirection.NEXT)
                            },
                            onPreviousChapter = {
                                viewModel.onChapterEdge(NovelTurnDirection.PREV)
                            },
                            onTap = {
                                if (focusMode) focusMode = false
                                if (showHudNow) onShowHudChanged(false)
                            },
                            onTapTop = { onShowHudChanged(!showHudNow) },
                            onDismissPopupRequested = onDismissPopupRequested,
                        )
                    } else {
                        NativeReaderView(
                            modifier = Modifier.fillMaxWidth(),
                            bridge = viewModel.bridge,
                            viewModel = viewModel,
                            readerSettings = currentSettings.copy(backgroundColor = pageBackground),
                            onNextChapter = {
                                viewModel.onChapterEdge(NovelTurnDirection.NEXT)
                            },
                            onPreviousChapter = {
                                viewModel.onChapterEdge(NovelTurnDirection.PREV)
                            },
                            onProgressChanged = { viewModel.saveBookmark(it) },
                            onTap = {
                                if (focusMode) focusMode = false
                                if (showHudNow) onShowHudChanged(false)
                            },
                            onTapTop = { onShowHudChanged(!showHudNow) },
                            onTapBottom = { onShowHudChanged(!showHudNow) },
                            swipeThresholdPx = chapterSwipeDistance,
                            tapZonePercent = viewModel.tapZonePercent,
                            isPopupActive = isPopupActive,
                            hudVisible = showHud,
                            onTextSelected = { word, sentence, x, y, w, h ->
                                selectionAction = null
                                onLookupRequested(word, sentence, x, y, w, h)
                            },
                            onSelectionActionsRequested = { begin, end, text, x, y, w, h ->
                                selectionAction = SelectionActionState(begin, end, text, x, y, w, h)
                            },
                            onSelectionCleared = { selectionAction = null },
                            onSentenceReady = onSentenceReady,
                            onDismissPopupRequested = onDismissPopupRequested,
                            onInternalLinkClicked = { viewModel.jumpToUrl(it) },
                            onSelectionRectsReceived = onSelectionRectsReceived,
                            scanWholeWord = scanWholeWord,
                            onPageTurned = {
                                selectionAction = null
                                if (showHudNow) onShowHudChanged(false)
                                viewModel.onPageTurned()
                                if (viewModel.einkRefreshOnPageTurn) einkRefreshHost.trigger()
                            },
                            onScrollMoved = {
                                selectionAction = null
                                if (viewModel.einkRefreshOnScroll) einkRefreshHost.triggerScroll()
                            },
                            onImageTapped = { uri -> tappedImageUri = uri },
                        )
                    }

                    if (viewModel.einkRefreshOnPageTurn || viewModel.einkRefreshOnScroll) {
                        EinkRefreshOverlay(
                            hostState = einkRefreshHost,
                            durationMillis = viewModel.einkRefreshDurationMillis,
                            delayMillis = viewModel.einkRefreshDelayMillis,
                            color = runCatching { EinkRefreshColor.valueOf(viewModel.einkRefreshColor) }
                                .getOrDefault(EinkRefreshColor.BLACK),
                            interval = viewModel.einkRefreshPageInterval,
                            modifier = Modifier
                                .fillMaxSize()
                                .align(Alignment.Center)
                                .zIndex(20f),
                        )
                    }

                    NovelTapZonesOverlay(
                        tapZonePercent = viewModel.tapZonePercent,
                        tapHudZone = viewModel.tapHudZone,
                        invertTapZones = viewModel.invertTapZones,
                        verticalWriting = viewModel.verticalWriting,
                        forceVisible = isAdjustingTapZone,
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(25f),
                    )
                }
            }

        // Overlays â€” direct BoxWithConstraints children (BoxScope available)
        val readyVm = (loadState as? ReaderLoadState.Ready)?.viewModel

        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner, readyVm) {
            if (readyVm == null) return@DisposableEffect onDispose {}
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> readyVm.onAppBackgrounded()
                    Lifecycle.Event.ON_RESUME -> readyVm.onAppForegrounded()
                    else -> {}
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        if (readyVm != null) {
            // Persistent tracking indicator
            if (readyVm.statisticsTracker.state.isTracking) {
                Icon(
                    imageVector = Icons.Default.Timer,
                    contentDescription = stringResource(KMR.strings.novel_tracking_active),
                    tint = Color(0xFF4CAF50),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 32.dp, end = 12.dp)
                        .size(12.dp),
                )
            }

            // Compact progress footer outside the HUD (reuses Manga Reader's showPageNumber pattern)
            val trackerState = readyVm.statisticsTracker.state
            val readingSpeed = trackerState.session.lastReadingSpeed
            val projectionChar = if (trackerState.isTracking) {
                readyVm.currentCharacter
            } else {
                readyVm.statisticsTracker.frozenPosition
            }
            val bookTimeRemaining = if (readingSpeed > 0) {
                maxOf(readyVm.totalCharacters - projectionChar, 0).toDouble() / (readingSpeed.toDouble() / 3600.0)
            } else {
                0.0
            }
            NovelReaderFooter(
                visible = !showHud && !isSliderPreviewing && readyVm.showPageNumber,
                continuousMode = readyVm.continuousMode,
                chapterIndex = readyVm.index,
                format = readyVm.progressFormat,
                showPercentage = readyVm.showProgressPercentage,
                showReadingSpeed = readyVm.showProgressSpeed,
                showTimeLeft = readyVm.showProgressTimeLeft,
                pageIndex = readyVm.bridge.pageIndex,
                pageCount = if (readyVm.isCurrentChapterImageOnly) 1 else readyVm.bridge.pageCount,
                currentCharacter = readyVm.currentCharacter,
                totalCharacters = readyVm.totalCharacters,
                currentProgress = readyVm.currentProgress,
                readingSpeed = readingSpeed,
                bookTimeRemainingSeconds = bookTimeRemaining,
                modifier = Modifier.align(Alignment.BottomCenter),
            )

            // Manga-reader-style HUD using app theme (independent of book canvas theme)
            NovelReaderAppBars(
                visible = showHud && !isSliderPreviewing,
                bookTitle = readyVm.document.title().orEmpty().ifBlank { book.title.orEmpty() },
                chapterTitle = readyVm.getChapterTitle(readyVm.index),
                progress = readyVm.currentProgress,
                pageIndex = readyVm.bridge.pageIndex,
                pageCount = if (readyVm.isCurrentChapterImageOnly) 1 else readyVm.bridge.pageCount,
                verticalWriting = readyVm.verticalWriting,
                continuousMode = readyVm.continuousMode,
                enabledPrevious = readyVm.index > 0,
                enabledNext = readyVm.index < readyVm.chapterCount - 1,
                onBack = onBack,
                onToggleHud = { onShowHudChanged(false) },
                onPreviousChapter = { readyVm.previousChapter() },
                onNextChapter = { readyVm.nextChapter() },
                onSeekPage = { readyVm.bridge.seekPage(it) },
                onOpenSearch = { activeSheet = ActiveSheet.Search },
                onOpenChapters = { activeSheet = ActiveSheet.Chapters },
                onOpenHighlights = { activeSheet = ActiveSheet.Highlights },
                onOpenStatistics = { activeSheet = ActiveSheet.Statistics },
                onOpenSettings = { activeSheet = ActiveSheet.Appearance },
                onToggleContinuousMode = { readyVm.updateContinuousMode(!readyVm.continuousMode) },
                onToggleVerticalWriting = { readyVm.updateVerticalWriting(!readyVm.verticalWriting) },
                modifier = Modifier.align(Alignment.TopCenter),
            )

            // Floating selection action popup anchored beside the selected text
            // (matches Android's native text-selection floating toolbar).
            selectionAction?.let { sel ->
                val density = LocalDensity.current
                val containerW = constraints.maxWidth.toFloat()
                val containerH = constraints.maxHeight.toFloat()
                val statusTopPx = WindowInsets.statusBars.getTop(density).toFloat()
                val navBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
                var popupSize by remember { mutableStateOf(IntSize.Zero) }

                val localX = sel.anchorX - rootPosInWindow.x
                val localY = sel.anchorY - rootPosInWindow.y
                val edgePadPx = with(density) { 12.dp.toPx() }
                val gapAbovePx = with(density) { 12.dp.toPx() }
                val gapBelowPx = with(density) { 38.dp.toPx() }
                val hudClearancePx = with(density) { 64.dp.toPx() }
                val topBound = statusTopPx + (if (showHud) hudClearancePx else 0f) + with(density) { 8.dp.toPx() }
                val bottomBound = (containerH - navBottomPx - (if (showHud) hudClearancePx else 0f) - with(density) { 8.dp.toPx() })
                    .coerceAtLeast(topBound + 1f)

                val pw = popupSize.width.toFloat()
                val ph = popupSize.height.toFloat()
                val (posX, posY) = if (pw > 0f && ph > 0f) {
                    val isTallVertical = sel.anchorH > sel.anchorW * 2.2f && sel.anchorH > with(density) { 80.dp.toPx() }
                    val sideGapPx = with(density) { 14.dp.toPx() }
                    val maxX = (containerW - pw - edgePadPx).coerceAtLeast(edgePadPx)
                    val maxY = (bottomBound - ph).coerceAtLeast(topBound)
                    if (isTallVertical) {
                        val centerY = (localY + sel.anchorH / 2f - ph / 2f).coerceIn(topBound, maxY)
                        val leftX = localX - sideGapPx - pw
                        val rightX = localX + sel.anchorW + sideGapPx
                        when {
                            leftX >= edgePadPx -> leftX to centerY
                            rightX <= maxX -> rightX to centerY
                            else -> {
                                val cx = (localX + sel.anchorW / 2f - pw / 2f).coerceIn(edgePadPx, maxX)
                                val aboveY = localY - gapAbovePx - ph
                                val belowY = localY + sel.anchorH + gapBelowPx
                                val y = when {
                                    aboveY >= topBound -> aboveY
                                    belowY + ph <= bottomBound -> belowY
                                    else -> topBound
                                }
                                cx to y.coerceIn(topBound, maxY)
                            }
                        }
                    } else {
                        val cx = (localX + sel.anchorW / 2f - pw / 2f).coerceIn(edgePadPx, maxX)
                        val aboveY = localY - gapAbovePx - ph
                        val belowY = localY + sel.anchorH + gapBelowPx
                        val y = when {
                            aboveY >= topBound -> aboveY
                            belowY + ph <= bottomBound -> belowY
                            else -> topBound
                        }
                        cx to y.coerceIn(topBound, maxY)
                    }
                } else {
                    0f to 0f
                }

                val pillSurface = MaterialTheme.colorScheme.surfaceContainerHigh
                val pillText = MaterialTheme.colorScheme.onSurface
                val pillDivider = MaterialTheme.colorScheme.outlineVariant

                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = pillSurface,
                    contentColor = pillText,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, pillDivider),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset { IntOffset(posX.toInt(), posY.toInt()) }
                        .onSizeChanged { popupSize = it }
                        .graphicsLayer { alpha = if (popupSize.width > 0) 1f else 0f }
                        .zIndex(15f),
                ) {
                    Row(
                        modifier = Modifier.height(IntrinsicSize.Min),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clickable {
                                    readyVm.addHighlight(readyVm.index, sel.begin, sel.end, sel.text)
                                    readyVm.bridge.send(ReaderCommand.ClearSelection)
                                    selectionAction = null
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = tachiyomi.presentation.core.i18n.stringResource(tachiyomi.i18n.kmk.KMR.strings.novel_highlight_action),
                                style = MaterialTheme.typography.labelLarge,
                                color = pillText,
                                maxLines = 1,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight(0.55f)
                                .background(pillDivider),
                        )
                        Box(
                            modifier = Modifier
                                .clickable {
                                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("text", sel.text))
                                    readyVm.bridge.send(ReaderCommand.ClearSelection)
                                    selectionAction = null
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = tachiyomi.presentation.core.i18n.stringResource(tachiyomi.i18n.kmk.KMR.strings.novel_action_copy),
                                style = MaterialTheme.typography.labelLarge,
                                color = pillText,
                                maxLines = 1,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight(0.55f)
                                .background(pillDivider),
                        )
                        Box(
                            modifier = Modifier
                                .clickable {
                                    readyVm.bridge.send(ReaderCommand.ClearSelection)
                                    selectionAction = null
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = tachiyomi.presentation.core.i18n.stringResource(tachiyomi.i18n.kmk.KMR.strings.novel_action_clear),
                                style = MaterialTheme.typography.labelLarge,
                                color = pillText,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // Sheets outside the Box - true overlay that doesn't affect reader size
        when (val state = loadState) {
            is ReaderLoadState.Ready -> {
                val viewModel = state.viewModel
                // Pause tracking while any sheet is open, resume when dismissed
                LaunchedEffect(activeSheet) {
                    viewModel.setTrackingLocked(activeSheet != null)
                    if (activeSheet != ActiveSheet.Appearance) {
                        isSliderPreviewing = false
                        isAdjustingTapZone = false
                        wallpaperOpacityPreview = null
                    }
                }
                activeSheet?.let { sheet ->
                    when (sheet) {
                        ActiveSheet.Appearance -> AppearanceSheet(
                            viewModel = viewModel,
                            additionalSettings = additionalSettings,
                            onPreviewStateChanged = { hideHud, showTapZones ->
                                isSliderPreviewing = hideHud
                                isAdjustingTapZone = showTapZones
                            },
                            onWallpaperOpacityPreview = { wallpaperOpacityPreview = it },
                            onDismiss = { activeSheet = null },
                            wallpaperFailed = wallpaperFailed,
                            wallpaperImporting = wallpaperImporting,
                            onWallpaperImportingChange = { wallpaperImporting = it },
                            wallpaperImportScope = scope,
                        )
                        ActiveSheet.Chapters -> ChapterListSheet(viewModel) { activeSheet = null }
                        ActiveSheet.Statistics -> StatisticsSheet(viewModel) { activeSheet = null }
                        ActiveSheet.Highlights -> HighlightsSheet(viewModel) { activeSheet = null }
                        ActiveSheet.Search -> SearchSheet(viewModel) { activeSheet = null }
                    }
                }
                viewModel.chapterTransition?.let { transition ->
                    NovelChapterTransitionOverlay(
                        transition = transition,
                        fromTitle = viewModel.getChapterTitle(transition.fromIndex),
                        toTitle = transition.toIndex?.let { viewModel.getChapterTitle(it) },
                        fromDownloaded = viewModel.isChapterContentCached(transition.fromIndex),
                        toDownloaded = transition.toIndex?.let { viewModel.isChapterContentCached(it) } ?: false,
                        continuousMode = viewModel.continuousMode,
                        verticalWriting = viewModel.verticalWriting,
                        onContinue = viewModel::confirmTransition,
                        onRetry = viewModel::retryTransitionLoad,
                        onDismiss = viewModel::dismissTransition,
                    )
                }
            }
            else -> {}
        }

        // Full-screen zoomable image viewer for novel illustrations
        tappedImageUri?.let { uri ->
            NovelImageViewer(
                imageUri = uri,
                readerBackgroundColor = currentSettings.backgroundColor,
                ocrLanguage = OcrLanguage.entries.firstOrNull {
                    it.bcp47.equals(book.lang, ignoreCase = true) ||
                        book.lang?.startsWith("${it.bcp47}-", ignoreCase = true) == true
                } ?: OcrLanguage.JAPANESE,
                recognizeImage = recognizeImage,
                onOcrLookupRequested = onImageOcrLookupRequested,
                isPopupActive = isPopupActive,
                onDismissPopupRequested = onDismissPopupRequested,
                onDismiss = { tappedImageUri = null },
            )
        }
    }
    }
}

@Composable
private fun ReaderMessage(
    text: String,
    modifier: Modifier = Modifier,
    loading: Boolean = false
) {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (loading) CircularProgressIndicator()
        Spacer(modifier = Modifier.padding(8.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

internal fun opaqueReaderBackground(color: Color): Color {
    if (color.alpha >= 1f) return color
    val base = if (color.luminance() >= 0.5f) Color.White else Color.Black
    return color.compositeOver(base)
}

@Composable
private fun ReaderThemedArea(
    readerSettings: ReaderSettings,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val bgColor = Color(readerSettings.backgroundColor)
    val textColor = Color(readerSettings.textColor)
    val isDark = bgColor.luminance() < 0.5f
    val isPureBlack = bgColor.red < 0.02f && bgColor.green < 0.02f && bgColor.blue < 0.02f

    // Use real Material 3 tonal schemes instead of naive RGB lerping:
    // - Neutral book themes (Light / Dark / AMOLED / System) reuse the user's
    //   configured AppTheme matching the book's light/dark polarity.
    // - Tinted book themes (Sepia / colored custom themes) derive a true HCT
    //   Material 3 scheme from the paper color via material-kolor.
    val uiPreferences = remember { Injekt.get<eu.kanade.domain.ui.UiPreferences>() }
    val appTheme by uiPreferences.appTheme().collectAsState()
    val colorScheme = remember(appTheme, bgColor, textColor, isDark, isPureBlack) {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(readerSettings.backgroundColor, hsv)
        val isTinted = hsv[1] >= 0.08f
        if (isTinted) {
            com.materialkolor.dynamicColorScheme(
                seedColor = bgColor,
                isDark = isDark,
                isAmoled = isPureBlack,
                style = com.materialkolor.PaletteStyle.TonalSpot,
                specVersion = com.materialkolor.dynamiccolor.ColorSpec.SpecVersion.SPEC_2025,
            ).copy(
                background = bgColor,
                onBackground = textColor,
            )
        } else {
            eu.kanade.presentation.theme.getThemeColorScheme(
                context = context,
                appTheme = appTheme,
                isDark = isDark,
                isAmoled = isPureBlack,
            ).copy(
                background = bgColor,
                onBackground = textColor,
            )
        }
    }

    MaterialTheme(colorScheme = colorScheme, content = content)
}
