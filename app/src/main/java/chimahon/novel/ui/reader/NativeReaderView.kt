package chimahon.novel.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.view.animation.DecelerateInterpolator
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import chimahon.novel.audio.AudioController
import chimahon.novel.audio.ListeningBridge
import chimahon.novel.audio.ListeningChapter
import chimahon.novel.audio.listeningScrollOffset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import uy.kohesive.injekt.api.get
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import chimahon.nativeepub.LongPressGate
import chimahon.nativeepub.NativeEpub
import chimahon.novel.data.epub.EpubBook
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import tachiyomi.i18n.MR
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs

// â”€â”€â”€ The native alternative to ReaderWebView â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
//
// Callback surface of the reader bridge (commands in, lookup / image
// tap / progress callbacks out) so ReaderScreen can swap engines behind the
// `native_reader_engine` preference. Text chapters render through the
// vendored native engine (chimahon/nativeepub); image-only chapters are
// never handed here (ReaderScreen routes them to NativeImageChapterView).

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NativeReaderView(
    modifier: Modifier = Modifier,
    bridge: ReaderBridge,
    wordPlayback: AudioController?,
    viewModel: ReaderViewModel,
    readerSettings: ReaderSettings,
    onNextChapter: () -> Boolean,
    onPreviousChapter: () -> Boolean,
    onProgressChanged: (Double) -> Unit,
    onTap: () -> Unit = {},
    onTapTop: () -> Unit = {},
    onTapBottom: () -> Unit = {},
    swipeThresholdPx: Int = 96,
    tapZonePercent: Int = 20,
    isPopupActive: Boolean = false,
    hudVisible: Boolean = false,
    onTextSelected: (ReaderLookup) -> Unit = {},
    onSelectionActionsRequested: (begin: Int, end: Int, text: String, x: Float, y: Float, w: Float, h: Float, preferBelow: Boolean) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onSelectionCleared: () -> Unit = {},
    onSentenceReady: (sentence: String) -> Unit = {},
    onDismissPopupRequested: () -> Unit = {},
    onInternalLinkClicked: (url: String) -> Unit = {},
    scanWholeWord: Boolean = false,
    onPageTurned: () -> Unit = {},
    onScrollMoved: () -> Unit = {},
    onImageTapped: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember { NativeReaderSession(context.applicationContext, scope) }
    val dictionaryPreferences = remember {
        uy.kohesive.injekt.Injekt.get<eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences>()
    }
    val eInkMode by remember(dictionaryPreferences) {
        dictionaryPreferences.eInkMode().changes()
    }.collectAsState(dictionaryPreferences.eInkMode().get())

    // (Re)open the book when the ViewModel/document changes. Opening is
    // native-side and quick; layouts happen per chapter on the views below.
    var bookReady by remember(viewModel) { mutableStateOf(false) }
    LaunchedEffect(viewModel) {
        bookReady = false
        withContext(Dispatchers.IO) { session.open(viewModel) }
        bookReady = true
    }

    // Keep highlights synced across image-chapter mounts (disposing NativeReaderView
    // resets the session, so re-seed from ViewModel whenever highlights or session mount).
    LaunchedEffect(viewModel.highlights) {
        session.setHighlights(viewModel.highlights)
    }

    DisposableEffect(session) {
        onDispose { scope.launch(Dispatchers.IO) { session.close() } }
    }

    // Chapter index / progress from the bridge drive layout+restore, exactly
    // like LoadChapter / JumpToFragment always did.
    var chapterUrl by remember { mutableStateOf<String?>(null) }
    var chapterProgress by remember { mutableStateOf(0.0) }
    var jumpFragment by remember { mutableStateOf<String?>(null) }
    var jumpFragmentNonce by remember { mutableStateOf(0) }

    // Drain bridge commands into native state. Event-driven via the
    // bridge's commandSignal (no polling timer waking the process at idle).
    // Handled commands are tracked by identity: reloading the same data
    // class twice (retry) must re-apply, so remove each once processed and
    // never dedupe by value.
    LaunchedEffect(bridge) {
        while (true) {
            if (bridge.pendingCommands.isEmpty()) {
                bridge.awaitCommandSignal()
                continue
            }
            val pending = bridge.pendingCommands.toList()
            for (cmd in pending) {
                bridge.pendingCommands.remove(cmd)
                when (cmd) {
                    is ReaderCommand.LoadChapter -> {
                        chapterUrl = cmd.url
                        chapterProgress = cmd.progress
                        jumpFragment = null
                    }
                    is ReaderCommand.LoadChapterHtml -> {
                        chapterUrl = cmd.url
                        chapterProgress = cmd.progress
                        jumpFragment = null
                    }
                    is ReaderCommand.JumpToFragment -> {
                        jumpFragment = cmd.fragment
                        jumpFragmentNonce++
                    }
                    is ReaderCommand.ApplySettings -> Unit // settings arrive as props
                    is ReaderCommand.ClearSelection -> session.clearSelection()
                    is ReaderCommand.Paginate -> session.paginate(cmd.forward)
                    is ReaderCommand.SeekPage -> session.seekToPage(cmd.pageIndex)
                    is ReaderCommand.ChangeFocusMode -> Unit // focus is ReaderScreen chrome here
                    is ReaderCommand.ChangeMode -> Unit // continuous handled by ReaderScreen choice
                    is ReaderCommand.UpdateTextColor -> Unit
                    is ReaderCommand.HighlightSelection -> session.highlightSelection(cmd.charCount)
                    is ReaderCommand.GetSelectionBounds -> {
                        cmd.onResult(withContext(Dispatchers.IO) { session.selectionBounds(cmd.charCount, cmd.startOffset) })
                    }
                    is ReaderCommand.AddHighlight ->
                        viewModel.addHighlight(cmd.spine, cmd.begin, cmd.end, cmd.text, cmd.color)
                    is ReaderCommand.DeleteHighlight -> viewModel.deleteHighlight(cmd.id)
                    is ReaderCommand.SetHighlights -> session.setHighlights(cmd.highlights)
                    is ReaderCommand.JumpToOffset -> session.jumpToOffset(cmd.spine, cmd.offset)
                }
            }
        }
    }

    val audio = bridge.listening
    val find = audio.find
    val cue = audio.cue
    if (cue != null || audio.awaitingNextCue) {
        DisposableEffect(session) { onDispose { session.clearAudioLine() } }
    }
    if (find != null || cue != null) {
        val layout = session.installedLayout
        val chapter = viewModel.index
        LaunchedEffect(find, layout, chapter) {
            if (find != null && session.hasLayout(chapter)) {
                val match = session.findAudioLine(find)
                if (session.installedLayout == layout && session.hasLayout(chapter)) audio.found(find, match)
            }
        }
        LaunchedEffect(cue, layout, chapter) {
            if (cue == null) return@LaunchedEffect
            val url = viewModel.chapterFileUrl(chapter)
            if (cue.targetUrl != null && cue.targetUrl != url) {
                session.clearAudioLine()
            } else if (session.hasLayout(chapter)) {
                val needsChapter = session.followAudioLine(cue)
                if (session.installedLayout == layout && session.hasLayout(chapter)) {
                    audio.followed(cue, url, needsChapter, matched = session.hasListeningHighlight)
                }
            }
        }
    }

    // Keep the HUD floating over the page (Manga Reader parity) so toggling
    // the bars never triggers a relayout, resize, or page-count shift.
    LaunchedEffect(bookReady, chapterUrl, chapterProgress, jumpFragment, jumpFragmentNonce, readerSettings) {
        if (!bookReady) return@LaunchedEffect
        val url = chapterUrl ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            session.loadChapterIfNeeded(url, chapterProgress, jumpFragment, jumpFragmentNonce)
        }
    }

    Box(
        modifier = modifier
            .background(Color(readerSettings.backgroundColor)),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                NativeReaderContainer(ctx).apply {
                    pagedView.setSelectionStyle(eInkMode, readerSettings.textColor)
                    continuousView.setSelectionStyle(eInkMode, readerSettings.textColor)
                    session.attach(this, viewModel, bridge, readerSettings,
                        onNextChapter, onPreviousChapter, onProgressChanged, onTap,
                        onTapTop, onTapBottom, swipeThresholdPx, tapZonePercent,
                        isPopupActive, onTextSelected, onSentenceReady,
                        onDismissPopupRequested, onInternalLinkClicked, onPageTurned,
                        onImageTapped, onSelectionActionsRequested, onSelectionCleared, onScrollMoved)
                }
            },
            update = { view ->
                session.wordPlayback = wordPlayback
                view.pagedView.setSelectionStyle(eInkMode, readerSettings.textColor)
                view.continuousView.setSelectionStyle(eInkMode, readerSettings.textColor)
                session.updateSettings(viewModel, readerSettings, isPopupActive, hudVisible, swipeThresholdPx, scanWholeWord)
            },
        )
    }
}

// â”€â”€â”€ Session: book handle + per-chapter document, all native work off-main â”€

private class NativeReaderSession(private val appContext: Context, private val scope: CoroutineScope) {
    var wordPlayback: AudioController? = null
    private var wordSeek: Job? = null

    // Serializes native handle access: layout/render run on IO, gestures on
    // main, close from disposal â€” all touch the same document handle.
    private val lock = Any()
    private var bookHandle = 0L
    private var documentHandle = 0L
    private var pageCount = 0
    @Volatile private var pageIndex = 0
    private var vertical = false
    private var currentBitmap: Bitmap? = null
    private var page: NativePageView? = null
    private val scrollWorker = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "NativeReaderScroll").apply { isDaemon = true }
    }
    private var viewModel: ReaderViewModel? = null
    private var bridge: ReaderBridge? = null
    private var settings: ReaderSettings = ReaderSettings()
    private var contentWidth = 1
    private var contentHeight = 1
    private var marginX = 0
    private var marginY = 0
    private var viewportWidth = 1
    private var viewportHeight = 1
    private var fontPath: String = "/system/fonts/NotoSerifCJK-Regular.ttc"
    private var loadedSpine = -1
    private var loadedUrl: String? = null
    private var continuous = false

    // Callbacks (set on attach)
    private var onNextChapter: () -> Boolean = { false }
    private var onPreviousChapter: () -> Boolean = { false }
    private var onProgressChanged: (Double) -> Unit = {}
    private var onTap: () -> Unit = {}
    private var onTapTop: () -> Unit = {}
    private var onTapBottom: () -> Unit = {}
    private var swipeThresholdPx = 96
    private var tapZonePercent = 20
    private var popupActive = false
    private var hudVisible = false
    private var onTextSelected: (ReaderLookup) -> Unit = {}
    private var storedHighlights: List<tachiyomi.domain.novel.model.NovelHighlight> = emptyList()
    private var onSelectionActionsRequested: (begin: Int, end: Int, text: String, x: Float, y: Float, w: Float, h: Float, preferBelow: Boolean) -> Unit = { _, _, _, _, _, _, _, _ -> }
    private var onSelectionCleared: () -> Unit = {}
    private var onSentenceReady: (String) -> Unit = {}
    private var onDismissPopupRequested: () -> Unit = {}
    private var onInternalLinkClicked: (String) -> Unit = {}
    private var onPageTurned: () -> Unit = {}
    private var onScrollMoved: () -> Unit = {}
    private var onImageTapped: (String) -> Unit = {}

    // Selection state (source-byte range in the current chapter)
    private var selBegin = -1
    private var selEnd = -1
    // Fixed anchor word range for drag expansion (long-press): dragging
    // extends one edge from the anchor word; the other edge stays pinned.
    private var anchorBegin = -1
    // -1 = initial selection, 0 = start handle dragged, 1 = end handle dragged
    private var lastDraggedHandle = -1
    private var anchorEnd = -1
    // Tap mode: no handles.
    private var selectionShowHandles = true
    @Volatile private var selectionGeneration = 0L
    private var scanWholeWord = false

    // ── True continuous (scroll) mode state ─────────────────────────────
    // Single unbroken document view (NativeContinuousView) backed by the
    // ±2 viewport-sized tile bitmap pool. Selection, handles, highlights,
    // taps, and scrolling all share one chapter-wide coordinate space.
    private var container: NativeReaderContainer? = null
    private var continuousView: NativeContinuousView? = null
    private val scrollLoading = HashSet<Int>()
    @Volatile private var scrollCurrentPage = 0
    @Volatile private var docContinuous = false
    private var continuousExtent = 0f
    private var scrollInstalling = false
    @Volatile private var cachedVerticalRtl = false
    @Volatile private var cachedHorizontalRtl = false
    private var cachedPageAnchors = IntArray(0)
    private var cachedFirstAnchor = -1
    private var cachedLastAnchor = -1
    private val scrollBitmapPoolLock = Any()
    private val scrollBitmapPool = ArrayDeque<Bitmap>()
    private var lastProgressPublishMs = 0L
    private var pendingProgressRunnable: Runnable? = null

    // Reading position as a native source offset: survives relayouts and
    // mode/writing-mode switches, unlike page numbers or fractions.
    private data class ScrollPos(val offset: Int, val intraFraction: Float)

    private var pendingRestorePos: ScrollPos? = null
    // Preserved across back-to-back relayouts (e.g. toggling HUD on/off or
    // dragging appearance sliders) so repagination never ratchets backwards;
    // cleared on any real user navigation (page turn, manual scroll, jump, chapter load).
    private var pinnedRestorePos: ScrollPos? = null
    private var pendingIntraFraction = 0f
    private var pendingContinuousReadOffset: Float? = null
    private var suppressPageTurned = false
    private var suppressToken = 0
    // Jump target waiting for its chapter layout to install (cross-chapter
    // jumps race the async chapter load; consumed at install).
    private var pendingJump: Pair<Int, Int>? = null
    private var jumpToken = 0

    fun attach(
        page: NativeReaderContainer,
        viewModel: ReaderViewModel,
        bridge: ReaderBridge,
        settings: ReaderSettings,
        onNextChapter: () -> Boolean,
        onPreviousChapter: () -> Boolean,
        onProgressChanged: (Double) -> Unit,
        onTap: () -> Unit,
        onTapTop: () -> Unit,
        onTapBottom: () -> Unit,
        swipeThresholdPx: Int,
        tapZonePercent: Int,
        isPopupActive: Boolean,
        onTextSelected: (ReaderLookup) -> Unit,
        onSentenceReady: (String) -> Unit,
        onDismissPopupRequested: () -> Unit,
        onInternalLinkClicked: (String) -> Unit,
        onPageTurned: () -> Unit,
        onImageTapped: (String) -> Unit,
        onSelectionActionsRequested: (begin: Int, end: Int, text: String, x: Float, y: Float, w: Float, h: Float, preferBelow: Boolean) -> Unit = { _, _, _, _, _, _, _, _ -> },
        onSelectionCleared: () -> Unit = {},
        onScrollMoved: () -> Unit = {},
    ) {
        this.container = page
        this.page = page.pagedView
        this.continuousView = page.continuousView
        this.viewModel = viewModel
        this.bridge = bridge
        this.settings = settings
        this.onNextChapter = onNextChapter
        this.onPreviousChapter = onPreviousChapter
        this.onProgressChanged = onProgressChanged
        this.onTap = onTap
        this.onTapTop = onTapTop
        this.onTapBottom = onTapBottom
        this.swipeThresholdPx = swipeThresholdPx
        this.tapZonePercent = tapZonePercent
        this.popupActive = isPopupActive
        this.onTextSelected = onTextSelected
        this.onSentenceReady = onSentenceReady
        this.onDismissPopupRequested = onDismissPopupRequested
        this.onInternalLinkClicked = onInternalLinkClicked
        this.onPageTurned = onPageTurned
        this.onScrollMoved = onScrollMoved
        this.onImageTapped = onImageTapped
        this.onSelectionActionsRequested = onSelectionActionsRequested
        this.onSelectionCleared = onSelectionCleared
        this.storedHighlights = viewModel.highlights
        continuous = settings.continuousMode
        prevContinuousMode = continuous
        page.pagedView.selectionListener = object : NativePageView.SelectionListener {
            override fun onSelectionStart(x: Float, y: Float): Boolean = selectionStart(x, y)
            override fun onSelectionExtend(x: Float, y: Float) = selectionExtend(x, y)
            override fun onSelectionEnd() = selectionEnd(fromLookup = false)
            override fun onSelectionHandle(handle: Int, x: Float, y: Float): Int = selectionHandle(handle, x, y)
            override fun onSelectionCleared() = clearSelection()
        }
        page.pagedView.verticalWriting = settings.verticalWriting
        page.pagedView.rtlPaging = settings.verticalWriting || settings.rtlReading
        page.pagedView.flingThresholdPx = swipeThresholdPx
        page.pagedView.tapListener = object : NativePageView.TapListener {
            override fun onTap(x: Float, y: Float) = handleTap(x, y)
            override fun wordAction(x: Float, y: Float) = wordActionAt(pageIndex, x - marginX, y - marginY)
            override fun onSwipeForward() = turnForward()
            override fun onSwipeBackward() = turnBackward()
        }
        page.continuousView.swipeThresholdPx = swipeThresholdPx
        page.continuousView.callbacks = object : NativeContinuousView.Callbacks {
            override fun onReadOffsetChanged(readOffset: Float, fromUser: Boolean) {
                if (pageCount > 0 && continuous && !scrollInstalling) onScrollVisible()
            }
            override fun onScrollSettled() {
                if (continuous && selBegin >= 0 && selEnd > selBegin && selectionShowHandles) {
                    selectionEndContinuous(fromLookup = false)
                }
            }
            override fun wordAction(stripX: Float, stripY: Float) = wordActionAt(-1, stripX, stripY)
            override fun onTap(viewX: Float, viewY: Float, stripX: Float, stripY: Float) =
                handleContinuousTap(viewX, viewY, stripX, stripY)
            override fun onEdgeSwipeForward() {
                if (selBegin >= 0) clearSelection()
                onNextChapter()
            }
            override fun onEdgeSwipeBackward() {
                if (selBegin >= 0) clearSelection()
                onPreviousChapter()
            }
            override fun onSelectionStart(stripX: Float, stripY: Float): Boolean =
                selectionStartContinuous(stripX, stripY)
            override fun onSelectionExtend(stripX: Float, stripY: Float) =
                selectionExtendContinuous(stripX, stripY)
            override fun onSelectionHandle(handle: Int, stripX: Float, stripY: Float): Int =
                selectionHandleContinuous(handle, stripX, stripY)
            override fun onSelectionEnd() = selectionEndContinuous(fromLookup = false)
            override fun onSelectionCleared() = clearSelection()
        }
        page.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            val w = right - left
            val h = bottom - top
            if (w > 0 && h > 0 && (w != viewportWidth || h != viewportHeight)) {
                onViewportResized()
            }
        }
    }

    fun open(viewModel: ReaderViewModel) {
        val document: EpubBook = viewModel.document
        closeBookOnly()
        val spineHrefs = Array(document.linearSpineItems.size) { i ->
            document.getChapterHref(i).orEmpty()
        }
        val baseDir = (document.extractedDir ?: viewModel.rootUrl).absolutePath
        bookHandle = try {
            if (document.zipPath.isNotBlank()) {
                NativeEpub.openBook(document.zipPath)
            } else {
                NativeEpub.openExternal(
                    baseDir,
                    document.title.orEmpty(),
                    document.author.orEmpty(),
                    document.contentDirectory,
                    spineHrefs,
                )
            }
        } catch (_: Exception) {
            0L
        }
        if (bookHandle != 0L) {
            runCatching {
                NativeEpub.setDisplayDensity(bookHandle, appContext.resources.displayMetrics.density)
            }
        }
        loadedSpine = -1
        loadedUrl = null
        pinnedRestorePos = null
        pendingRestorePos = null
        sheetsCacheValid = false
    }

    fun close() {
        pendingJump = null
        mainHandler.removeCallbacksAndMessages(null)
        clearScrollWindow()
        synchronized(lock) {
            closeDocumentOnly()
            closeBookOnly()
        }
        scrollWorker.shutdownNow()
    }

    private fun runOnWorker(block: () -> Unit) {
        if (scrollWorker.isShutdown) return
        try {
            scrollWorker.execute(block)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    // Caller holds lock. Bitmap not recycled here.
    private fun closeDocumentOnlyLocked(clearUrl: Boolean = true) {
        if (documentHandle != 0L) {
            NativeEpub.closeDocument(documentHandle)
            documentHandle = 0L
        }
        currentBitmap = null
        pageCount = 0
        pageIndex = 0
        loadedSpine = -1
        if (clearUrl) loadedUrl = null
    }

    private fun closeDocumentOnly() {
        val bmp = synchronized(lock) {
            val b = currentBitmap
            closeDocumentOnlyLocked()
            b
        }
        bmp?.recycle()
    }

    private fun closeBookOnly() {
        if (bookHandle != 0L) {
            NativeEpub.closeBook(bookHandle)
            bookHandle = 0L
        }
    }

    fun updateSettings(
        viewModel: ReaderViewModel,
        settings: ReaderSettings,
        isPopupActive: Boolean,
        hudVisible: Boolean = false,
        swipeThresholdPx: Int = this.swipeThresholdPx,
        scanWholeWord: Boolean = this.scanWholeWord,
    ) {
        this.viewModel = viewModel
        this.swipeThresholdPx = swipeThresholdPx
        this.scanWholeWord = scanWholeWord
        val changed = settings != this.settings
        val hudChanged = this.hudVisible != hudVisible
        // Capture by source offset before anything (mode switch, relayout
        // from appearance/HUD/writing-mode changes) moves the surface.
        if ((changed || hudChanged) && documentHandle != 0L && pageCount > 0) {
            if (pinnedRestorePos == null) {
                pinnedRestorePos = captureScrollPos()
            }
            pinnedRestorePos?.let { pendingRestorePos = it }
        }
        this.settings = settings
        popupActive = isPopupActive
        this.hudVisible = hudVisible
        continuous = settings.continuousMode
        tapZonePercent = settings.tapZonePercent
        // Gesture flags must track live settings, not attach-time values.
        page?.verticalWriting = settings.verticalWriting
        page?.rtlPaging = settings.verticalWriting || settings.rtlReading
        page?.flingThresholdPx = swipeThresholdPx
        continuousView?.swipeThresholdPx = swipeThresholdPx
        // NOTE: no relayout here â€” update{} runs on the main thread during
        // composition. The chapter load in update{} re-runs layout whenever
        // the url/progress changes; appearance-only changes set settingsDirty
        // and are picked up by loadChapterIfNeeded's force path below.
        if (changed && documentHandle != 0L) {
            settingsDirty = true
            // Continuous/paginated is a structural switch, not a relayout:
            // rebuild the visible surface only when the mode actually
            // toggles. Appearance-only changes (theme, fonts, margins) go
            // through the debounced relayout in loadChapterIfNeeded instead
            // of a redundant surface rebuild + re-render on every tick.
            if (prevContinuousMode == null) prevContinuousMode = continuous
            if (continuous != prevContinuousMode) {
                prevContinuousMode = continuous
                switchScrollSurface()
            }
        }
    }

    private fun switchScrollSurface() {
        val root = container ?: return
        if (selBegin >= 0) clearSelection()
        // Restore by source offset from the surface being left.
        val pos = if (documentHandle != 0L && pageCount > 0) {
            captureScrollPos(fromContinuous = !continuous)
        } else {
            null
        }
        if (pos != null) {
            pageIndex = NativeEpub.pageForSource(documentHandle, pos.offset)
                .coerceIn(0, pageCount - 1)
            pendingIntraFraction = if (continuous) pos.intraFraction else 0f
            pendingContinuousReadOffset = if (continuous && docContinuous) {
                NativeEpub.continuousOffsetForSource(documentHandle, pos.offset).takeIf { it >= 0f }
            } else {
                null
            }
        }
        if (continuous) {
            page?.visibility = View.GONE
            setupScrollWindow()
            refreshHighlightVisuals()
        } else {
            clearScrollWindow()
            page?.visibility = View.VISIBLE
            if (documentHandle != 0L) {
                showPage(pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0)), animate = false)
                reportProgress()
            }
        }
        root.invalidate()
    }

    private var settingsDirty = false
    private var prevContinuousMode: Boolean? = null
    private var handledFragmentNonce = 0
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val pendingLayoutToken = java.util.concurrent.atomic.AtomicLong(0L)
    private var cachedSheetsSpine = -1
    private var cachedSheets: String? = null
    private var sheetsCacheValid = false
    // Cache sanitized publisher CSS by (path, lastModified) across all chapters in the book.
    private val sanitizedCssFileCache = HashMap<String, Pair<Long, String>>()

    private fun onViewportResized() {
        val spine = loadedSpine
        if (spine < 0 || documentHandle == 0L) return
        scheduleRelayout(spine, fragment = null)
    }

    private fun scheduleRelayout(spine: Int, fragment: String? = null) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            mainHandler.post { scheduleRelayout(spine, fragment) }
            return
        }
        if (documentHandle == 0L || spine < 0) return
        if (pinnedRestorePos == null) {
            pinnedRestorePos = captureScrollPos()
        }
        if (pendingRestorePos == null) {
            pendingRestorePos = pinnedRestorePos
        }
        val token = pendingLayoutToken.incrementAndGet()
        mainHandler.postDelayed({
            if (token == pendingLayoutToken.get()) {
                val restorePos = pendingRestorePos.also { pendingRestorePos = null }
                    ?: pinnedRestorePos
                    ?: captureScrollPos()
                runOnWorker {
                    layoutChapter(spine, restorePos = restorePos)
                    if (!fragment.isNullOrEmpty()) jumpToFragment(fragment)
                }
            }
        }, 120)
    }

    /** Load [url]'s chapter if it isn't the one on screen. [progress] < 0 keeps the page. */
    fun loadChapterIfNeeded(
        url: String?,
        progress: Double,
        fragment: String?,
        fragmentNonce: Int = 0,
        force: Boolean = false,
    ) {
        if (url == null || bookHandle == 0L) return
        val effectiveForce = force || settingsDirty
        settingsDirty = false
        val activeFragment = if (!fragment.isNullOrEmpty() && fragmentNonce != handledFragmentNonce) {
            fragment
        } else {
            null
        }
        if (!effectiveForce && url == loadedUrl && documentHandle != 0L) {
            if (activeFragment != null) {
                handledFragmentNonce = fragmentNonce
                jumpToFragment(activeFragment)
            }
            return
        }
        val vm = viewModel ?: return
        val spine = vm.getSpineIndexForHref(url) ?: return
        if (!effectiveForce && spine == loadedSpine && documentHandle != 0L) {
            loadedUrl = url
            if (activeFragment != null) {
                handledFragmentNonce = fragmentNonce
                jumpToFragment(activeFragment)
            }
            return
        }
        if (effectiveForce && spine == loadedSpine && url == loadedUrl && documentHandle != 0L) {
            // Appearance-only / HUD-inset / viewport-size change: coalesce bursts
            // (theme picker drags, slider moves, inset animations) into one relayout
            // and restore position by source offset captured before the relayout.
            if (activeFragment != null) handledFragmentNonce = fragmentNonce
            scheduleRelayout(spine, activeFragment)
            return
        }
        pendingLayoutToken.incrementAndGet()
        pendingRestorePos = null
        pinnedRestorePos = null
        if (activeFragment != null) handledFragmentNonce = fragmentNonce
        // Virtual books: hand the override in before layout (the loader has
        // already produced the XHTML; the bridge's LoadChapterHtml carries it,
        // and contentOverride holds the same string).
        val overrideHtml = vm.document.contentOverride[spine]
        if (overrideHtml != null) {
            runCatching { NativeEpub.setChapterOverride(bookHandle, spine, overrideHtml) }
        }
        layoutChapter(spine, progress, fragment = activeFragment)
        loadedUrl = url
    }

    private fun layoutChapter(spine: Int, progress: Double = -1.0, restorePos: ScrollPos? = null, fragment: String? = null) {
        val root = container ?: page ?: return
        val w = root.width.coerceAtLeast(1)
        val h = root.height.coerceAtLeast(1)
        viewportWidth = w
        viewportHeight = h
        val density = appContext.resources.displayMetrics.density
        // Parity with the WebView: padding settings are percentages of the
        // viewport (hPad = iw * pct / 200 each side; content = iw*(100-pct)/100),
        // plus the vertical-mode bottom overlap of one font-size. The old
        // dp interpretation made a 10% setting nearly invisible.
        val hPad = (w * settings.horizontalPadding / 200.0).toInt()
        val vPad = (h * settings.verticalPadding / 200.0).toInt()
        val bottomOverlap = if (settings.verticalWriting && !continuous) {
            kotlin.math.ceil(settings.fontSize * density).toInt()
        } else 0
        contentWidth = (w * (100.0 - settings.horizontalPadding) / 100.0).toInt().coerceAtLeast(1)
        contentHeight = (h * (100.0 - settings.verticalPadding) / 100.0).toInt()
            .minus(bottomOverlap).minus(2).coerceAtLeast(1)
        marginX = hPad
        marginY = vPad

        val font = resolveFontPath()
        val token = layoutToken.incrementAndGet()
        var oldBitmap: Bitmap? = null
        val requestedContinuous = settings.continuousMode
        val doc = synchronized(lock) {
            oldBitmap = currentBitmap
            try {
                NativeEpub.openDocument(
                    bookHandle, spine, contentWidth, contentHeight, font,
                    // JNI contract: font_scale multiplies the 16px base size
                    // in layout (standalone passes ~density for 16sp).
                    // Chimahon's fontSize is absolute sp (default 18), so
                    // scale = fontSize / 16 * density... but density already
                    // converts sp->px, and the engine's base is 16px at
                    // density 1. Net: fontSize(sp) * density(px/sp) / 16.
                    ((settings.fontSize / 16.0) * density).toFloat(),
                    settings.lineHeight.toFloat(),
                    settings.textColor,
                    settings.backgroundColor,
                    when {
                        settings.verticalWriting -> "vertical-rl"
                        settings.rtlReading -> "horizontal-rtl"
                        else -> "horizontal-tb"
                    },
                    settings.hideFurigana,
                    sanitizedSheetsFor(spine),
                    buildNativeBaseCss(),
                    requestedContinuous,
                )
            } catch (e: Exception) {
                android.util.Log.w("NativeReader", "openDocument failed", e)
                0L
            }.also { newDoc ->
                // Close the previous doc only after the new one opened, so a
                // concurrent layout never closes a doc another layout is
                // about to install. Preserve loadedUrl on same-spine relayouts
                // so subsequent HUD/settings toggles still take scheduleRelayout.
                if (newDoc != 0L) closeDocumentOnlyLocked(clearUrl = (spine != loadedSpine))
            }
        }
        if (doc == 0L) {
            root.post { oldBitmap?.recycle() }
            return
        }
        // Install on main thread.
        root.post {
            if (token != layoutToken.get()) {
                synchronized(lock) {
                    if (documentHandle != doc) NativeEpub.closeDocument(doc)
                }
                oldBitmap?.recycle()
                return@post
            }
            documentHandle = doc
            loadedSpine = spine
            installedLayout = token
            docContinuous = requestedContinuous
            vertical = NativeEpub.isVertical(doc)
            pageCount = NativeEpub.pageCount(doc).coerceAtLeast(1)
            continuousExtent = if (requestedContinuous) NativeEpub.continuousExtent(doc) else 0f
            cachedVerticalRtl = vertical && NativeEpub.isVerticalRtl(doc)
            cachedHorizontalRtl = !vertical && NativeEpub.isHorizontalRtl(doc)
            page?.rtlPaging = cachedVerticalRtl || cachedHorizontalRtl
            val anchors = IntArray(pageCount) { p -> NativeEpub.pageAnchor(doc, p) }
            cachedPageAnchors = anchors
            cachedFirstAnchor = anchors.firstOrNull { it >= 0 } ?: -1
            cachedLastAnchor = anchors.lastOrNull { it >= 0 } ?: -1
            val publishedCount = pageCount
            // Convert to a page only now, against the new document: a
            // captured source offset maps directly; a saved fraction uses
            // the 0-based anchor span [firstAnchor..lastAnchor] so <head> bytes
            // never skew progress or collapse early TTU positions to page 0.
            var restoredIntra = restorePos?.intraFraction ?: 0f
            var exactReadOffset: Float? = null
            val firstAnchor = cachedFirstAnchor
            val lastAnchor = cachedLastAnchor
            pageIndex = when {
                !fragment.isNullOrEmpty() -> {
                    val fragPage = NativeEpub.pageForId(doc, fragment)
                    if (requestedContinuous) {
                        exactReadOffset = NativeEpub.continuousOffsetForId(doc, fragment).takeIf { it >= 0f }
                    }
                    if (fragPage in 0 until pageCount) {
                        restoredIntra = 0f
                        fragPage
                    } else if (restorePos != null && restorePos.offset >= 0) {
                        if (requestedContinuous) {
                            exactReadOffset = NativeEpub.continuousOffsetForSource(doc, restorePos.offset).takeIf { it >= 0f }
                        }
                        NativeEpub.pageForSource(doc, restorePos.offset)
                    } else if (progress >= 0.0) {
                        val span = lastAnchor - firstAnchor
                        if (firstAnchor >= 0 && span > 0) {
                            val offset = firstAnchor + (progress * span).toInt()
                            val pg = NativeEpub.pageForSource(doc, offset)
                            restoredIntra = intraFractionForOffset(doc, offset, pg, lastAnchor)
                            if (requestedContinuous) {
                                exactReadOffset = NativeEpub.continuousOffsetForSource(doc, offset).takeIf { it >= 0f }
                            }
                            pg
                        } else {
                            (progress * (pageCount - 1)).toInt()
                        }
                    } else {
                        pageIndex
                    }
                }
                restorePos != null && restorePos.offset >= 0 -> {
                    if (requestedContinuous) {
                        exactReadOffset = NativeEpub.continuousOffsetForSource(doc, restorePos.offset).takeIf { it >= 0f }
                    }
                    NativeEpub.pageForSource(doc, restorePos.offset)
                }
                progress >= 0.0 -> {
                    val span = lastAnchor - firstAnchor
                    if (firstAnchor >= 0 && span > 0) {
                        val offset = firstAnchor + (progress * span).toInt()
                        val pg = NativeEpub.pageForSource(doc, offset)
                        restoredIntra = intraFractionForOffset(doc, offset, pg, lastAnchor)
                        if (requestedContinuous) {
                            exactReadOffset = NativeEpub.continuousOffsetForSource(doc, offset).takeIf { it >= 0f }
                        }
                        pg
                    } else {
                        val pageSize = if (vertical) contentWidth.toFloat() else contentHeight.toFloat()
                        val maxOff = (continuousExtent - pageSize).coerceAtLeast(0f)
                        if (requestedContinuous && maxOff > 0f) {
                            exactReadOffset = (progress.toFloat() * maxOff).coerceIn(0f, maxOff)
                        }
                        (progress * (pageCount - 1)).toInt()
                    }
                }
                else -> pageIndex
            }.coerceIn(0, pageCount - 1)
            // Only consume pendingJump when this layout is for the target spine;
            // an unrelated relayout of the previous chapter must not drop it.
            pendingJump?.let { (jumpSpine, jumpOffset) ->
                if (jumpSpine == spine) {
                    pendingJump = null
                    jumpToken++
                    val pg = NativeEpub.pageForSource(doc, jumpOffset)
                    pageIndex = pg.coerceIn(0, pageCount - 1)
                    restoredIntra = intraFractionForOffset(doc, jumpOffset, pageIndex, lastAnchor)
                    if (requestedContinuous) {
                        exactReadOffset = NativeEpub.continuousOffsetForSource(doc, jumpOffset).takeIf { it >= 0f }
                    }
                }
            }
            val publishedIndex = pageIndex
            (container ?: page)?.post { bridge?.updatePageInfo(publishedIndex, publishedCount) }
            lastReportedProgress = -1.0
            pendingIntraFraction = restoredIntra
            pendingContinuousReadOffset = exactReadOffset
            if (oldBitmap != null && oldBitmap !== currentBitmap) oldBitmap?.recycle()
            if (continuous) {
                setupScrollWindow()
                refreshHighlightVisuals()
            } else {
                clearScrollWindow()
                page?.visibility = View.VISIBLE
                showPage(pageIndex, animate = false)
                reportProgress()
            }
        }
    }

    /**
     * The WebView's forced rules (buildBaseCSS) translated to the native
     * cascade, so the two engines start from the same stylesheet:
     * single inherited font, Calibre line-height 1.65 when the book strips
     * it, overflow-wrap anywhere, paragraph spacing, avoid-break for
     * figures/tables/images. Writing-mode is forced by the JNI layer.
     */
    private fun buildNativeBaseCss(): String {
        val pSpacing = settings.paragraphSpacing
        return buildString {
            // Only override publisher font families when the user picked an
            // explicit external font file; otherwise keep @font-face families.
            if (!settings.fontUrl.isNullOrEmpty()) {
                appendLine("body * { font-family: inherit !important; }")
            }
            appendLine("html, body { margin: 0 !important; padding: 0 !important; }")
            // Calibre books: line-height stripped by the sanitizer; the
            // WebView injects 1.65. The settings line-height rule in JNI
            // already forces the user's value with !important; this is the
            // fallback when no setting was passed.
            appendLine("body { line-height: 1.65; }")
            appendLine("p, div, span, a, li, td, th, blockquote, h1, h2, h3, h4, h5, h6 { overflow-wrap: anywhere !important; }")
            appendLine("pre, code { white-space: pre-wrap !important; overflow-wrap: anywhere !important; }")
            if (pSpacing > 0.0) {
                appendLine("p { margin-block-start: 0 !important; margin-block-end: ${pSpacing}em !important; }")
            }
            if (settings.layoutAdvanced && settings.characterSpacing != 0.0) {
                // WebView only applies character spacing in Advanced mode.
                appendLine("body { letter-spacing: ${settings.characterSpacing}em !important; }")
            }
            // EPUB reading-system media containment (Readium CSS "media
            // overflow"; CSS 2.1 §10.4 min/max rules for replaced elements):
            // images never exceed the page box in either axis, aspect kept.
            appendLine("img, svg { max-width: 100% !important; max-height: 100% !important; }")
            // WebView parity: keep gaiji inline icons sized to 1em even
            // if a book omits style-standard.css or overrides img display.
            appendLine("img.gaiji, img.gaiji-line { display: inline-block; height: 1em; width: auto; margin: 0; padding: 0; }")
            // WebView parity: consistent ruby annotation sizing.
            appendLine("rt { font-size: 0.45em; }")
            if (settings.avoidPageBreak) {
                appendLine("p, img, svg, figure, table { break-inside: avoid !important; }")
            }
            if (settings.justifyText) {
                appendLine("p, div, li, blockquote { text-align: justify !important; }")
            }
        }
    }

    /**
     * Publisher stylesheets through Chimahon's own sanitizer â€” the exact
     * text the WebView would receive. Sheets are NUL-framed in reading
     * order; the JNI layer falls back to raw CSS when this is empty.
     * Only linked sheets are sanitized here (inline <style> content is
     * already sanitized for virtual books via sanitizeReaderHtml, and for
     * zip books the engine's own cascade handles it).
     */
    private fun sanitizedSheetsFor(spine: Int): String? {
        if (sheetsCacheValid && spine == cachedSheetsSpine) return cachedSheets
        val result = computeSanitizedSheets(spine)
        cachedSheetsSpine = spine
        cachedSheets = result
        sheetsCacheValid = true
        return result
    }

    private fun computeSanitizedSheets(spine: Int): String? {
        val vm = viewModel ?: return null
        if (vm.document.zipPath.isNotBlank()) return null // engine reads zip; see doc
        val chapterHref = vm.document.getChapterHref(spine) ?: return null
        val baseDir = vm.document.extractedDir ?: vm.rootUrl
        val chapterFile = File(baseDir, chapterHref)
        val html = try {
            chapterFile.takeIf { it.isFile }?.readText()
                ?: vm.document.contentOverride[spine]
        } catch (_: Exception) {
            null
        } ?: return null
        val sheets = mutableListOf<String>()
        // Match <link ...> regardless of whether rel or href comes first.
        val linkTagRegex = Regex("(?i)<link\\b[^>]*>")
        val relStylesheetRegex = Regex("(?i)\\brel\\s*=\\s*[\"']?[^\"'\\s>]*stylesheet[^\"'\\s>]*[\"']?")
        val hrefAttrRegex = Regex("(?i)\\bhref\\s*=\\s*[\"']([^\"']+)[\"']")
        val commentRegex = Regex("""/\*[\s\S]*?\*/""")
        val importRegex = Regex(
            """(?i)@import\s+(?:url\(\s*["']?([^"')\s]+)["']?\s*\)|["']([^"']+)["'])[^;]*;""",
        )
        val visited = HashSet<String>()

        fun collectCssFile(cssFile: File, depth: Int) {
            if (depth > 16 || !cssFile.isFile) return
            val canonical = runCatching { cssFile.canonicalPath }.getOrElse { cssFile.absolutePath }
            if (!visited.add(canonical)) return
            runCatching {
                val mtime = cssFile.lastModified()
                val raw = cssFile.readText()
                // Expand @import rules in CSS cascade order (imported sheets first),
                // stripping /* ... */ comments first so commented-out @import lines
                // (e.g. style-check.css in Denshokyo EPUB 3 templates) are ignored.
                val uncommented = commentRegex.replace(raw, "")
                importRegex.findAll(uncommented).forEach { im ->
                    val target = im.groupValues[1].ifEmpty { im.groupValues[2] }.trim()
                    if (target.isNotEmpty() && !target.contains("://")) {
                        val importedFile = File(cssFile.parentFile, target.substringBefore('?').substringBefore('#'))
                        collectCssFile(importedFile, depth + 1)
                    }
                }
                val cached = sanitizedCssFileCache[canonical]
                val cleaned = if (cached != null && cached.first == mtime) {
                    cached.second
                } else {
                    sanitizeReaderCss(raw).also {
                        sanitizedCssFileCache[canonical] = mtime to it
                    }
                }
                sheets += cleaned
            }
        }

        linkTagRegex.findAll(html).forEach { m ->
            val tag = m.value
            if (!relStylesheetRegex.containsMatchIn(tag)) return@forEach
            val href = hrefAttrRegex.find(tag)?.groupValues?.getOrNull(1) ?: return@forEach
            val cssFile = File(chapterFile.parentFile, href.substringBefore('?').substringBefore('#'))
            collectCssFile(cssFile, 0)
        }
        if (sheets.isEmpty()) return null
        return sheets.joinToString("\u0000")
    }

    private fun resolveFontPath(): String {
        // Chimahon's chosen custom font becomes fontUrl (file:// uri). The
        // native engine takes a filesystem path; fall back to system CJK.
        val url = settings.fontUrl
        if (!url.isNullOrEmpty()) {
            val path = url.removePrefix("file://")
            if (File(path).isFile) return path
        }
        // "System Serif" / "System Sans-Serif" map to font-family serif /
        // sans-serif in the WebView; mirror with the matching system CJK
        // faces. Custom fonts arrive via fontUrl above.
        val candidates = if (settings.selectedFont == "System Sans-Serif") {
            listOf(
                "/system/fonts/NotoSansCJK-Regular.ttc",
                "/system/fonts/NotoSans-Regular.ttf",
                "/system/fonts/Roboto-Regular.ttf",
                "/system/fonts/NotoSerifCJK-Regular.ttc",
            )
        } else {
            listOf(
                "/system/fonts/NotoSerifCJK-Regular.ttc",
                "/system/fonts/NotoSerif-Regular.ttf",
                "/system/fonts/NotoSansCJK-Regular.ttc",
                "/system/fonts/Roboto-Regular.ttf",
            )
        }
        return candidates.firstOrNull { File(it).isFile } ?: candidates.last()
    }

    // ── True continuous surface ─────────────────────────────────────────
    //
    // Single unbroken NativeContinuousView backed by the ±2 tile bitmap pool.
    // Scrolling, taps, links, images, highlights, selection, and teardrop
    // handles all share one chapter-wide strip coordinate space matching C++
    // `tile_delta(0)`. Must be called on the main thread.

    private fun setupScrollWindow() {
        val cv = continuousView ?: return
        scrollInstalling = true
        clearScrollWindow()
        if (pageCount <= 0) {
            scrollInstalling = false
            return
        }

        val pageSize = if (vertical) contentWidth.toFloat() else contentHeight.toFloat()
        val targetPage = pageIndex.coerceIn(0, pageCount - 1)
        val initialOffset = pendingContinuousReadOffset
            ?: (targetPage * pageSize + pendingIntraFraction * pageSize)
        pendingContinuousReadOffset = null
        pendingIntraFraction = 0f

        page?.visibility = View.GONE
        cv.visibility = View.VISIBLE
        cv.swipeThresholdPx = swipeThresholdPx
        cv.configure(
            vertical = vertical,
            verticalRtl = cachedVerticalRtl,
            contentWidth = contentWidth,
            contentHeight = contentHeight,
            marginX = marginX,
            marginY = marginY,
            pageCount = pageCount,
            totalExtent = continuousExtent,
            backgroundColor = settings.backgroundColor,
            initialReadOffset = initialOffset,
        )
        scrollCurrentPage = cv.centerPageIndex()
        pageIndex = scrollCurrentPage
        scrollInstalling = false
        updateScrollWindow(scrollCurrentPage)
        lastReportedProgress = -1.0
        reportScrollProgress(force = true)
    }

    private fun clearScrollWindow() {
        val prevInstalling = scrollInstalling
        scrollInstalling = true
        pendingProgressRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingProgressRunnable = null
        continuousView?.clearAllTiles { bmp -> if (!bmp.isRecycled) bmp.recycle() }
        scrollLoading.clear()
        clearScrollBitmapPool()
        continuousView?.visibility = View.GONE
        scrollCurrentPage = 0
        scrollInstalling = prevInstalling
    }

    private fun onScrollVisible() {
        onScrollMoved()
        if (!suppressPageTurned) {
            pinnedRestorePos = null
            if (popupActive) onDismissPopupRequested()
        }
        val target = visibleScrollPageAtCenter()
        if (pageIndex != target) pageIndex = target
        if (target != scrollCurrentPage) {
            scrollCurrentPage = target
            updateScrollWindow(target)
            if (!suppressPageTurned) onPageTurned()
        }
        reportScrollProgress()
    }

    /** Top/bottom tap band height: at least 64dp and always covers vertical reader padding. */
    private fun tapTopZonePx(): Float {
        val base = (appContext.resources.displayMetrics.density * 64f).coerceAtLeast(1f)
        val maxBand = (viewportHeight * 0.35f).coerceAtLeast(base)
        return maxOf(base, marginY.toFloat()).coerceAtMost(maxBand)
    }

    /** Fraction of [center] page already scrolled past, along the reading axis. */
    private fun scrollIntraFraction(center: Int): Float {
        val cv = continuousView ?: return 0f
        val pageSize = if (vertical) contentWidth.toFloat() else contentHeight.toFloat()
        if (pageSize <= 0f) return 0f
        return ((cv.readOffset - center * pageSize) / pageSize).coerceIn(0f, 1f)
    }

    /** Current reading position as a source offset (+ intra-page scroll fraction). */
    private fun captureScrollPos(fromContinuous: Boolean = continuous): ScrollPos? {
        val doc = documentHandle
        if (doc == 0L || pageCount <= 0) return null
        if (!fromContinuous) {
            return synchronized(lock) {
                if (documentHandle != doc) return null
                val anchor = NativeEpub.pageAnchor(doc, pageIndex)
                if (anchor >= 0) ScrollPos(anchor, 0f) else null
            }
        }
        val cv = continuousView
        val readOff = cv?.readOffset ?: 0f
        if (docContinuous) {
            val src = synchronized(lock) {
                if (documentHandle != doc) -1 else NativeEpub.continuousSourceAtOffset(doc, readOff)
            }
            if (src >= 0) return ScrollPos(src, 0f)
        }
        val center = visibleScrollPageAtCenter()
        val intra = scrollIntraFraction(center)
        return synchronized(lock) {
            if (documentHandle != doc) return null
            val anchor = NativeEpub.pageAnchor(doc, center)
            if (anchor >= 0) ScrollPos(anchor, intra) else null
        }
    }

    /** Intra-page position (0..1) of a source offset within its page's anchor span. */
    private fun intraFractionForOffset(doc: Long, offset: Int, page: Int, total: Int): Float {
        val anchor = NativeEpub.pageAnchor(doc, page)
        val next = if (page < pageCount - 1) NativeEpub.pageAnchor(doc, page + 1) else total
        return if (anchor >= 0 && next > anchor) {
            ((offset - anchor).toFloat() / (next - anchor)).coerceIn(0f, 1f)
        } else {
            0f
        }
    }

    private fun visibleScrollPageAtCenter(): Int {
        if (pageCount <= 0) return scrollCurrentPage
        return continuousView?.centerPageIndex() ?: scrollCurrentPage
    }

    /** First and last valid (non-negative) text page anchors in [doc]. */
    private fun anchorRange(doc: Long): Pair<Int, Int> {
        if (doc == 0L || pageCount <= 0) return -1 to -1
        var first = -1
        var last = -1
        for (p in 0 until pageCount) {
            val a = NativeEpub.pageAnchor(doc, p)
            if (a >= 0) {
                first = a
                break
            }
        }
        for (p in pageCount - 1 downTo 0) {
            val a = NativeEpub.pageAnchor(doc, p)
            if (a >= 0) {
                last = a
                break
            }
        }
        return first to last
    }

    private fun obtainScrollBitmap(w: Int, h: Int): Bitmap {
        synchronized(scrollBitmapPoolLock) {
            while (scrollBitmapPool.isNotEmpty()) {
                val candidate = scrollBitmapPool.removeFirst()
                if (!candidate.isRecycled && candidate.width == w && candidate.height == h) {
                    return candidate
                }
                if (!candidate.isRecycled) candidate.recycle()
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    }

    private fun returnScrollBitmap(bmp: Bitmap?, expectedW: Int, expectedH: Int) {
        if (bmp == null || bmp.isRecycled) return
        synchronized(scrollBitmapPoolLock) {
            if (bmp.width == expectedW && bmp.height == expectedH &&
                expectedW == contentWidth && expectedH == contentHeight &&
                scrollBitmapPool.size < 7
            ) {
                scrollBitmapPool.addLast(bmp)
                return
            }
        }
        bmp.recycle()
    }

    private fun clearScrollBitmapPool() {
        synchronized(scrollBitmapPoolLock) {
            while (scrollBitmapPool.isNotEmpty()) {
                val bmp = scrollBitmapPool.removeFirst()
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    private fun updateScrollWindow(center: Int) {
        val cv = continuousView ?: return
        if (pageCount <= 0) return
        val visRange = cv.visibleTileRange()
        val first = minOf(center - 2, if (visRange.isEmpty()) center else visRange.first - 1).coerceAtLeast(0)
        val last = maxOf(center + 2, if (visRange.isEmpty()) center else visRange.last + 1).coerceAtMost(pageCount - 1)
        val cw = contentWidth
        val ch = contentHeight
        for (p in cv.loadedTileKeys()) {
            if (p !in first..last) {
                val detached = cv.detachTileBitmap(p)
                if (detached != null) {
                    // Delay pooling briefly so RenderThread finishes any in-flight frame.
                    cv.postDelayed({ returnScrollBitmap(detached, cw, ch) }, 32L)
                }
            }
        }
        // Prioritize center/visible tiles first, then immediate neighbors outward.
        loadScrollPage(center)
        for (offset in 1..2) {
            if (center + offset <= last) loadScrollPage(center + offset)
            if (center - offset >= first) loadScrollPage(center - offset)
        }
        for (t in first..last) {
            loadScrollPage(t)
        }
    }

    private fun loadScrollPage(page: Int) {
        val cv = continuousView ?: return
        if (cv.hasTileBitmap(page) || !scrollLoading.add(page)) return
        val doc = documentHandle
        if (doc == 0L) {
            scrollLoading.remove(page)
            return
        }
        val cw = contentWidth
        val ch = contentHeight
        runOnWorker {
            if (!continuous || documentHandle != doc || kotlin.math.abs(page - scrollCurrentPage) > 3) {
                mainHandler.post { scrollLoading.remove(page) }
                return@runOnWorker
            }
            val bitmap = try {
                synchronized(lock) {
                    if (documentHandle != doc ||
                        !continuous ||
                        kotlin.math.abs(page - scrollCurrentPage) > 3
                    ) {
                        null
                    } else {
                        renderScrollBitmap(page, cw, ch)
                    }
                }
            } catch (_: Exception) {
                null
            }
            val root = container
            if (root == null) {
                mainHandler.post { scrollLoading.remove(page) }
                returnScrollBitmap(bitmap, cw, ch)
                return@runOnWorker
            }
            root.post {
                scrollLoading.remove(page)
                if (!continuous || documentHandle != doc || page !in 0 until pageCount) {
                    returnScrollBitmap(bitmap, cw, ch)
                    return@post
                }
                if (kotlin.math.abs(page - scrollCurrentPage) > 3) {
                    returnScrollBitmap(bitmap, cw, ch)
                    updateScrollWindow(scrollCurrentPage)
                    return@post
                }
                if (bitmap != null) installScrollPage(page, bitmap, cw, ch)
            }
        }
    }

    // Shared direct render buffer: sized to the content area, reused for
    // every page (paginated + scroll). Only touched under `lock`.
    private var renderBuffer: java.nio.ByteBuffer? = null

    private fun renderBufferFor(bytes: Int): java.nio.ByteBuffer {
        val existing = renderBuffer
        if (existing != null && existing.capacity() >= bytes) {
            existing.clear()
            return existing
        }
        return java.nio.ByteBuffer.allocateDirect(bytes).also { renderBuffer = it }
    }

    private fun renderScrollBitmap(pageIndex: Int, cw: Int, ch: Int): Bitmap? {
        val handle = documentHandle
        if (handle == 0L || cw <= 0 || ch <= 0) return null
        val bytes = cw * ch * 4
        val buf = renderBufferFor(bytes)
        val written = try {
            NativeEpub.renderPageInto(handle, pageIndex, buf)
        } catch (_: Exception) {
            return null
        }
        if (written != bytes) return null
        buf.position(0)
        val bmp = obtainScrollBitmap(cw, ch)
        bmp.copyPixelsFromBuffer(buf)
        return bmp
    }

    private fun installScrollPage(
        page: Int,
        bitmap: Bitmap,
        cw: Int,
        ch: Int,
    ) {
        val cv = continuousView
        if (cv == null || cv.hasTileBitmap(page)) {
            returnScrollBitmap(bitmap, cw, ch)
            return
        }
        val displaced = cv.setTileBitmap(page, bitmap)
        if (displaced != null) {
            cv.postDelayed({ returnScrollBitmap(displaced, cw, ch) }, 32L)
        }
    }

    private fun handleContinuousTap(vx: Float, vy: Float, sx: Float, sy: Float) {
        // Lookup first (see handleTap): image/link, then a strict-hit
        // character tap anywhere — edge/top zones and an open popup never
        // swallow a lookup. Zones/chrome only handle empty-space taps.
        if (documentHandle != 0L && docContinuous) {
            val json = NativeEpub.imageAt(documentHandle, -1, sx, sy)
            if (json.isNotEmpty() && json != "{}") {
                val res = JSONObject(json).optString("resource", "")
                if (res.isNotEmpty()) {
                    if (popupActive) onDismissPopupRequested()
                    openImageViewer(res)
                    return
                }
            }
            val link = NativeEpub.linkAt(documentHandle, -1, sx, sy)
            if (link.isNotEmpty()) {
                if (popupActive) onDismissPopupRequested()
                onInternalLinkClicked(link)
                return
            }
        }
        // HUD open + center tap closes the HUD (see handleTap).
        if (hudVisible) {
            val zoneY = tapTopZonePx()
            val zoneX = (viewportWidth * tapZonePercent / 100f).coerceAtLeast(1f)
            if (vx >= zoneX && vx <= viewportWidth - zoneX &&
                vy >= zoneY && vy <= viewportHeight - zoneY
            ) {
                onTap()
                return
            }
        }
        if (tryContinuousTapLookup(sx, sy)) return
        if (popupActive) {
            onDismissPopupRequested()
            return
        }
        handleScrollZoneTap(vx, vy)
    }

    private fun handleScrollZoneTap(vx: Float, vy: Float) {
        if (container == null) return
        val zoneY = tapTopZonePx()
        val zoneX = (viewportWidth * tapZonePercent / 100f).coerceAtLeast(1f)
        val allowEdges = settings.tapHudZone == chimahon.novel.data.NovelTapHudZone.EDGES ||
            settings.tapHudZone == chimahon.novel.data.NovelTapHudZone.BOTH
        val allowCenter = settings.tapHudZone == chimahon.novel.data.NovelTapHudZone.CENTER ||
            settings.tapHudZone == chimahon.novel.data.NovelTapHudZone.BOTH
        if (allowEdges && (vy < zoneY || vy > viewportHeight - zoneY)) {
            if (vy < zoneY) onTapTop() else onTapBottom()
            return
        }
        val forwardStep = if (settings.invertTapZones) -1 else 1
        val backwardStep = -forwardStep
        if (vertical) {
            val rtl = cachedVerticalRtl
            val forwardEdge = if (rtl) vx < zoneX else vx > viewportWidth - zoneX
            val backwardEdge = if (rtl) vx > viewportWidth - zoneX else vx < zoneX
            when {
                forwardEdge -> scrollByPage(forwardStep)
                backwardEdge -> scrollByPage(backwardStep)
                allowCenter -> onTapTop()
                else -> onTap()
            }
        } else {
            val rtl = cachedHorizontalRtl
            val forwardEdge = if (rtl) vx < zoneX else vx > viewportWidth - zoneX
            val backwardEdge = if (rtl) vx > viewportWidth - zoneX else vx < zoneX
            when {
                forwardEdge -> scrollByPage(forwardStep)
                backwardEdge -> scrollByPage(backwardStep)
                allowCenter -> onTapTop()
                else -> onTap()
            }
        }
    }

    private fun scrollToReadOffset(readOffset: Float) {
        val cv = continuousView ?: return
        if (pageCount <= 0) return
        pinnedRestorePos = null
        suppressPageTurned = true
        cv.setReadOffsetImmediate(readOffset, notify = false)
        suppressPageTurned = false
        val center = cv.centerPageIndex()
        scrollCurrentPage = center
        pageIndex = center
        updateScrollWindow(center)
        lastReportedProgress = -1.0
        reportScrollProgress(force = true)
    }

    private fun scrollByPageTo(target: Int, intraFraction: Float = 0f) {
        if (pageCount <= 0) return
        val pageSize = if (vertical) contentWidth.toFloat() else contentHeight.toFloat()
        val t = target.coerceIn(0, pageCount - 1)
        scrollToReadOffset(t * pageSize + intraFraction * pageSize)
    }

    private fun scrollByPage(delta: Int) {
        val cv = continuousView ?: return
        if (pageCount <= 0) return
        pinnedRestorePos = null
        if (delta > 0 && cv.readOffset >= cv.maxScroll - 2f) {
            if (selBegin >= 0) clearSelection()
            onNextChapter()
            return
        }
        if (delta < 0 && cv.readOffset <= 2f) {
            if (selBegin >= 0) clearSelection()
            onPreviousChapter()
            return
        }
        val pageSize = if (vertical) contentWidth.toFloat() else contentHeight.toFloat()
        val targetOffset = (cv.readOffset + delta * pageSize).coerceIn(0f, cv.maxScroll)
        val token = ++suppressToken
        suppressPageTurned = true
        cv.smoothScrollToOffset(targetOffset)
        val targetPage = ((targetOffset + pageSize * 0.5f) / pageSize).toInt().coerceIn(0, pageCount - 1)
        scrollCurrentPage = targetPage
        pageIndex = targetPage
        updateScrollWindow(targetPage)
        onPageTurned()
        reportScrollProgress(force = true)
        cv.postDelayed({ if (suppressToken == token) suppressPageTurned = false }, 400)
    }

    private var lastReportedProgress = -1.0

    private fun computeScrollProgress(): Double {
        if (pageCount <= 0) return 0.0
        val cv = continuousView
        if (cv != null && cv.maxScroll <= 0f) return 0.0
        if (cv != null && cv.readOffset >= cv.maxScroll - 1f) return 1.0
        val current = scrollCurrentPage.coerceIn(0, pageCount - 1)
        val anchors = cachedPageAnchors
        val firstAnchor = cachedFirstAnchor
        val lastAnchor = cachedLastAnchor
        val totalSpan = lastAnchor - firstAnchor
        val anchor = if (current in anchors.indices) anchors[current] else -1
        return if (anchor >= 0 && firstAnchor >= 0 && totalSpan > 0) {
            val nextAnchor = if (current + 1 in anchors.indices && anchors[current + 1] >= 0) {
                anchors[current + 1]
            } else {
                lastAnchor
            }
            val span = if (nextAnchor > anchor) (nextAnchor - anchor).toDouble() else 0.0
            val intra = scrollIntraFraction(current).toDouble()
            (((anchor - firstAnchor) + intra * span) / totalSpan).coerceIn(0.0, 1.0)
        } else if (cv != null && cv.maxScroll > 0f) {
            (cv.readOffset / cv.maxScroll).toDouble().coerceIn(0.0, 1.0)
        } else if (pageCount == 1) {
            0.0
        } else {
            current.toDouble() / (pageCount - 1)
        }
    }

    private fun reportScrollProgress(force: Boolean = false) {
        if (pageCount <= 0 || documentHandle == 0L) return
        val now = android.os.SystemClock.uptimeMillis()
        if (!force && now - lastProgressPublishMs < 250L) {
            if (pendingProgressRunnable == null) {
                val r = Runnable {
                    pendingProgressRunnable = null
                    reportScrollProgress(force = true)
                }
                pendingProgressRunnable = r
                mainHandler.postDelayed(r, 250L)
            }
            return
        }
        pendingProgressRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingProgressRunnable = null
        val p = computeScrollProgress()
        if (p == lastReportedProgress) return
        if (!force && kotlin.math.abs(p - lastReportedProgress) < 0.0005) return
        lastProgressPublishMs = now
        lastReportedProgress = p
        val publishedIndex = scrollCurrentPage
        val publishedCount = pageCount
        bridge?.updatePageInfo(publishedIndex, publishedCount)
        onProgressChanged(p)
    }

    fun seekToPage(index: Int) {
        val root = container ?: page ?: return
        root.post {
            if (documentHandle == 0L || pageCount <= 0) return@post
            pinnedRestorePos = null
            val target = index.coerceIn(0, pageCount - 1)
            pageIndex = target
            bridge?.updatePageInfo(target, pageCount)
            if (continuous) {
                val cv = continuousView
                val pageSize = if (vertical) contentWidth.toFloat() else contentHeight.toFloat()
                val targetOff = if (cv != null && target >= pageCount - 1) cv.maxScroll else target * pageSize
                scrollToReadOffset(targetOff)
            } else {
                showPage(target, animate = false)
                reportProgress()
            }
        }
    }

    private fun jumpToFragment(id: String) {
        // Callers run on the layout IO thread; View scrolling/visibility must
        // happen on the main thread (scrollTo off-main silently no-ops).
        val root = container ?: page ?: return
        root.post {
            if (documentHandle == 0L) return@post
            pinnedRestorePos = null
            val (p, contOff) = synchronized(lock) {
                if (documentHandle == 0L) {
                    -1 to -1f
                } else {
                    val pg = NativeEpub.pageForId(documentHandle, id)
                    val off = if (continuous && docContinuous) {
                        NativeEpub.continuousOffsetForId(documentHandle, id)
                    } else {
                        -1f
                    }
                    pg to off
                }
            }
            android.util.Log.d(
                "NativeReader",
                "jumpToFragment id=$id page=$p contOff=$contOff pageCount=$pageCount spine=$loadedSpine continuous=$continuous",
            )
            if (continuous && contOff >= 0f) {
                scrollToReadOffset(contOff)
            } else if (p in 0 until pageCount) {
                pageIndex = p
                if (continuous) {
                    scrollByPageTo(p)
                } else {
                    showPage(p, animate = false)
                    reportProgress()
                }
            }
        }
    }

    fun paginate(forward: Boolean) {
        // Called from the bridge drain (main). Rendering is IO work; hop via
        // the view queue (same thread the gesture handlers run on), then do
        // the render there â€” page turns are user-paced, so main-thread
        // render of one page (~10-30ms) is acceptable and keeps ordering.
        (container ?: page)?.post { if (forward) turnForward() else turnBackward() }
    }

    private fun turnForward() {
        pinnedRestorePos = null
        if (selBegin >= 0) clearSelection()
        if (continuous) {
            scrollByPage(1)
            return
        }
        if (pageCount == 0) return
        if (pageIndex < pageCount - 1) {
            showPage(pageIndex + 1, animate = true, forward = true)
            onPageTurned()
            reportProgress()
        } else {
            if (continuous) {
                if (onNextChapter()) { /* loader swaps url; update() reloads */ }
            } else {
                onNextChapter()
            }
        }
    }

    private fun turnBackward() {
        pinnedRestorePos = null
        if (selBegin >= 0) clearSelection()
        if (continuous) {
            scrollByPage(-1)
            return
        }
        if (pageCount == 0) return
        if (pageIndex > 0) {
            showPage(pageIndex - 1, animate = true, forward = false)
            onPageTurned()
            reportProgress()
        } else {
            if (continuous) {
                if (onPreviousChapter()) { /* reload via update */ }
            } else {
                onPreviousChapter()
            }
        }
    }

    /**
     * Progress as a source-offset fraction, like the WebView's
     * calculateProgress(): the fraction is computed from the chapter's
     * text offsets, so it stays stable across font-size/margin relayouts
     * and matches CONTINUE reading positions from the other engine.
     * Falls back to page fraction when anchors are unavailable.
     */
    private fun reportProgress() {
        if (pageCount <= 0 || documentHandle == 0L) return
        val p = synchronized(lock) {
            val doc = documentHandle
            if (doc == 0L || pageCount <= 0) return
            val anchor = NativeEpub.pageAnchor(doc, pageIndex)
            val (firstAnchor, lastAnchor) = anchorRange(doc)
            val totalSpan = lastAnchor - firstAnchor
            if (anchor >= 0 && firstAnchor >= 0 && totalSpan > 0) {
                ((anchor - firstAnchor).toDouble() / totalSpan).coerceIn(0.0, 1.0)
            } else if (pageCount == 1) {
                0.0
            } else {
                pageIndex.toDouble() / (pageCount - 1)
            }
        }
        if (p == lastReportedProgress) return
        lastReportedProgress = p
        val publishedIndex = pageIndex
        val publishedCount = pageCount
        (container ?: page)?.post { bridge?.updatePageInfo(publishedIndex, publishedCount) }
        onProgressChanged(p)
    }

    // Monotonic token: only the latest paged render request may install.
    // Rapid turns/flings queue renders on the worker; stale results die.
    @Volatile private var pagedRenderToken = 0L

    // Latest layout wins install.
    private val layoutToken = java.util.concurrent.atomic.AtomicLong(0L)
    private var reusableOut: Bitmap? = null
    private var reusableContent: Bitmap? = null

    private fun showPage(index: Int, animate: Boolean, forward: Boolean = true) {
        // Own the index here: every paged entry point (tap zones, fling via
        // paginate(), TOC jumps) funnels through showPage, but turnForward/
        // turnBackward only pass pageIndex +/- 1 without storing it. Without
        // this the next tap re-renders the same page forever (forward stuck
        // on page 1, e.g. the TOC page right after a cover illustration).
        val target = index.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        queuePagedRender(target, animate, forward, attempt = 0)
    }

    private fun queuePagedRender(target: Int, animate: Boolean, forward: Boolean, attempt: Int) {
        val view = page ?: return
        val doc = documentHandle
        if (doc == 0L) return
        val page1 = target.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        pageIndex = page1
        val token = ++pagedRenderToken
        // Snapshot sizes with the doc: a relayout landing between queue and
        // render must not change the expected buffer size under this render.
        val cw = contentWidth
        val ch = contentHeight
        val vw = viewportWidth
        val vh = viewportHeight
        val mx = marginX
        val my = marginY
        runOnWorker {
            val bitmap = try {
                synchronized(lock) {
                    if (documentHandle != doc || token != pagedRenderToken) {
                        null
                    } else {
                        renderBitmap(doc, page1, cw, ch, vw, vh, mx, my).also {
                        }
                    }
                }
            } catch (e: Exception) {
                null
            }
            if (bitmap == null) {
                // Still the latest request but the render failed (e.g. the
                // doc was swapped mid-queue): retry against current state
                // instead of leaving a blank page.
                if (attempt < 2 && token == pagedRenderToken) {
                    view.post {
                        if (token == pagedRenderToken) queuePagedRender(page1, animate, forward, attempt + 1)
                    }
                }
                return@runOnWorker
            }
            view.post {
                if (token != pagedRenderToken || documentHandle != doc) {
                    // Superseded by a newer turn: hand the buffer back.
                    synchronized(lock) { parkReusableBitmaps(bitmap) }
                    return@post
                }
                val old = currentBitmap
                currentBitmap = bitmap
                view.setBitmap(bitmap, animate, forward)
                if (old !== bitmap) {
                    synchronized(lock) { parkReusableBitmaps(old) }
                }
                // Re-pin selection/highlight rects for the new page.
                refreshSelectionRects()
                refreshHighlightVisuals()
            }
        }
    }

    /** Keep the just-retired page buffer for the next render instead of recycling. */
    private fun parkReusableBitmaps(bitmap: Bitmap?) {
        if (bitmap == null || bitmap.isRecycled) return
        if (bitmap === reusableOut || bitmap === reusableContent) return
        // Never park a bitmap the page view may still be animating/drawing:
        // it stays referenced as previousBitmap for ~160ms after install.
        if (page?.isBitmapInUse(bitmap) == true) {
            bitmap.recycle()
            return
        }
        reusableOut?.let { if (!it.isRecycled && it !== bitmap) it.recycle() }
        reusableOut = bitmap
    }

    private fun renderBitmap(
        handle: Long, page: Int, cw: Int, ch: Int, vw: Int, vh: Int, mx: Int, my: Int,
    ): Bitmap? {
        val bytes = cw * ch * 4
        val buf = renderBufferFor(bytes)
        val written = try {
            NativeEpub.renderPageInto(handle, page, buf)
        } catch (_: Exception) {
            return null
        }
        if (written != bytes) return null
        buf.position(0)
        // Fresh content bitmap per render: the parked output buffer may
        // still be referenced by the page view's animation, and overwriting
        // a recycled/reused content buffer corrupted rows on device.
        val content = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        content.copyPixelsFromBuffer(buf)
        // Zero-copy fast path only when content matches the full viewport size
        // (no centering offset in NativePageView.onDraw, keeping selection/tap/
        // popup coordinates aligned with marginX/marginY = 0).
        if (mx == 0 && my == 0 && cw == vw && ch == vh) return content
        val out = reusableOut?.takeIf {
            !it.isRecycled && it.width == vw && it.height == vh
        } ?: Bitmap.createBitmap(vw, vh, Bitmap.Config.ARGB_8888)
        out.eraseColor(settings.backgroundColor)
        Canvas(out).drawBitmap(content, mx.toFloat(), my.toFloat(), null)
        content.recycle()
        return out
    }

    // â”€â”€ Tap / swipe â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

    private fun cachedZipImageFile(resource: String): File? {
        val vm = viewModel ?: return null
        val bookKey = vm.document.zipPath.ifBlank { vm.rootUrl.absolutePath }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$bookKey|$resource".toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it) }
        val cleanName = resource.substringBefore('?').substringBefore('#')
        val ext = cleanName.substringAfterLast('.', "").lowercase()
            .takeIf { it.length in 1..6 && it.all { ch -> ch.isLetterOrDigit() } }
            ?: "bin"
        return File(File(appContext.cacheDir, "native_epub_images"), "${digest}.$ext")
    }

    /**
     * Resolves an EPUB resource path to a loadable URI for [NovelImageViewer].
     * Extracted/virtual books resolve directly on disk; ZIP-backed EPUBs read
     * the image bytes on a worker thread into a cache file preserving extension.
     */
    private fun openImageViewer(resource: String) {
        if (resource.startsWith("file:") || resource.startsWith("content://") ||
            resource.startsWith("http://") || resource.startsWith("https://") ||
            resource.startsWith("data:")
        ) {
            onImageTapped(resource)
            return
        }
        val vm = viewModel
        if (vm != null) {
            val base = vm.document.extractedDir ?: vm.rootUrl
            val onDisk = File(base, resource)
            if (onDisk.isFile) {
                onImageTapped(android.net.Uri.fromFile(onDisk).toString())
                return
            }
        }
        val cached = cachedZipImageFile(resource)
        if (cached != null && cached.isFile && cached.length() > 0L) {
            onImageTapped(android.net.Uri.fromFile(cached).toString())
            return
        }
        val handle = bookHandle
        if (handle == 0L || cached == null) {
            onImageTapped(resource)
            return
        }
        runOnWorker {
            val uri = try {
                val bytes = synchronized(lock) {
                    if (bookHandle != handle) null else NativeEpub.readResource(handle, resource)
                }
                if (bytes != null && bytes.isNotEmpty()) {
                    cached.parentFile?.mkdirs()
                    val tmp = File(cached.parentFile, "${cached.name}.tmp")
                    try {
                        tmp.writeBytes(bytes)
                        if (!tmp.renameTo(cached)) {
                            cached.writeBytes(bytes)
                        }
                    } finally {
                        tmp.delete()
                    }
                    android.net.Uri.fromFile(cached).toString()
                } else {
                    resource
                }
            } catch (_: Exception) {
                resource
            }
            mainHandler.post {
                if (bookHandle == handle) onImageTapped(uri)
            }
        }
    }

    private fun handleTap(x: Float, y: Float) {
        // Lookup before tap zones.
        // Image tap wins over tap zones: open the illustration (zoom + OCR),
        // the same path the WebView reader uses through NovelImageViewer.
        if (documentHandle != 0L) {
            val json = NativeEpub.imageAt(documentHandle, pageIndex, x - marginX, y - marginY)
            if (json.isNotEmpty() && json != "{}") {
                val res = JSONObject(json).optString("resource", "")
                if (res.isNotEmpty()) {
                    if (popupActive) onDismissPopupRequested()
                    openImageViewer(res)
                    return
                }
            }
            val link = NativeEpub.linkAt(documentHandle, pageIndex, x - marginX, y - marginY)
            if (link.isNotEmpty()) {
                if (popupActive) onDismissPopupRequested()
                onInternalLinkClicked(link)
                return
            }
        }
        // With the HUD open, a center tap dismisses it (even on text);
        // edge/top/bottom taps keep lookup priority as before.
        if (hudVisible) {
            val v = page
            if (v != null) {
                val zoneX = (v.width * tapZonePercent / 100f).coerceAtLeast(1f)
                val zoneY = tapTopZonePx()
                if (x >= zoneX && x <= v.width - zoneX && y >= zoneY && y <= v.height - zoneY) {
                    onTap()
                    return
                }
            }
        }
        if (tryTapLookup(x, y)) return
        if (popupActive) {
            onDismissPopupRequested()
            return
        }
        val view = page ?: return
        val zoneX = (view.width * tapZonePercent / 100f).coerceAtLeast(1f)
        val zoneY = tapTopZonePx()
        val allowEdges = settings.tapHudZone == chimahon.novel.data.NovelTapHudZone.EDGES ||
            settings.tapHudZone == chimahon.novel.data.NovelTapHudZone.BOTH
        val allowCenter = settings.tapHudZone == chimahon.novel.data.NovelTapHudZone.CENTER ||
            settings.tapHudZone == chimahon.novel.data.NovelTapHudZone.BOTH
        val doForward = { if (settings.invertTapZones) turnBackward() else turnForward() }
        val doBackward = { if (settings.invertTapZones) turnForward() else turnBackward() }
        // Check full-width top/bottom strips before side page-turn zones so
        // Top/Bottom and Both behave identically in paged and continuous modes
        // and match NovelTapZonesOverlay pixel-for-pixel.
        if (allowEdges && (y < zoneY || y > view.height - zoneY)) {
            if (y < zoneY) onTapTop() else onTapBottom()
            return
        }
        when {
            vertical -> {
                if (x < zoneX) doForward()
                else if (x > view.width - zoneX) doBackward()
                else if (allowCenter) onTapTop()
                else onTap()
            }
            else -> {
                if (x > view.width - zoneX) doForward()
                else if (x < zoneX) doBackward()
                else if (allowCenter) onTapTop()
                else onTap()
            }
        }
    }

    /** Tap lookup: forward phrase, strict hit. */
    // Only defer dictionary taps on rendered text. Use the first glyph's source offset:
    // wordAt returns the rest of the sentence, which may contain several subtitle lines.
    private fun wordActionAt(page: Int, x: Float, y: Float): (() -> Unit)? {
        val audio = wordPlayback ?: return null
        val layout = installedLayout
        val hit = synchronized(lock) {
            if (documentHandle == 0L) return null
            NativeEpub.wordAt(documentHandle, page, x, y, 1)
        }
        if (hit == -1L) return null
        val start = (hit shr 32).toInt()
        val source = audio.lines
        return {
            wordSeek?.cancel()
            wordSeek = scope.launch {
                fun valid() = audio === wordPlayback && audio.lines === source && installedLayout == layout &&
                    hasLayout(viewModel?.index ?: -1)
                if (!valid()) return@launch
                clearSelection()
                onDismissPopupRequested()
                val chapter = chapterForListening() ?: return@launch
                val cues = audio.cues
                val active = audio.activeIndex
                val match = withContext(Dispatchers.Default) {
                    chapter.find(cues, active, start..start, ahead = false, tapped = true)
                }
                if (!valid()) return@launch
                if (match == null) {
                    appContext.toast(MR.strings.listening_no_word_match)
                    return@launch
                }
                audioCursor = match
                audio.playFromWord(match.line)
            }
        }
    }

    private fun tryTapLookup(x: Float, y: Float): Boolean {
        if (documentHandle == 0L) return false
        val mode = if (scanWholeWord) 2 else 1
        val packed = NativeEpub.wordAt(documentHandle, pageIndex, x - marginX, y - marginY, mode)
        if (packed == -1L) return false
        val b = (packed shr 32).toInt()
        val e = packed.toInt()
        if (!selectionShowHandles && selBegin >= 0 && b >= selBegin && b < selEnd) {
            clearSelection()
            onDismissPopupRequested()
            return true
        }
        selectionGeneration++
        onSelectionCleared()
        selBegin = b; selEnd = e
        anchorBegin = b; anchorEnd = e
        selectionShowHandles = false
        // Highlight appears at final bounds.
        page?.setSelection(emptyList(), null)
        page?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        selectionEnd(fromLookup = true)
        return true
    }

    private fun tryContinuousTapLookup(sx: Float, sy: Float): Boolean {
        if (documentHandle == 0L || !docContinuous) return false
        val mode = if (scanWholeWord) 2 else 1
        val packed = NativeEpub.wordAt(documentHandle, -1, sx, sy, mode)
        if (packed == -1L) return false
        val b = (packed shr 32).toInt()
        val e = packed.toInt()
        if (!selectionShowHandles && selBegin >= 0 && b >= selBegin && b < selEnd) {
            clearSelection()
            onDismissPopupRequested()
            return true
        }
        selectionGeneration++
        onSelectionCleared()
        selBegin = b; selEnd = e
        anchorBegin = b; anchorEnd = e
        selectionShowHandles = false
        // Delayed highlight until final bounds (see tryTapLookup).
        continuousView?.clearSelectionVisuals()
        continuousView?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        selectionEndContinuous(fromLookup = true)
        return true
    }

    // ── Selection ────────────────────────────────────────────────────────
    // Paginated selection works in page-bitmap coordinates (margin added).
    // Continuous selection works in chapter-wide strip coordinates (page = -1
    // in JNI) so drags, handles, lookups, and highlights cross tile seams
    // seamlessly.

    private fun selectionStartContinuous(sx: Float, sy: Float): Boolean {
        if (documentHandle == 0L || !docContinuous) return false
        val packed = NativeEpub.wordAt(documentHandle, -1, sx, sy, 0)
        if (packed == -1L) return false
        if (popupActive) onDismissPopupRequested()
        selectionGeneration++
        onSelectionCleared()
        selBegin = (packed shr 32).toInt()
        selEnd = packed.toInt()
        anchorBegin = selBegin; anchorEnd = selEnd
        lastDraggedHandle = -1
        selectionShowHandles = true
        refreshScrollSelectionVisuals()
        return true
    }

    private fun selectionExtendContinuous(sx: Float, sy: Float) {
        if (documentHandle == 0L || !docContinuous || selBegin < 0) return
        val caret = NativeEpub.caretAt(documentHandle, -1, sx, sy)
        if (caret < 0) return
        val prevBegin = selBegin
        val prevEnd = selEnd
        if (anchorBegin < 0 || anchorEnd < anchorBegin) {
            anchorBegin = selBegin; anchorEnd = selEnd
        }
        if (caret >= anchorEnd) {
            selBegin = anchorBegin; selEnd = caret
            lastDraggedHandle = 1
        } else if (caret <= anchorBegin) {
            selEnd = anchorEnd; selBegin = caret
            lastDraggedHandle = 0
        } else {
            selBegin = anchorBegin; selEnd = anchorEnd
        }
        onSelectionCleared()
        if (selBegin != prevBegin || selEnd != prevEnd) {
            continuousView?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        }
        refreshScrollSelectionVisuals()
    }

    private fun selectionHandleContinuous(handle: Int, sx: Float, sy: Float): Int {
        if (documentHandle == 0L || !docContinuous || selBegin < 0) return handle
        val caret = NativeEpub.caretAt(documentHandle, -1, sx, sy)
        if (caret < 0) return handle
        val prevBegin = selBegin
        val prevEnd = selEnd
        var active = handle
        if (handle == 0) {
            if (caret < selEnd) {
                selBegin = caret
            } else if (caret > selEnd) {
                selBegin = selEnd
                selEnd = caret
                active = 1
            }
        } else {
            if (caret > selBegin) {
                selEnd = caret
            } else if (caret < selBegin) {
                selEnd = selBegin
                selBegin = caret
                active = 0
            }
        }
        onSelectionCleared()
        lastDraggedHandle = active
        if (selBegin != prevBegin || selEnd != prevEnd) {
            continuousView?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        }
        anchorBegin = selBegin; anchorEnd = selEnd
        refreshScrollSelectionVisuals()
        return active
    }

    // Long-press: no lookup.
    private fun selectionEndContinuous(fromLookup: Boolean) {
        if (!docContinuous || selBegin < 0 || selEnd <= selBegin) return
        val cv = continuousView ?: return
        val doc = documentHandle
        if (doc == 0L) return
        val begin = selBegin
        val end = selEnd
        val gen = selectionGeneration
        val draggedHandle = lastDraggedHandle
        runOnWorker {
            val (payload, endpoints) = try {
                synchronized(lock) {
                    if (documentHandle != doc) {
                        "" to FloatArray(0)
                    } else {
                        val p = NativeEpub.selectionLookup(doc, -1, begin, end)
                        val ep = if (fromLookup) FloatArray(0) else NativeEpub.selectionEndpoints(doc, -1, begin, end)
                        p to ep
                    }
                }
            } catch (_: Exception) {
                "" to FloatArray(0)
            }
            val obj = try {
                JSONObject(payload)
            } catch (_: Exception) {
                null
            }
            val word = obj?.optString("word", "") ?: ""
            val sentence = obj?.optString("sentence", "") ?: ""
            val rects = ArrayList<FloatArray>()
            obj?.optJSONArray("rects")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val inner = arr.optJSONArray(i) ?: continue
                    if (inner.length() < 4) continue
                    rects += floatArrayOf(
                        inner.optDouble(0).toFloat(),
                        inner.optDouble(1).toFloat(),
                        inner.optDouble(2).toFloat(),
                        inner.optDouble(3).toFloat(),
                    )
                }
            }
            cv.post {
                if (selectionGeneration != gen || selBegin != begin || selEnd != end) return@post
                onSentenceReady(sentence)
                val vw = cv.width.toFloat()
                val vh = cv.height.toFloat()
                if (fromLookup) {
                    val loc = IntArray(2)
                    cv.getLocationOnScreen(loc)
                    // In vertical-rl, selection_rects sorts ascending x (end first),
                    // so the reading-start band is lastOrNull(); otherwise firstOrNull().
                    val anchor = if (vertical && cachedVerticalRtl) rects.lastOrNull() else rects.firstOrNull()
                    val x = loc[0] + (anchor?.let { cv.stripToViewX(it[0]) } ?: 0f)
                    val y = loc[1] + (anchor?.let { cv.stripToViewY(it[1]) } ?: 0f)
                    val w = anchor?.getOrElse(2) { 0f } ?: 0f
                    val h = anchor?.getOrElse(3) { 0f } ?: 0f
                    onTextSelected(ReaderLookup(word, sentence, obj?.optInt("offset") ?: 0, x, y, w, h, fromReader = true))
                } else if (word.isNotBlank() && vw > 0f && vh > 0f) {
                    val winLoc = IntArray(2)
                    cv.getLocationInWindow(winLoc)
                    fun toViewRect(sx: Float, sy: Float, sw: Float, sh: Float): RectF {
                        val vl = cv.stripToViewX(sx)
                        val vt = cv.stripToViewY(sy)
                        return RectF(vl, vt, vl + sw, vt + sh)
                    }
                    fun isVisible(r: RectF): Boolean =
                        r.right > 0f && r.left < vw && r.bottom > 0f && r.top < vh

                    // Anchor close to the active handle (end handle by default, or
                    // start handle when the user just dragged it). Falls back to
                    // the other visible handle or visible selection bounds if scrolled off.
                    val startRect = if (endpoints.size >= 8) {
                        toViewRect(endpoints[0], endpoints[1], endpoints[2], endpoints[3])
                    } else null
                    val endRect = if (endpoints.size >= 8) {
                        toViewRect(endpoints[4], endpoints[5], endpoints[6], endpoints[7])
                    } else null
                    val preferStart = draggedHandle == 0
                    val chosen: Pair<RectF, Boolean>? = when {
                        preferStart && startRect != null && isVisible(startRect) -> startRect to false
                        endRect != null && isVisible(endRect) -> endRect to true
                        startRect != null && isVisible(startRect) -> startRect to false
                        else -> {
                            var visMinX = Float.POSITIVE_INFINITY
                            var visMinY = Float.POSITIVE_INFINITY
                            var visMaxX = Float.NEGATIVE_INFINITY
                            var visMaxY = Float.NEGATIVE_INFINITY
                            for (r in rects) {
                                val vr = toViewRect(r[0], r[1], r[2], r[3])
                                if (!isVisible(vr)) continue
                                val cl = vr.left.coerceIn(0f, vw)
                                val ct = vr.top.coerceIn(0f, vh)
                                val cr = vr.right.coerceIn(cl, vw)
                                val cb = vr.bottom.coerceIn(ct, vh)
                                if (cl < visMinX) visMinX = cl
                                if (ct < visMinY) visMinY = ct
                                if (cr > visMaxX) visMaxX = cr
                                if (cb > visMaxY) visMaxY = cb
                            }
                            if (visMinX.isFinite() && visMinY.isFinite()) {
                                RectF(visMinX, visMinY, visMaxX, visMaxY) to true
                            } else null
                        }
                    }
                    if (chosen == null) return@post
                    val (anchor, anchorAtEnd) = chosen
                    onSelectionActionsRequested(
                        begin,
                        end,
                        word,
                        winLoc[0] + anchor.left,
                        winLoc[1] + anchor.top,
                        anchor.width().coerceAtLeast(1f),
                        anchor.height().coerceAtLeast(1f),
                        anchorAtEnd,
                    )
                }
            }
        }
    }

    private fun selectionRectsFor(
        page: Int,
        begin: Int,
        end: Int,
        applyMargin: Boolean,
    ): List<FloatArray> {
        if (documentHandle == 0L || begin < 0 || end <= begin) return emptyList()
        if (page >= 0 && page >= pageCount) return emptyList()
        val flat = NativeEpub.selectionRects(documentHandle, page, begin, end)
        val out = ArrayList<FloatArray>(flat.size / 4)
        var i = 0
        while (i + 3 < flat.size) {
            val mx = if (applyMargin) marginX.toFloat() else 0f
            val my = if (applyMargin) marginY.toFloat() else 0f
            out += floatArrayOf(flat[i] + mx, flat[i + 1] + my, flat[i + 2], flat[i + 3])
            i += 4
        }
        return out
    }

    /**
     * Handle anchors from the first/last selected *fragments* (pre-merge),
     * on the inline-start/end edges of those fragments: horizontal — start
     * handle at (first.left, first.bottom), end handle at (last.right,
     * last.bottom); vertical-rl — (first.centerX, first.top) and
     * (last.centerX, last.bottom). Anchoring to merged bands put both
     * handles at the column bottoms in vertical text.
     */
    private fun selectionHandlePoints(
        page: Int,
        begin: Int,
        end: Int,
        applyMargin: Boolean,
    ): Pair<PointF, PointF>? {
        if (documentHandle == 0L || begin < 0 || end <= begin) return null
        if (page >= 0 && page >= pageCount) return null
        val v = NativeEpub.selectionEndpoints(documentHandle, page, begin, end)
        if (v.size < 8) return null
        val mx = if (applyMargin) marginX.toFloat() else 0f
        val my = if (applyMargin) marginY.toFloat() else 0f
        return if (vertical) {
            val start = PointF(v[0] + v[2] * 0.5f + mx, v[1] + my)
            val endP = PointF(v[4] + v[6] * 0.5f + mx, v[5] + v[7] + my)
            start to endP
        } else {
            PointF(v[0] + mx, v[1] + v[3] + my) to PointF(v[4] + v[6] + mx, v[5] + v[7] + my)
        }
    }

    private fun refreshScrollSelectionVisuals() {
        if (!continuous) return
        val cv = continuousView ?: return
        if (!docContinuous || selBegin < 0 || selEnd <= selBegin) {
            cv.clearSelectionVisuals()
            return
        }
        val rects = selectionRectsFor(-1, selBegin, selEnd, applyMargin = false)
            .map { RectF(it[0], it[1], it[0] + it[2], it[1] + it[3]) }
        val handles = if (selectionShowHandles) {
            selectionHandlePoints(-1, selBegin, selEnd, applyMargin = false)
        } else {
            null
        }
        cv.setSelection(rects, handles)
    }

    private fun selectionStart(x: Float, y: Float): Boolean {
        if (documentHandle == 0L) return false
        val packed = NativeEpub.wordAt(documentHandle, pageIndex, x - marginX, y - marginY, 0)
        if (packed == -1L) return false
        if (popupActive) onDismissPopupRequested()
        selectionGeneration++
        onSelectionCleared()
        selBegin = (packed shr 32).toInt()
        selEnd = packed.toInt()
        anchorBegin = selBegin; anchorEnd = selEnd
        lastDraggedHandle = -1
        selectionShowHandles = true
        refreshSelectionRects()
        return true
    }

    private fun selectionExtend(x: Float, y: Float) {
        if (documentHandle == 0L || selBegin < 0) return
        val caret = NativeEpub.caretAt(documentHandle, pageIndex, x - marginX, y - marginY)
        if (caret < 0) return
        val prevBegin = selBegin
        val prevEnd = selEnd
        if (anchorBegin < 0 || anchorEnd < anchorBegin) {
            anchorBegin = selBegin; anchorEnd = selEnd
        }
        if (caret >= anchorEnd) {
            selBegin = anchorBegin; selEnd = caret
            lastDraggedHandle = 1
        } else if (caret <= anchorBegin) {
            selEnd = anchorEnd; selBegin = caret
            lastDraggedHandle = 0
        } else {
            selBegin = anchorBegin; selEnd = anchorEnd
        }
        onSelectionCleared()
        if (selBegin != prevBegin || selEnd != prevEnd) {
            page?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        }
        refreshSelectionRects()
    }

    private fun selectionHandle(handle: Int, x: Float, y: Float): Int {
        if (documentHandle == 0L || selBegin < 0) return handle
        val caret = NativeEpub.caretAt(documentHandle, pageIndex, x - marginX, y - marginY)
        if (caret < 0) return handle
        val prevBegin = selBegin
        val prevEnd = selEnd
        var active = handle
        if (handle == 0) {
            if (caret < selEnd) {
                selBegin = caret
            } else if (caret > selEnd) {
                selBegin = selEnd
                selEnd = caret
                active = 1
            }
        } else {
            if (caret > selBegin) {
                selEnd = caret
            } else if (caret < selBegin) {
                selEnd = selBegin
                selBegin = caret
                active = 0
            }
        }
        onSelectionCleared()
        lastDraggedHandle = active
        if (selBegin != prevBegin || selEnd != prevEnd) {
            page?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        }
        anchorBegin = selBegin; anchorEnd = selEnd
        refreshSelectionRects()
        return active
    }

    // Long-press: no lookup.
    private fun selectionEnd(fromLookup: Boolean) {
        if (selBegin < 0 || selEnd <= selBegin) return
        val view = page ?: return
        val doc = documentHandle
        if (doc == 0L) return
        val begin = selBegin
        val end = selEnd
        val pg = pageIndex
        val gen = selectionGeneration
        // One native pass on the worker (was: textAround x2 + textRange,
        // each re-parsing the whole chapter on the main thread).
        runOnWorker {
            val (payload, endpoints) = try {
                synchronized(lock) {
                    if (documentHandle != doc) {
                        "" to FloatArray(0)
                    } else {
                        val p = NativeEpub.selectionLookup(doc, pg, begin, end)
                        val ep = if (fromLookup) FloatArray(0) else NativeEpub.selectionEndpoints(doc, pg, begin, end)
                        p to ep
                    }
                }
            } catch (_: Exception) {
                "" to FloatArray(0)
            }
            val obj = try {
                JSONObject(payload)
            } catch (_: Exception) {
                null
            }
            val word = obj?.optString("word", "") ?: ""
            val sentence = obj?.optString("sentence", "") ?: ""
            var firstRect: FloatArray? = null
            var lastRect: FloatArray? = null
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            obj?.optJSONArray("rects")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val inner = arr.optJSONArray(i) ?: continue
                    if (inner.length() < 4) continue
                    val rx = inner.optDouble(0).toFloat()
                    val ry = inner.optDouble(1).toFloat()
                    val rw = inner.optDouble(2).toFloat()
                    val rh = inner.optDouble(3).toFloat()
                    if (rx < minX) minX = rx
                    if (ry < minY) minY = ry
                    if (rx + rw > maxX) maxX = rx + rw
                    if (ry + rh > maxY) maxY = ry + rh
                    if (firstRect == null) {
                        firstRect = floatArrayOf(rx, ry, rw, rh)
                    }
                    lastRect = floatArrayOf(rx, ry, rw, rh)
                }
            }
            val draggedHandle = lastDraggedHandle
            view.post {
                if (selectionGeneration != gen || selBegin != begin || selEnd != end) return@post
                onSentenceReady(sentence)
                val loc = IntArray(2)
                view.getLocationOnScreen(loc)
                if (fromLookup) {
                    val anchor = if (vertical && cachedVerticalRtl) lastRect else firstRect
                    val ax = loc[0] + (anchor?.getOrElse(0) { 0f } ?: 0f) + marginX
                    val ay = loc[1] + (anchor?.getOrElse(1) { 0f } ?: 0f) + marginY
                    val aw = anchor?.getOrElse(2) { 0f } ?: 0f
                    val ah = anchor?.getOrElse(3) { 0f } ?: 0f
                    onTextSelected(ReaderLookup(word, sentence, obj?.optInt("offset") ?: 0, ax, ay, aw, ah, fromReader = true))
                } else if (word.isNotBlank()) {
                    val winLoc = IntArray(2)
                    view.getLocationInWindow(winLoc)
                    val anchorAtEnd = draggedHandle != 0
                    val bx: Float
                    val by: Float
                    val bw: Float
                    val bh: Float
                    if (endpoints.size >= 8) {
                        val off = if (anchorAtEnd) 4 else 0
                        bx = winLoc[0] + endpoints[off] + marginX
                        by = winLoc[1] + endpoints[off + 1] + marginY
                        bw = endpoints[off + 2].coerceAtLeast(1f)
                        bh = endpoints[off + 3].coerceAtLeast(1f)
                    } else {
                        bx = if (minX.isFinite()) winLoc[0] + minX + marginX else winLoc[0] + (lastRect?.getOrElse(0) { 0f } ?: 0f) + marginX
                        by = if (minY.isFinite()) winLoc[1] + minY + marginY else winLoc[1] + (lastRect?.getOrElse(1) { 0f } ?: 0f) + marginY
                        bw = if (minX.isFinite() && maxX.isFinite()) (maxX - minX).coerceAtLeast(1f) else (lastRect?.getOrElse(2) { 1f } ?: 1f)
                        bh = if (minY.isFinite() && maxY.isFinite()) (maxY - minY).coerceAtLeast(1f) else (lastRect?.getOrElse(3) { 1f } ?: 1f)
                    }
                    onSelectionActionsRequested(begin, end, word, bx, by, bw, bh, anchorAtEnd)
                }
            }
        }
    }

    var installedLayout by androidx.compose.runtime.mutableLongStateOf(0L)
        private set
    private var listeningLayout = -1L
    private var listeningChapter: ListeningChapter? = null
    private var listeningSpine = -1
    private var audioCursor: ListeningChapter.Match? = null
    var hasListeningHighlight by mutableStateOf(false)
        private set

    fun hasLayout(spine: Int) = documentHandle != 0L && loadedSpine == spine

    private suspend fun chapterForListening(): ListeningChapter? {
        if (listeningLayout == installedLayout) return listeningChapter
        val layout = installedLayout
        val doc = documentHandle
        val chapter = withContext(Dispatchers.Default) {
            val glyphs = synchronized(lock) {
                if (doc == 0L || doc != documentHandle) return@withContext null
                NativeEpub.listeningText(doc)
            }
            ListeningChapter(glyphs)
        } ?: return null
        if (doc != documentHandle || layout != installedLayout) return null
        if (listeningSpine != loadedSpine) clearAudioLine()
        listeningLayout = layout
        listeningSpine = loadedSpine
        listeningChapter = chapter
        return chapter
    }

    /** Intersect the actual scrolling viewport with each visible native page, in reading order. */
    private fun visibleAudioBounds(): IntRange = synchronized(lock) {
        val doc = documentHandle
        if (doc == 0L) return@synchronized IntRange.EMPTY
        val cv = continuousView.takeIf { continuous && docContinuous }
        val bounds = NativeEpub.visibleTextBounds(
            doc,
            if (cv != null) -1 else pageIndex,
            cv?.viewToStripX(0f)?.toInt() ?: -marginX,
            cv?.viewToStripY(0f)?.toInt() ?: -marginY,
            viewportWidth,
            viewportHeight,
        )
        if (bounds >= 0) return@synchronized (bounds ushr 32).toInt() until bounds.toInt()
        val center = cv?.centerPageIndex() ?: pageIndex
        // An image can fill the viewport. Look forward from the next page containing text.
        for (pg in center + 1 until pageCount) {
            val next = NativeEpub.pageAnchor(doc, pg)
            if (next >= 0) return@synchronized next until next
        }
        Int.MAX_VALUE until Int.MAX_VALUE
    }

    suspend fun findAudioLine(request: ListeningBridge.FindVisibleAudioLine): Int? {
        val chapter = chapterForListening() ?: return null
        val visible = visibleAudioBounds()
        if (visible.isEmpty() && !request.ahead) return null
        val found = withContext(Dispatchers.Default) { chapter.find(request.cues, request.active, visible, request.ahead) }
        if (found != null) audioCursor = found
        return found?.line
    }

    suspend fun followAudioLine(request: ListeningBridge.FollowCue): Boolean {
        val chapter = chapterForListening() ?: return false
        val visible = visibleAudioBounds()
        fun isVisible(range: IntRange) = !visible.isEmpty() && range.first <= visible.last && range.last >= visible.first
        val previous = audioCursor
        val advancing = request.navigation == ListeningBridge.CueNavigation.ADVANCE && previous != null &&
            previous.canAdvanceTo(request.index, visible)
        val match = withContext(Dispatchers.Default) {
            chapter.locate(request.index, request.text.orEmpty(), request.before, request.after, previous, advancing)
        }
        // An omitted or unvoiced line clears the paint but leaves a visible forward anchor.
        audioCursor = match ?: previous.takeIf { advancing }
        hasListeningHighlight = match != null
        refreshHighlightVisuals()
        val reveal = request.navigation == ListeningBridge.CueNavigation.REVEAL
        if (match == null) return reveal || (advancing && chapter.lastSource in visible)
        if (reveal || (advancing && match.at > previous.at && !isVisible(match.source))) {
            revealAudioLine(match.source)
        }
        return false
    }

    private fun revealAudioLine(source: IntRange) {
        if (!continuous) {
            jumpToOffset(loadedSpine, source.first)
            return
        }
        val readOffset = synchronized(lock) {
            val doc = documentHandle
            if (doc == 0L || !docContinuous || listeningSpine != loadedSpine) return
            NativeEpub.continuousOffsetForSource(doc, source.first)
        }
        if (readOffset < 0f) {
            jumpToOffset(loadedSpine, source.first)
            return
        }
        val token = ++jumpToken
        val layout = installedLayout
        pendingJump = null
        container?.post {
            if (token != jumpToken || layout != installedLayout || !continuous || !hasListeningHighlight || audioCursor?.source != source) return@post
            val margin = if (vertical) marginX else marginY
            val viewport = if (vertical) viewportWidth else viewportHeight
            scrollToReadOffset(listeningScrollOffset(readOffset, margin, viewport, vertical))
        }
    }

    fun clearAudioLine() {
        audioCursor = null
        if (hasListeningHighlight) {
            hasListeningHighlight = false
            refreshHighlightVisuals()
        }
    }

    fun setHighlights(list: List<tachiyomi.domain.novel.model.NovelHighlight>) {
        storedHighlights = list
        refreshHighlightVisuals()
    }

    fun jumpToOffset(spine: Int, offset: Int) {
        pinnedRestorePos = null
        val token = ++jumpToken
        pendingJump = spine to offset
        val (target, intra, contOff) = synchronized(lock) {
            val doc = documentHandle
            if (doc == 0L || loadedSpine != spine) return
            val pg = NativeEpub.pageForSource(doc, offset)
            if (pg !in 0 until pageCount) {
                pendingJump = null
                return
            }
            val (_, lastAnchor) = anchorRange(doc)
            val cOff = if (continuous && docContinuous) {
                NativeEpub.continuousOffsetForSource(doc, offset)
            } else {
                -1f
            }
            Triple(pg, intraFractionForOffset(doc, offset, pg, lastAnchor), cOff)
        }
        (container ?: page)?.post {
            // Superseded by a newer jump, or already applied at install.
            if (token != jumpToken) return@post
            pendingJump = null
            if (continuous) {
                if (contOff >= 0f) scrollToReadOffset(contOff) else scrollByPageTo(target, intra)
            } else {
                showPage(target, animate = false)
                reportProgress()
            }
        }
    }

    private fun refreshHighlightVisuals() {
        if (documentHandle == 0L) return
        if (continuous) {
            if (docContinuous) {
                continuousView?.setHighlights(highlightRectsFor(-1, applyMargin = false))
            }
        } else {
            page?.setHighlights(highlightRectsFor(pageIndex, applyMargin = true))
        }
    }

    private fun highlightRectsFor(page: Int, applyMargin: Boolean): List<HighlightRect> {
        if (documentHandle == 0L) return emptyList()
        if (page >= 0 && page >= pageCount) return emptyList()
        return synchronized(lock) {
            val doc = documentHandle
            if (doc == 0L) emptyList()
            else if (page >= 0 && page >= pageCount) emptyList()
            else highlightRectsForLocked(doc, page, applyMargin)
        }
    }

    /** Caller must hold [lock]. */
    private fun highlightRectsForLocked(doc: Long, page: Int, applyMargin: Boolean): List<HighlightRect> {
        if (storedHighlights.isEmpty() && !hasListeningHighlight) return emptyList()
        val out = ArrayList<HighlightRect>()
        val mx = if (applyMargin) marginX.toFloat() else 0f
        val my = if (applyMargin) marginY.toFloat() else 0f
        fun addRange(begin: Int, end: Int, argb: Int) {
            val flat = NativeEpub.selectionRects(doc, page, begin, end)
            var i = 0
            while (i + 3 < flat.size) {
                out += HighlightRect(
                    RectF(flat[i] + mx, flat[i + 1] + my, flat[i] + flat[i + 2] + mx, flat[i + 1] + flat[i + 3] + my),
                    argb,
                )
                i += 4
            }
        }
        if (hasListeningHighlight && listeningSpine == loadedSpine) {
            val color = if (settings.eInkMode) 0x7FA0A0A0 else 0x66FFE082
            audioCursor?.source?.let { addRange(it.first, it.last + 1, color) }
        }
        for (h in storedHighlights) {
            if (h.spine != loadedSpine || h.end <= h.begin) continue
            val stored = when (h.color) {
                0, 0xFFFFFF00.toInt() -> 0xFFFFC107.toInt()
                else -> h.color
            }
            val argb = androidx.core.graphics.ColorUtils.setAlphaComponent(stored, 0x66)
            addRange(h.begin, h.end, argb)
        }
        return out
    }

    fun clearSelection() {
        selectionGeneration++
        selBegin = -1; selEnd = -1
        anchorBegin = -1; anchorEnd = -1
        lastDraggedHandle = -1
        selectionShowHandles = true
        page?.setSelection(emptyList(), null)
        continuousView?.clearSelectionVisuals()
        onSelectionCleared()
    }

    fun highlightSelection(charCount: Int) {
        // charCount is code points: map via fragments.
        if (selBegin < 0 || charCount <= 0 || documentHandle == 0L) return
        val pg = if (continuous && docContinuous) -1 else pageIndex
        val packed = NativeEpub.selectionTrim(documentHandle, pg, selBegin, selEnd, 0, charCount)
        if (packed == -1L) {
            // Unmappable count: still show the current selection (final bounds
            // are the phrase itself when nothing trimmed).
            if (continuous) refreshScrollSelectionVisuals() else refreshSelectionRects()
            return
        }
        selBegin = (packed shr 32).toInt()
        selEnd = packed.toInt()
        anchorBegin = selBegin; anchorEnd = selEnd
        if (continuous) refreshScrollSelectionVisuals() else refreshSelectionRects()
    }

    fun selectionBounds(charCount: Int, startOffset: Int): RectF? {
        val oldBegin = selBegin
        val oldEnd = selEnd
        if (oldBegin < 0 || oldEnd <= oldBegin) return null
        val useContinuous = continuous && docContinuous
        val pg = if (useContinuous) -1 else pageIndex
        val (rectBegin, rectEnd, rects) = synchronized(lock) {
            val doc = documentHandle
            if (doc == 0L) return null
            val packed = NativeEpub.selectionTrim(
                doc, pg, oldBegin, oldEnd, startOffset.coerceAtLeast(0), charCount,
            )
            val rb = if (packed == -1L) oldBegin else (packed shr 32).toInt()
            val re = if (packed == -1L) oldEnd else packed.toInt()
            Triple(rb, re, NativeEpub.selectionRects(doc, pg, rb, re))
        }
        if (!selectionShowHandles) {
            (container ?: page)?.post {
                if (selBegin == oldBegin && selEnd == oldEnd) {
                    selBegin = rectBegin; selEnd = rectEnd
                    anchorBegin = rectBegin; anchorEnd = rectEnd
                    if (continuous) refreshScrollSelectionVisuals() else refreshSelectionRects()
                }
            }
        }
        val loc = IntArray(2)
        val cv = if (useContinuous) continuousView else null
        val anchorView: View? = cv ?: page
        anchorView?.getLocationOnScreen(loc)
        val bounds = RectF()
        for (i in 0..rects.size - 4 step 4) {
            val x = loc[0] + (cv?.stripToViewX(rects[i]) ?: (rects[i] + marginX))
            val y = loc[1] + (cv?.stripToViewY(rects[i + 1]) ?: (rects[i + 1] + marginY))
            bounds.union(x, y, x + rects[i + 2], y + rects[i + 3])
        }
        return bounds.takeUnless { it.isEmpty }
    }

    private fun selectionRects(begin: Int, end: Int): List<FloatArray> {
        if (documentHandle == 0L || begin < 0 || end <= begin) return emptyList()
        val flat = NativeEpub.selectionRects(documentHandle, pageIndex, begin, end)
        val out = ArrayList<FloatArray>(flat.size / 4)
        var i = 0
        while (i + 3 < flat.size) {
            out += floatArrayOf(flat[i] + marginX, flat[i + 1] + marginY, flat[i + 2], flat[i + 3])
            i += 4
        }
        return out
    }

    private fun refreshSelectionRects() {
        val view = page ?: return
        if (selBegin < 0 || selEnd <= selBegin) {
            view.setSelection(emptyList(), null)
            return
        }
        val rects = selectionRects(selBegin, selEnd).map { RectF(it[0], it[1], it[0] + it[2], it[1] + it[3]) }
        val handles = if (selectionShowHandles) {
            selectionHandlePoints(pageIndex, selBegin, selEnd, applyMargin = true)
        } else {
            null
        }
        view.setSelection(rects, handles)
    }
}

// â”€â”€â”€ The page view (gestures ported from the standalone reader) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

private class NativePageView(context: Context) : View(context) {
    interface SelectionListener {
        fun onSelectionStart(x: Float, y: Float): Boolean
        fun onSelectionExtend(x: Float, y: Float)
        fun onSelectionEnd()
        fun onSelectionHandle(handle: Int, x: Float, y: Float): Int
        fun onSelectionCleared()
    }

    interface TapListener {
        fun onTap(x: Float, y: Float)
        fun wordAction(x: Float, y: Float): (() -> Unit)?
        fun onSwipeForward()
        fun onSwipeBackward()
    }

    var selectionListener: SelectionListener? = null
    var tapListener: TapListener? = null

    private var bitmap: Bitmap? = null
    private var previousBitmap: Bitmap? = null
    private var transition = 1f
    private var transitionForward = true
    private var pageAnimator: ValueAnimator? = null
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var offsetX = 0f
    private var offsetY = 0f
    private var downX = 0f
    private var downY = 0f
    private var selecting = false
    private var draggingHandle = -1
    private var handleOffsetX = 0f
    private var handleOffsetY = 0f
    private var swallowingTap = false
    private var longPressFired = false
    private var selectionRects: List<RectF> = emptyList()
    private var highlights: List<HighlightRect> = emptyList()
    private var handles: Pair<PointF, PointF>? = null
    private val selectionPaint = Paint().apply { color = 0x553F7DFF; style = Paint.Style.FILL }
    private val eInkSelectionBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF000000.toInt()
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density * 1.5f
    }
    private var eInkSelectionMode: Boolean = false
    private val highlightPaint = Paint().apply { color = 0x66FFC107; style = Paint.Style.FILL }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = runCatching {
            val ta = context.obtainStyledAttributes(intArrayOf(androidx.appcompat.R.attr.colorPrimary))
            val c = ta.getColor(0, 0xFF3F7DFF.toInt())
            ta.recycle()
            c
        }.getOrDefault(0xFF3F7DFF.toInt())
    }
    private val handleShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40000000 }
    private val handleRadius = resources.displayMetrics.density * 10f
    private val handleTouchRadius = resources.displayMetrics.density * 24f
    private val dragSlop = resources.displayMetrics.density * 3f
    private var lastDragX = 0f
    private var lastDragY = 0f

    /** Set by the session layer: true for vertical-rl handle orientation. */
    var verticalWriting: Boolean = true
    /** True when pages progress right-to-left (vertical-rl OR horizontal Arabic/Hebrew RTL). */
    var rtlPaging: Boolean = true
    /** Fling distance floor in px, from Chimahon's chapterSwipeDistance. */
    var flingThresholdPx: Int = 96

    private val detector = GestureDetector(context, object : ReaderTapListener(this) {
        override fun wordAction(x: Float, y: Float) = tapListener?.wordAction(x, y)
        override fun singleTap(x: Float, y: Float) {
            tapListener?.onTap(x, y)
        }

        // WebView parity: a fling (not a slow drag) turns the page, with a
        // 400px/s velocity floor so ordinary scrolls/long-presses don't.
        override fun onFling(
            e1: MotionEvent?,
            e2: MotionEvent,
            velocityX: Float,
            velocityY: Float,
        ): Boolean {
            val start = e1 ?: return false
            if (selecting || draggingHandle >= 0) return false
            val dx = e2.x - start.x
            val dy = e2.y - start.y
            // Paginated mode only turns on the reading axis here; continuous
            // (vertical scroll) is handled by the scroll window's edge swipes.
            if (abs(dy) > abs(dx)) return false
            if (abs(dx) < flingThresholdPx.toFloat()) return false
            if (abs(velocityX) < 400f) return false
            longPressFired = false
            longPressGate.cancel()
            if (rtlPaging) {
                // RTL (vertical-rl or horizontal-rtl): swipe right -> forward.
                if (dx > 0f) tapListener?.onSwipeForward() else tapListener?.onSwipeBackward()
            } else {
                // Horizontal LTR: swipe left -> forward.
                if (dx < 0f) tapListener?.onSwipeForward() else tapListener?.onSwipeBackward()
            }
            return true
        }
    })

    private val longPressGate = LongPressGate(this) { x, y ->
        longPressFired = true
        val started = selectionListener?.onSelectionStart(x, y) == true
        if (started) {
            selecting = true
            lastDragX = x; lastDragY = y
            parent?.requestDisallowInterceptTouchEvent(true)
            performHapticFeedback(
                android.view.HapticFeedbackConstants.LONG_PRESS,
                android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING,
            )
        }
        started
    }

    init {
        detector.setIsLongpressEnabled(false)
    }

    fun setBitmap(newBitmap: Bitmap?, animate: Boolean = false, forward: Boolean = true) {
        pageAnimator?.cancel()
        pageAnimator = null
        animate().cancel()
        alpha = 1f
        if (newBitmap == null) {
            bitmap = null; previousBitmap = null; transition = 1f; invalidate(); return
        }
        val old = bitmap
        if (!animate || old == null || old === newBitmap) {
            bitmap = newBitmap; previousBitmap = null; transition = 1f; invalidate(); return
        }
        previousBitmap = old
        bitmap = newBitmap
        transitionForward = forward
        transition = 0f
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 160L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                transition = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (pageAnimator === animation) {
                        previousBitmap = null; transition = 1f; pageAnimator = null; invalidate()
                    }
                }
            })
        }
        pageAnimator = animator
        animator.start()
    }

    fun setSelectionStyle(eInkMode: Boolean, inkColor: Int) {
        val opaqueInk = inkColor or 0xFF000000.toInt()
        if (eInkSelectionMode == eInkMode && eInkSelectionBorderPaint.color == opaqueInk) return
        eInkSelectionMode = eInkMode
        eInkSelectionBorderPaint.color = opaqueInk
        if (selectionRects.isNotEmpty()) invalidate()
    }

    fun setSelection(rects: List<RectF>, handlePoints: Pair<PointF, PointF>?) {
        selectionRects = rects
        handles = handlePoints
        invalidate()
    }

    fun setHighlights(rects: List<HighlightRect>) {
        highlights = rects
        invalidate()
    }

    /** True while [candidate] is the live or animating-out page bitmap. */
    fun isBitmapInUse(candidate: Bitmap): Boolean =
        candidate === bitmap || candidate === previousBitmap

    private fun measure() {
        val bmp = bitmap ?: return
        offsetX = (width - bmp.width) * 0.5f
        offsetY = (height - bmp.height) * 0.5f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        if (bmp.isRecycled) return
        measure()
        val old = previousBitmap?.takeUnless { it.isRecycled }
        if (old != null && transition < 1f) {
            // RTL (vertical-rl or horizontal-rtl) reads right-to-left (forward slides right); LTR slides left.
            val dir = (if (transitionForward) 1f else -1f) * (if (rtlPaging) -1f else 1f)
            val oldX = offsetX - dir * width * transition
            val newX = offsetX + dir * width * (1f - transition)
            canvas.drawBitmap(old, oldX, offsetY, bitmapPaint)
            canvas.drawBitmap(bmp, newX, offsetY, bitmapPaint)
        } else {
            canvas.drawBitmap(bmp, offsetX, offsetY, bitmapPaint)
        }
        for (hr in highlights) {
            highlightPaint.color = hr.color
            canvas.drawRect(hr.rect, highlightPaint)
        }
        for (rect in selectionRects) {
            drawLookupSelectionRect(
                canvas = canvas,
                rect = rect,
                eInkMode = eInkSelectionMode,
                density = resources.displayMetrics.density,
                fillPaint = selectionPaint,
                strokePaint = eInkSelectionBorderPaint,
            )
        }
        handles?.let { (start, end) ->
            drawHandle(canvas, start, isStart = true)
            drawHandle(canvas, end, isStart = false)
        }
    }

    /**
     * Selection teardrop. [point] is the caret tip on the selection edge;
     * the round body is offset *behind* the caret along the reading axis
     * (above the start in vertical text, below the end; right of the start
     * and left of the end in horizontal RTL/LTR terms below), so the finger
     * rests on the body while the tip stays visible at the character.
     * [handleAt] tests against [handleBodyCentre] of the same geometry.
     */
    private fun drawHandle(canvas: Canvas, point: PointF, isStart: Boolean) {
        val (cx, cy) = handleBodyCentre(point, isStart)
        val r = handleRadius
        // Material-style teardrop: circular body with tangent wedge lines to
        // the caret tip, plus a soft offset shadow (fake elevation, no
        // shadowLayer software-layer cost on the page view).
        val dx = point.x - cx
        val dy = point.y - cy
        val len = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(0.01f)
        val axisDeg = Math.toDegrees(Math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
        val halfWedge = Math.toDegrees(Math.acos((r / len).coerceIn(0f, 1f).toDouble())).toFloat()
        fun teardrop(ox: Float, oy: Float): android.graphics.Path {
            val rect = RectF(cx + ox - r, cy + oy - r, cx + ox + r, cy + oy + r)
            return android.graphics.Path().apply {
                arcTo(rect, axisDeg + halfWedge, 360f - 2f * halfWedge)
                lineTo(point.x + ox, point.y + oy)
                close()
            }
        }
        canvas.drawPath(teardrop(r * 0.12f, r * 0.18f), handleShadowPaint)
        canvas.drawPath(teardrop(0f, 0f), handlePaint)
    }

    /** Centre of the visible handle body for [point]; mirrors [drawHandle]. */
    private fun handleBodyCentre(point: PointF, isStart: Boolean): Pair<Float, Float> =
        if (verticalWriting) {
            val side = if (isStart) -1f else 1f
            (point.x + side * handleRadius * 1.35f) to point.y
        } else {
            point.x to (point.y + handleRadius * 1.35f)
        }

    private fun handleAt(x: Float, y: Float): Int {
        val pair = handles ?: return -1
        // Test the visible body centre (and the tip): grabbing the round
        // part you actually see must work, not just the caret point.
        fun nearest(px: Float, py: Float): Double =
            Math.hypot((x - px).toDouble(), (y - py).toDouble())
        fun distTo(point: PointF, isStart: Boolean): Double {
            val (cx, cy) = handleBodyCentre(point, isStart)
            return minOf(nearest(point.x, point.y), nearest(cx, cy))
        }
        val sd = distTo(pair.first, isStart = true)
        val ed = distTo(pair.second, isStart = false)
        val sIn = sd <= handleTouchRadius
        val eIn = ed <= handleTouchRadius
        if (!sIn && !eIn) return -1
        return if (sIn && eIn) {
            val (sx, sy) = handleBodyCentre(pair.first, isStart = true)
            val (ex, ey) = handleBodyCentre(pair.second, isStart = false)
            val projection = (x - (sx + ex) * 0.5f) * (ex - sx) + (y - (sy + ey) * 0.5f) * (ey - sy)
            if (projection < 0f) 0 else 1
        } else if (sIn) 0 else 1
    }

    override fun onDetachedFromWindow() {
        longPressGate.cancel()
        pageAnimator?.cancel()
        pageAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) longPressGate.cancel()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; downY = event.y
                longPressFired = false
                swallowingTap = false
                val handle = handleAt(event.x, event.y)
                if (handle >= 0) {
                    draggingHandle = handle
                    lastDragX = event.x; lastDragY = event.y
                    val tip = if (handle == 0) handles?.first else handles?.second
                    handleOffsetX = if (tip != null) tip.x - event.x else 0f
                    handleOffsetY = if (tip != null) tip.y - event.y else 0f
                    // This gesture is ours from here on; nothing may take the
                    // stream away mid-drag (paged view parents included).
                    parent?.requestDisallowInterceptTouchEvent(true)
                    // Do NOT fire the handler on DOWN: the finger is still
                    // covering the handle it just grabbed, and caretAt at that
                    // point jumps the selection before the drag even starts.
                    return true
                }
                if (handles != null) {
                    swallowingTap = true
                    selectionListener?.onSelectionCleared()
                    return true
                }
                longPressGate.onDown(event)
            }
            MotionEvent.ACTION_MOVE -> {
                if (swallowingTap) return true
                longPressGate.onMove(event)
                if (draggingHandle >= 0) {
                    if (Math.hypot((event.x - lastDragX).toDouble(), (event.y - lastDragY).toDouble()) < dragSlop) return true
                    lastDragX = event.x; lastDragY = event.y
                    val newHandle = selectionListener?.onSelectionHandle(
                        draggingHandle, event.x + handleOffsetX, event.y + handleOffsetY,
                    ) ?: draggingHandle
                    if (newHandle != draggingHandle) {
                        draggingHandle = newHandle
                        val tip = if (newHandle == 0) handles?.first else handles?.second
                        if (tip != null) {
                            handleOffsetX = tip.x - event.x
                            handleOffsetY = tip.y - event.y
                        }
                    }
                    return true
                }
                if (selecting) {
                    if (Math.hypot((event.x - lastDragX).toDouble(), (event.y - lastDragY).toDouble()) < dragSlop) return true
                    lastDragX = event.x; lastDragY = event.y
                    selectionListener?.onSelectionExtend(event.x, event.y)
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                longPressGate.onUp()
                if (swallowingTap) {
                    swallowingTap = false
                    return true
                }
                if (draggingHandle >= 0) {
                    selectionListener?.onSelectionEnd()
                    draggingHandle = -1
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                if (selecting) {
                    selecting = false
                    longPressFired = false
                    selectionListener?.onSelectionEnd()
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                if (longPressFired) {
                    longPressFired = false
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                longPressGate.onCancel()
                longPressFired = false
                swallowingTap = false
                if (selecting) {
                    selecting = false
                    selectionListener?.onSelectionEnd()
                }
                draggingHandle = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        detector.onTouchEvent(event)
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

// ─── Container: paged view + true continuous view in one hierarchy ─────────
//
// Paginated mode shows pagedView; continuous mode shows continuousView.
// Keeping both mounted avoids recreating the Compose AndroidView on a mode
// switch; the session simply toggles visibility.

private class NativeReaderContainer(context: Context) : FrameLayout(context) {
    val pagedView: NativePageView = NativePageView(context)
    val continuousView: NativeContinuousView = NativeContinuousView(context).apply {
        visibility = View.GONE
    }

    init {
        addView(pagedView, LayoutParams(-1, -1))
        addView(continuousView, LayoutParams(-1, -1))
    }
}
