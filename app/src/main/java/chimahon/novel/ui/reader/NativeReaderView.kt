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
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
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
import androidx.compose.runtime.getValue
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
    onSelectionActionsRequested: (begin: Int, end: Int, text: String, x: Float, y: Float, w: Float, h: Float) -> Unit = { _, _, _, _, _, _, _ -> },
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
    if (find != null || cue != null || session.hasListeningHighlight) {
        val layout = session.installedLayout
        val chapter = viewModel.index
        LaunchedEffect(find, layout, chapter) {
            if (find != null && session.hasLayout(chapter)) {
                val match = session.findAudioLine(find)
                if (session.installedLayout == layout && session.hasLayout(chapter)) audio.found(find, match)
            }
        }
        LaunchedEffect(cue, layout, chapter) {
            val url = viewModel.chapterFileUrl(chapter)
            if (cue == null || (cue.targetUrl != null && cue.targetUrl != url)) {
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
    private var onSelectionActionsRequested: (begin: Int, end: Int, text: String, x: Float, y: Float, w: Float, h: Float) -> Unit = { _, _, _, _, _, _, _ -> }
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
    private var anchorEnd = -1
    // Tap mode: no handles.
    private var selectionShowHandles = true
    private var scanWholeWord = false

    // â”€â”€ Continuous (scroll) mode state â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    // Page-slot window ported from the standalone reader's ScrollPageWindow:
    // fixed-size slots, a Â±2 page materialized window, edge swipes turn
    // chapters. Paginated mode keeps using the single NativePageView.
    private var container: NativeReaderContainer? = null
    private var scrollView: ScrollView? = null
    private var hScrollView: HorizontalScrollView? = null
    private var vPages: LinearLayout? = null
    private var hPages: LinearLayout? = null
    private val scrollSlots = HashMap<Int, View>()
    private val scrollPageViews = HashMap<Int, NativeScrollPageView>()
    private val scrollLoading = HashSet<Int>()
    private val scrollAnchors = HashMap<Int, Int>()
    private var scrollCurrentPage = 0
    private var scrollSwipeStartX = 0f
    private var scrollSwipeStartY = 0f
    private var scrollSwipeTracking = false

    // Reading position as a native source offset: survives relayouts and
    // mode/writing-mode switches, unlike page numbers or fractions.
    private data class ScrollPos(val offset: Int, val intraFraction: Float)

    private var pendingRestorePos: ScrollPos? = null
    // Preserved across back-to-back relayouts (e.g. toggling HUD on/off or
    // dragging appearance sliders) so repagination never ratchets backwards;
    // cleared on any real user navigation (page turn, manual scroll, jump, chapter load).
    private var pinnedRestorePos: ScrollPos? = null
    private var pendingIntraFraction = 0f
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
        onSelectionActionsRequested: (begin: Int, end: Int, text: String, x: Float, y: Float, w: Float, h: Float) -> Unit = { _, _, _, _, _, _, _ -> },
        onSelectionCleared: () -> Unit = {},
        onScrollMoved: () -> Unit = {},
    ) {
        this.container = page
        this.page = page.pagedView
        this.scrollView = page.scrollView
        this.hScrollView = page.horizontalScroll
        this.vPages = page.verticalPages
        this.hPages = page.horizontalPages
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
        page.pagedView.flingThresholdPx = swipeThresholdPx
        page.pagedView.tapListener = object : NativePageView.TapListener {
            override fun onTap(x: Float, y: Float) = handleTap(x, y)
            override fun wordAction(x: Float, y: Float) = wordActionAt(pageIndex, x - marginX, y - marginY)
            override fun onSwipeForward() = turnForward()
            override fun onSwipeBackward() = turnBackward()
        }
        page.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            val w = right - left
            val h = bottom - top
            if (w > 0 && h > 0 && (w != viewportWidth || h != viewportHeight)) {
                onViewportResized()
            }
        }
        installScrollEdgeSwipes()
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
        page?.flingThresholdPx = swipeThresholdPx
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
        }
        if (continuous) {
            page?.visibility = View.GONE
            setupScrollWindow()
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
                    if (settings.verticalWriting) "vertical-rl" else "horizontal-tb",
                    settings.hideFurigana,
                    sanitizedSheetsFor(spine),
                    buildNativeBaseCss(),
                    settings.continuousMode,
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
            vertical = NativeEpub.isVertical(doc)
            pageCount = NativeEpub.pageCount(doc).coerceAtLeast(1)
            val publishedCount = pageCount
            // Convert to a page only now, against the new document: a
            // captured source offset maps directly; a saved fraction uses
            // the 0-based anchor span [firstAnchor..lastAnchor] so <head> bytes
            // never skew progress or collapse early TTU positions to page 0.
            var restoredIntra = restorePos?.intraFraction ?: 0f
            val (firstAnchor, lastAnchor) = anchorRange(doc)
            pageIndex = when {
                !fragment.isNullOrEmpty() -> {
                    val fragPage = NativeEpub.pageForId(doc, fragment)
                    if (fragPage in 0 until pageCount) {
                        restoredIntra = 0f
                        fragPage
                    } else if (restorePos != null && restorePos.offset >= 0) {
                        NativeEpub.pageForSource(doc, restorePos.offset)
                    } else if (progress >= 0.0) {
                        val span = lastAnchor - firstAnchor
                        if (firstAnchor >= 0 && span > 0) {
                            val offset = firstAnchor + (progress * span).toInt()
                            val pg = NativeEpub.pageForSource(doc, offset)
                            restoredIntra = intraFractionForOffset(doc, offset, pg, lastAnchor)
                            pg
                        } else {
                            (progress * (pageCount - 1)).toInt()
                        }
                    } else {
                        pageIndex
                    }
                }
                restorePos != null && restorePos.offset >= 0 ->
                    NativeEpub.pageForSource(doc, restorePos.offset)
                progress >= 0.0 -> {
                    val span = lastAnchor - firstAnchor
                    if (firstAnchor >= 0 && span > 0) {
                        val offset = firstAnchor + (progress * span).toInt()
                        val pg = NativeEpub.pageForSource(doc, offset)
                        restoredIntra = intraFractionForOffset(doc, offset, pg, lastAnchor)
                        pg
                    } else {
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
                }
            }
            val publishedIndex = pageIndex
            (container ?: page)?.post { bridge?.updatePageInfo(publishedIndex, publishedCount) }
            lastReportedProgress = -1.0
            pendingIntraFraction = restoredIntra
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
            appendLine("p { margin-block-start: 0 !important; margin-block-end: ${pSpacing}em !important; }")
            if (settings.layoutAdvanced && settings.characterSpacing != 0.0) {
                // WebView only applies character spacing in Advanced mode.
                appendLine("body { letter-spacing: ${settings.characterSpacing}em !important; }")
            }
            // EPUB reading-system media containment (Readium CSS "media
            // overflow"; CSS 2.1 §10.4 min/max rules for replaced elements):
            // images never exceed the page box in either axis, aspect kept.
            appendLine("img, svg { max-width: 100% !important; max-height: 100% !important; }")
            if (settings.avoidPageBreak) {
                appendLine("img, svg, figure, table { break-inside: avoid !important; }")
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
        linkTagRegex.findAll(html).forEach { m ->
            val tag = m.value
            if (!relStylesheetRegex.containsMatchIn(tag)) return@forEach
            val href = hrefAttrRegex.find(tag)?.groupValues?.getOrNull(1) ?: return@forEach
            val cssFile = File(chapterFile.parentFile, href)
            if (cssFile.isFile) {
                runCatching {
                    val key = cssFile.absolutePath
                    val mtime = cssFile.lastModified()
                    val cached = sanitizedCssFileCache[key]
                    val cleaned = if (cached != null && cached.first == mtime) {
                        cached.second
                    } else {
                        sanitizeReaderCss(cssFile.readText()).also {
                            sanitizedCssFileCache[key] = mtime to it
                        }
                    }
                    sheets += cleaned
                }
            }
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

    // â”€â”€ Continuous (scroll) window â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    //
    // Fixed-size page slots in a ScrollView/HorizontalScrollView, a Â±2 page
    // materialized window, and edge swipes at chapter ends, ported from the
    // standalone reader's ScrollPageWindow. Page bitmaps are content-sized
    // (no baked margin); the scroll views themselves carry the padding so
    // there is no gutter at page seams. Must be called on the main thread.

    private fun scrollXForPage(page: Int): Int {
        val slotIndex = if (vertical && NativeEpub.isVerticalRtl(documentHandle)) {
            pageCount - 1 - page
        } else {
            page
        }
        // ScrollView padding already positions child 0 at marginX; scrollX = 0
        // centers slot 0 with marginX on both sides.
        return slotIndex * contentWidth
    }

    private fun scrollYForPage(page: Int): Int = page * contentHeight

    private fun setupScrollWindow() {
        val root = container ?: return
        val sv = scrollView ?: return
        val hsv = hScrollView ?: return
        val vLay = vPages ?: return
        val hLay = hPages ?: return
        clearScrollWindow()
        if (pageCount <= 0) return

        // The scroll view is the document window: padding frames the
        // first/last page along the scroll axis and stays fixed across it.
        // clipToPadding = false lets adjacent pages scroll smoothly into the
        // scroll-axis margins while keeping each slot sized 1:1 with its
        // contentWidth x contentHeight bitmap (no vertical upscaling/clipping).
        sv.clipToPadding = false
        hsv.clipToPadding = false
        sv.setPadding(marginX, marginY, marginX, marginY)
        hsv.setPadding(marginX, marginY, marginX, marginY)
        vLay.setPadding(0, 0, 0, 0)
        hLay.setPadding(0, 0, 0, 0)
        val bg = settings.backgroundColor
        sv.setBackgroundColor(bg)
        hsv.setBackgroundColor(bg)
        vLay.setBackgroundColor(bg)
        hLay.setBackgroundColor(bg)

        val rtl = vertical && documentHandle != 0L && NativeEpub.isVerticalRtl(documentHandle)
        val order: IntProgression = if (rtl) (pageCount - 1) downTo 0 else 0 until pageCount
        for (p in order) {
            val slot = Space(appContext)
            scrollSlots[p] = slot
            if (vertical) {
                hLay.addView(slot, LinearLayout.LayoutParams(contentWidth, contentHeight))
            } else {
                vLay.addView(slot, LinearLayout.LayoutParams(-1, contentHeight))
            }
        }
        scrollCurrentPage = pageIndex.coerceIn(0, pageCount - 1)
        page?.visibility = View.GONE
        sv.visibility = if (vertical) View.GONE else View.VISIBLE
        hsv.visibility = if (vertical) View.VISIBLE else View.GONE
        updateScrollWindow(scrollCurrentPage)
        val target = scrollCurrentPage
        val installToken = layoutToken.get()
        val intraX = (pendingIntraFraction * contentWidth).toInt()
        val intraY = (pendingIntraFraction * contentHeight).toInt()
        pendingIntraFraction = 0f
        if (vertical) {
            val signedIntraX = if (rtl) -intraX else intraX
            hsv.post {
                if (!continuous || pageCount <= 0 || installToken != layoutToken.get() || scrollCurrentPage != target) return@post
                suppressPageTurned = true
                hsv.scrollTo((scrollXForPage(target) + signedIntraX).coerceAtLeast(0), 0)
                suppressPageTurned = false
                updateScrollWindow(target)
                lastReportedProgress = -1.0
                reportScrollProgress(force = true)
                // Slot renders are async; retry once after they land.
                hsv.postDelayed({
                    if (continuous && installToken == layoutToken.get() && scrollCurrentPage == target) {
                        updateScrollWindow(target)
                    }
                }, 300)
            }
        } else {
            sv.post {
                if (!continuous || pageCount <= 0 || installToken != layoutToken.get() || scrollCurrentPage != target) return@post
                suppressPageTurned = true
                sv.scrollTo(0, scrollYForPage(target) + intraY)
                suppressPageTurned = false
                updateScrollWindow(target)
                lastReportedProgress = -1.0
                reportScrollProgress(force = true)
                sv.postDelayed({
                    if (continuous && installToken == layoutToken.get() && scrollCurrentPage == target) {
                        updateScrollWindow(target)
                    }
                }, 300)
            }
        }
    }

    private fun clearScrollWindow() {
        for ((_, view) in scrollPageViews) view.release()
        scrollPageViews.clear()
        scrollSlots.clear()
        scrollLoading.clear()
        scrollAnchors.clear()
        vPages?.removeAllViews()
        hPages?.removeAllViews()
        scrollView?.visibility = View.GONE
        hScrollView?.visibility = View.GONE
        scrollCurrentPage = 0
    }

    private fun installScrollEdgeSwipes() {
        val listener = View.OnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    scrollSwipeStartX = event.x
                    scrollSwipeStartY = event.y
                    scrollSwipeTracking = true
                }
                MotionEvent.ACTION_POINTER_DOWN -> scrollSwipeTracking = false
                MotionEvent.ACTION_MOVE -> {
                    if (!scrollSwipeTracking) {
                        scrollSwipeStartX = event.x
                        scrollSwipeStartY = event.y
                        scrollSwipeTracking = true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (scrollSwipeTracking && pageCount > 0 && continuous && documentHandle != 0L) {
                        val threshold = swipeThresholdPx.toFloat().coerceAtLeast(1f)
                        val dx = event.x - scrollSwipeStartX
                        val dy = event.y - scrollSwipeStartY
                        if (vertical) {
                            val hsv = hScrollView
                            val rtl = synchronized(lock) {
                                documentHandle != 0L && NativeEpub.isVerticalRtl(documentHandle)
                            }
                            if (abs(dx) > threshold && abs(dx) > abs(dy) * 1.2f && hsv != null) {
                                val atEnd = if (rtl) !hsv.canScrollHorizontally(-1) else !hsv.canScrollHorizontally(1)
                                val atStart = if (rtl) !hsv.canScrollHorizontally(1) else !hsv.canScrollHorizontally(-1)
                                val forward = if (rtl) dx > threshold else dx < -threshold
                                val backward = if (rtl) dx < -threshold else dx > threshold
                                if (atEnd && forward) {
                                    onNextChapter()
                                } else if (atStart && backward) {
                                    onPreviousChapter()
                                }
                            }
                        } else {
                            val sv = scrollView
                            if (abs(dy) > threshold && abs(dy) > abs(dx) * 1.2f && sv != null) {
                                val atEnd = !sv.canScrollVertically(1)
                                val atStart = !sv.canScrollVertically(-1)
                                if (atEnd && dy < -threshold) {
                                    onNextChapter()
                                } else if (atStart && dy > threshold) {
                                    onPreviousChapter()
                                }
                            }
                        }
                    }
                    scrollSwipeTracking = false
                }
                MotionEvent.ACTION_CANCEL -> scrollSwipeTracking = false
            }
            false
        }
        scrollView?.setOnTouchListener(listener)
        hScrollView?.setOnTouchListener(listener)
        scrollView?.setOnScrollChangeListener { _, _, _, _, _ ->
            if (!vertical && pageCount > 0 && continuous) onScrollVisible()
        }
        hScrollView?.setOnScrollChangeListener { _, _, _, _, _ ->
            if (vertical && pageCount > 0 && continuous) onScrollVisible()
        }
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

    /** Top/bottom tap band height, fixed like the old reader (sides use %). */
    private fun tapTopZonePx(): Float =
        (appContext.resources.displayMetrics.density * 64f).coerceAtLeast(1f)

    /** Fraction of the center page already scrolled past, along the scroll axis. */
    private fun scrollIntraFraction(center: Int): Float {
        return if (vertical) {
            val hsv = hScrollView ?: return 0f
            if (contentWidth <= 0) {
                0f
            } else {
                val rtl = synchronized(lock) {
                    documentHandle != 0L && NativeEpub.isVerticalRtl(documentHandle)
                }
                val delta = if (rtl) scrollXForPage(center) - hsv.scrollX else hsv.scrollX - scrollXForPage(center)
                (delta.toFloat() / contentWidth).coerceIn(0f, 1f)
            }
        } else {
            val sv = scrollView ?: return 0f
            if (contentHeight <= 0) {
                0f
            } else {
                ((sv.scrollY - scrollYForPage(center)).toFloat() / contentHeight).coerceIn(0f, 1f)
            }
        }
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
        return if (vertical) {
            val hsv = hScrollView ?: return scrollCurrentPage
            if (contentWidth <= 0) return scrollCurrentPage
            val slotIndex = ((hsv.scrollX + contentWidth / 2) / contentWidth).coerceIn(0, pageCount - 1)
            val rtl = synchronized(lock) {
                documentHandle != 0L && NativeEpub.isVerticalRtl(documentHandle)
            }
            if (rtl) (pageCount - 1 - slotIndex).coerceIn(0, pageCount - 1) else slotIndex
        } else {
            val sv = scrollView ?: return scrollCurrentPage
            if (contentHeight <= 0) return scrollCurrentPage
            ((sv.scrollY + contentHeight / 2) / contentHeight).coerceIn(0, pageCount - 1)
        }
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

    private fun updateScrollWindow(center: Int) {
        if (pageCount <= 0) return
        val first = (center - 2).coerceAtLeast(0)
        val last = (center + 2).coerceAtMost(pageCount - 1)
        val stale = scrollPageViews.keys.filter { it !in first..last }
        for (p in stale) {
            val view = scrollPageViews.remove(p) ?: continue
            val slot = scrollSlots[p] ?: continue
            val parent = slot.parent as? LinearLayout ?: continue
            val index = parent.indexOfChild(slot)
            val params = slot.layoutParams
            val placeholder = Space(appContext)
            parent.addView(placeholder, index, params)
            parent.removeView(slot)
            scrollSlots[p] = placeholder
            view.postDelayed({ view.release() }, 100)
        }
        for (p in first..last) loadScrollPage(p)
        refreshScrollSelectionVisuals()
    }

    private fun loadScrollPage(page: Int) {
        if (scrollPageViews.containsKey(page) || !scrollLoading.add(page)) return
        val doc = documentHandle
        if (doc == 0L) {
            scrollLoading.remove(page)
            return
        }
        runOnWorker {
            val bitmap = try {
                synchronized(lock) {
                    if (documentHandle != doc) null else renderScrollBitmap(page)
                }
            } catch (_: Exception) {
                null
            }
            val anchor = synchronized(lock) {
                if (documentHandle == doc && page in 0 until pageCount) {
                    NativeEpub.pageAnchor(doc, page)
                } else -1
            }
            val root = container
            if (root == null) {
                scrollLoading.remove(page)
                bitmap?.recycle()
                return@runOnWorker
            }
            root.post {
                scrollLoading.remove(page)
                if (!continuous || documentHandle != doc || page !in 0 until pageCount) {
                    bitmap?.recycle()
                    return@post
                }
                if (anchor >= 0) scrollAnchors[page] = anchor
                if (kotlin.math.abs(page - scrollCurrentPage) > 2) {
                    bitmap?.recycle()
                    // Viewport settled elsewhere: materialize its window.
                    updateScrollWindow(scrollCurrentPage)
                    return@post
                }
                if (bitmap != null) installScrollPage(page, bitmap)
            }
        }
    }

    /**
     * Content-sized page bitmap for scroll slots. Unlike paginated mode the
     * margin is NOT baked in (the scroll view carries it), so selection and
     * hit coordinates are already in content space.
     */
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

    private fun renderScrollBitmap(pageIndex: Int): Bitmap? {
        val handle = documentHandle
        if (handle == 0L) return null
        val bytes = contentWidth * contentHeight * 4
        val buf = renderBufferFor(bytes)
        val written = try {
            NativeEpub.renderPageInto(handle, pageIndex, buf)
        } catch (_: Exception) {
            return null
        }
        if (written != bytes) return null
        buf.position(0)
        val bmp = Bitmap.createBitmap(contentWidth, contentHeight, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(buf)
        return bmp
    }

    private fun installScrollPage(page: Int, bitmap: Bitmap) {
        if (scrollPageViews.containsKey(page)) {
            bitmap.recycle()
            return
        }
        val slot = scrollSlots[page] ?: run { bitmap.recycle(); return }
        val parent = slot.parent as? LinearLayout ?: run { bitmap.recycle(); return }
        val index = parent.indexOfChild(slot)
        val params = slot.layoutParams
        val view = NativeScrollPageView(
            appContext,
            bitmap,
            page,
            verticalWriting = vertical,
            onTap = ::handleScrollTap,
            wordAction = ::wordActionAt,
            onLongPress = { _, _, _ -> },
            selectionCallbacks = object : NativeScrollPageView.SelectionCallbacks {
                override fun onSelectStart(page: Int, x: Float, y: Float): Boolean =
                    selectionStartScroll(page, x, y)

                override fun onSelectExtend(page: Int, x: Float, y: Float) =
                    selectionExtendScroll(page, x, y)

                override fun onSelectEnd(page: Int) = selectionEndScroll(page, fromLookup = false)
                override fun onSelectHandle(page: Int, handle: Int, x: Float, y: Float): Int =
                    selectionHandleScroll(page, handle, x, y)

                override fun onSelectCleared(page: Int) = clearSelection()
            },
        )
        view.setBackgroundColor(settings.backgroundColor)
        parent.addView(view, index, params)
        parent.removeView(slot)
        scrollSlots[page] = view
        scrollPageViews[page] = view
        view.setHighlights(highlightRectsFor(page, applyMargin = false))
        if (page == scrollCurrentPage) refreshScrollSelectionVisuals()
    }

    private fun handleScrollTap(page: Int, x: Float, y: Float) {
        // Lookup first (see handleTap): image/link, then a strict-hit
        // character tap anywhere — edge/top zones and an open popup never
        // swallow a lookup. Zones/chrome only handle empty-space taps.
        if (documentHandle != 0L) {
            val json = NativeEpub.imageAt(documentHandle, page, x, y)
            if (json.isNotEmpty() && json != "{}") {
                val res = JSONObject(json).optString("resource", "")
                if (res.isNotEmpty()) {
                    if (popupActive) onDismissPopupRequested()
                    openImageViewer(res)
                    return
                }
            }
            val link = NativeEpub.linkAt(documentHandle, page, x, y)
            if (link.isNotEmpty()) {
                if (popupActive) onDismissPopupRequested()
                onInternalLinkClicked(link)
                return
            }
        }
        val root = container
        val slot = scrollPageViews[page]
        // Convert content-local tap (x, y) to viewport coordinates for tap zones & HUD dismiss.
        val (vx, vy) = if (root != null && slot != null) {
            val rootLoc = IntArray(2)
            val slotLoc = IntArray(2)
            root.getLocationOnScreen(rootLoc)
            slot.getLocationOnScreen(slotLoc)
            val scale = if (slot.width > 0 && contentWidth > 0) slot.width.toFloat() / contentWidth else 1f
            (slotLoc[0] - rootLoc[0] + x * scale) to (slotLoc[1] - rootLoc[1] + y * scale)
        } else {
            (x + marginX) to (y + marginY)
        }
        // HUD open + center tap closes the HUD (see handleTap).
        if (hudVisible) {
            val zoneY = tapTopZonePx()
            val zoneX = (viewportWidth * tapZonePercent / 100f).coerceAtLeast(1f)
            if (vx >= zoneX && vx <= viewportWidth - zoneX &&
                vy >= zoneY && vy <= viewportHeight - zoneY) {
                onTap()
                return
            }
        }
        if (tryScrollTapLookup(page, x, y)) return
        if (popupActive) {
            onDismissPopupRequested()
            return
        }
        if (root == null) return
        val zoneY = tapTopZonePx()
        val zoneX = (viewportWidth * tapZonePercent / 100f).coerceAtLeast(1f)
        val allowEdges = settings.tapHudZone == chimahon.novel.data.NovelTapHudZone.EDGES ||
            settings.tapHudZone == chimahon.novel.data.NovelTapHudZone.BOTH
        val allowCenter = settings.tapHudZone == chimahon.novel.data.NovelTapHudZone.CENTER ||
            settings.tapHudZone == chimahon.novel.data.NovelTapHudZone.BOTH
        if (allowEdges && (vy < zoneY || vy > viewportHeight - zoneY)) {
            onTapTop()
            return
        }
        val forwardStep = if (settings.invertTapZones) -1 else 1
        val backwardStep = -forwardStep
        if (vertical) {
            val rtl = synchronized(lock) {
                documentHandle != 0L && NativeEpub.isVerticalRtl(documentHandle)
            }
            val forwardEdge = if (rtl) vx < zoneX else vx > viewportWidth - zoneX
            val backwardEdge = if (rtl) vx > viewportWidth - zoneX else vx < zoneX
            when {
                forwardEdge -> scrollByPage(forwardStep)
                backwardEdge -> scrollByPage(backwardStep)
                allowCenter -> onTapTop()
                else -> onTap()
            }
        } else {
            when {
                vx > viewportWidth - zoneX -> scrollByPage(forwardStep)
                vx < zoneX -> scrollByPage(backwardStep)
                allowCenter -> onTapTop()
                else -> onTap()
            }
        }
    }

    private fun scrollByPageTo(target: Int, intraFraction: Float = 0f, absoluteOffset: Int? = null) {
        if (pageCount <= 0) return
        pinnedRestorePos = null
        val t = target.coerceIn(0, pageCount - 1)
        scrollCurrentPage = t
        pageIndex = t
        updateScrollWindow(t)
        suppressPageTurned = true
        val intraX = (intraFraction * contentWidth).toInt()
        val intraY = (intraFraction * contentHeight).toInt()
        if (vertical) {
            val rtl = synchronized(lock) {
                documentHandle != 0L && NativeEpub.isVerticalRtl(documentHandle)
            }
            val signedIntraX = if (rtl) -intraX else intraX
            hScrollView?.scrollTo(absoluteOffset ?: (scrollXForPage(t) + signedIntraX).coerceAtLeast(0), 0)
        } else {
            scrollView?.scrollTo(0, absoluteOffset ?: (scrollYForPage(t) + intraY))
        }
        suppressPageTurned = false
        lastReportedProgress = -1.0
        reportScrollProgress(force = true)
    }

    private fun scrollByPage(delta: Int) {
        if (pageCount <= 0) return
        pinnedRestorePos = null
        if (delta > 0 && scrollCurrentPage >= pageCount - 1) {
            onNextChapter()
            return
        }
        if (delta < 0 && scrollCurrentPage <= 0) {
            onPreviousChapter()
            return
        }
        val target = (scrollCurrentPage + delta).coerceIn(0, pageCount - 1)
        if (target == scrollCurrentPage) return
        scrollCurrentPage = target
        pageIndex = target
        updateScrollWindow(target)
        // The smooth scroll reports its own page turn via the listener;
        // fire exactly one here and suppress the listener's.
        val token = ++suppressToken
        suppressPageTurned = true
        val scroller = if (vertical) hScrollView else scrollView
        if (vertical) {
            hScrollView?.smoothScrollTo(scrollXForPage(target), 0)
        } else {
            scrollView?.smoothScrollTo(0, scrollYForPage(target))
        }
        onPageTurned()
        reportScrollProgress(force = true)
        scroller?.postDelayed({ if (suppressToken == token) suppressPageTurned = false }, 800)
    }

    private var lastReportedProgress = -1.0

    private fun reportScrollProgress(force: Boolean = false) {
        if (pageCount <= 0 || documentHandle == 0L) return
        val p = synchronized(lock) {
            val doc = documentHandle
            if (doc == 0L || pageCount <= 0) return
            val anchor = scrollAnchors[scrollCurrentPage]
                ?: NativeEpub.pageAnchor(doc, scrollCurrentPage)
            val (firstAnchor, lastAnchor) = anchorRange(doc)
            val totalSpan = lastAnchor - firstAnchor
            if (anchor >= 0 && firstAnchor >= 0 && totalSpan > 0) {
                val nextAnchor = if (scrollCurrentPage < pageCount - 1) {
                    NativeEpub.pageAnchor(doc, scrollCurrentPage + 1)
                } else {
                    lastAnchor
                }
                val span = if (nextAnchor > anchor) (nextAnchor - anchor).toDouble() else 0.0
                val intra = scrollIntraFraction(scrollCurrentPage).toDouble()
                (((anchor - firstAnchor) + intra * span) / totalSpan).coerceIn(0.0, 1.0)
            } else if (pageCount == 1) {
                0.0
            } else {
                scrollCurrentPage.toDouble() / (pageCount - 1)
            }
        }
        if (p == lastReportedProgress) return
        if (!force && kotlin.math.abs(p - lastReportedProgress) < 0.0005) return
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
                scrollCurrentPage = target
                updateScrollWindow(target)
                suppressPageTurned = true
                if (vertical) {
                    hScrollView?.scrollTo(scrollXForPage(target), 0)
                } else {
                    scrollView?.scrollTo(0, scrollYForPage(target))
                }
                suppressPageTurned = false
                reportScrollProgress(force = true)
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
            val p = synchronized(lock) {
                if (documentHandle == 0L) -1 else NativeEpub.pageForId(documentHandle, id)
            }
            android.util.Log.d(
                "NativeReader",
                "jumpToFragment id=$id page=$p pageCount=$pageCount spine=$loadedSpine continuous=$continuous",
            )
            if (p in 0 until pageCount) {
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
        // Zero-copy fast path is only taken when there is no inset: the
        // content bitmap is already the full page, so the composed output
        // bitmap (and its erase+draw) is pure waste.
        if (mx == 0 && my == 0) return content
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
                val lines = audio.readingLines
                val active = audio.activeIndex
                val match = withContext(Dispatchers.Default) {
                    chapter.find(lines, active, start..start, ahead = false, tapped = true)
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
        selBegin = b; selEnd = e
        anchorBegin = b; anchorEnd = e
        selectionShowHandles = false
        // Highlight appears at final bounds.
        page?.setSelection(emptyList(), null)
        page?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        selectionEnd(fromLookup = true)
        return true
    }

    private fun tryScrollTapLookup(page: Int, x: Float, y: Float): Boolean {
        if (documentHandle == 0L) return false
        val mode = if (scanWholeWord) 2 else 1
        val packed = NativeEpub.wordAt(documentHandle, page, x, y, mode)
        if (packed == -1L) return false
        val b = (packed shr 32).toInt()
        val e = packed.toInt()
        if (!selectionShowHandles && selBegin >= 0 && b >= selBegin && b < selEnd) {
            clearSelection()
            onDismissPopupRequested()
            return true
        }
        scrollSelPage = page
        pageIndex = page
        selBegin = b; selEnd = e
        anchorBegin = b; anchorEnd = e
        selectionShowHandles = false
        // Delayed highlight until final bounds (see tryTapLookup).
        for ((_, view) in scrollPageViews) view.clearSelectionVisuals()
        this.page?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        selectionEndScroll(page, fromLookup = true)
        return true
    }

    // â”€â”€ Selection â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    // Paginated selection works in page-bitmap coordinates (margin added).
    // Scroll selection works in content coordinates on the page the user
    // touched; the page never changes mid-drag, so bounds stay on one page.

    private var scrollSelPage = -1

    private fun selectionStartScroll(page: Int, x: Float, y: Float): Boolean {
        if (documentHandle == 0L || page !in 0 until pageCount) return false
        val packed = NativeEpub.wordAt(documentHandle, page, x, y, 0)
        if (packed == -1L) return false
        if (popupActive) onDismissPopupRequested()
        scrollSelPage = page
        pageIndex = page
        selBegin = (packed shr 32).toInt()
        selEnd = packed.toInt()
        anchorBegin = selBegin; anchorEnd = selEnd
        selectionShowHandles = true
        refreshScrollSelectionVisuals()
        return true
    }

    /** Continuous-mode edge auto-scroll during selection drags: scrolling
     *  a step per move event while the finger hugs a viewport edge keeps
     *  the caret reachable (Android EditText behavior). */
    private fun edgeAutoScrollDuringDrag(page: Int, x: Float, y: Float) {
        val slot = scrollPageViews[page] ?: return
        val loc = IntArray(2)
        slot.getLocationOnScreen(loc)
        val metrics = appContext.resources.displayMetrics
        val edge = metrics.density * 90f
        val step = (metrics.density * 28f).toInt()
        if (vertical) {
            val scroller = hScrollView ?: return
            val sx = loc[0] + x
            if (sx < edge) scroller.scrollBy(-step, 0)
            else if (sx > metrics.widthPixels - edge) scroller.scrollBy(step, 0)
        } else {
            val scroller = scrollView ?: return
            val sy = loc[1] + y
            if (sy < edge) scroller.scrollBy(0, -step)
            else if (sy > metrics.heightPixels - edge) scroller.scrollBy(0, step)
        }
    }

    private fun selectionExtendScroll(page: Int, x: Float, y: Float) {
        if (documentHandle == 0L || selBegin < 0 || page != scrollSelPage) return
        val caret = NativeEpub.caretAt(documentHandle, page, x, y)
        if (caret < 0) return
        val prevBegin = selBegin
        val prevEnd = selEnd
        if (anchorBegin < 0 || anchorEnd < anchorBegin) {
            anchorBegin = selBegin; anchorEnd = selEnd
        }
        // Fixed-anchor expansion.
        if (caret >= anchorEnd) {
            selBegin = anchorBegin; selEnd = caret
        } else if (caret <= anchorBegin) {
            selEnd = anchorEnd; selBegin = caret
        } else {
            selBegin = anchorBegin; selEnd = anchorEnd
        }
        if (selBegin != prevBegin || selEnd != prevEnd) {
            this.page?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            onSelectionCleared()
        }
        refreshScrollSelectionVisuals()
        edgeAutoScrollDuringDrag(page, x, y)
    }

    private fun selectionHandleScroll(page: Int, handle: Int, x: Float, y: Float): Int {
        if (documentHandle == 0L || selBegin < 0 || page != scrollSelPage) return handle
        val caret = NativeEpub.caretAt(documentHandle, page, x, y)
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
        if (selBegin != prevBegin || selEnd != prevEnd) {
            this.page?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            onSelectionCleared()
        }
        anchorBegin = selBegin; anchorEnd = selEnd
        refreshScrollSelectionVisuals()
        edgeAutoScrollDuringDrag(page, x, y)
        return active
    }

    // Long-press: no lookup.
    private fun selectionEndScroll(page: Int, fromLookup: Boolean) {
        if (page != scrollSelPage || selBegin < 0 || selEnd <= selBegin) return
        val doc = documentHandle
        if (doc == 0L) return
        val begin = selBegin
        val end = selEnd
        // One native pass (word+sentence+rects from the laid-out fragments);
        // the old path re-parsed the whole chapter 2-3x per selection.
        runOnWorker {
            val payload = try {
                synchronized(lock) {
                    if (documentHandle != doc) "" else NativeEpub.selectionLookup(doc, page, begin, end)
                }
            } catch (_: Exception) {
                ""
            }
            val obj = try {
                JSONObject(payload)
            } catch (_: Exception) {
                null
            }
            val word = obj?.optString("word", "") ?: ""
            val sentence = obj?.optString("sentence", "") ?: ""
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
                    if (i == arr.length() - 1) {
                        lastRect = floatArrayOf(rx, ry, rw, rh)
                    }
                }
            }
            val slot = scrollPageViews[page]
            slot?.post {
                if (selBegin != begin || selEnd != end) return@post
                onSentenceReady(sentence)
                val loc = IntArray(2)
                slot.getLocationOnScreen(loc)
                val x = loc[0] + (lastRect?.getOrElse(0) { 0f } ?: 0f)
                val y = loc[1] + (lastRect?.getOrElse(1) { 0f } ?: 0f)
                val w = lastRect?.getOrElse(2) { 0f } ?: 0f
                val h = lastRect?.getOrElse(3) { 0f } ?: 0f
                if (fromLookup) {
                    onTextSelected(ReaderLookup(word, sentence, obj?.optInt("offset") ?: 0, x, y, w, h, fromReader = true))
                } else if (word.isNotBlank()) {
                    val winLoc = IntArray(2)
                    slot.getLocationInWindow(winLoc)
                    val bx = if (minX.isFinite()) winLoc[0] + minX else winLoc[0] + (lastRect?.getOrElse(0) { 0f } ?: 0f)
                    val by = if (minY.isFinite()) winLoc[1] + minY else winLoc[1] + (lastRect?.getOrElse(1) { 0f } ?: 0f)
                    val bw = if (minX.isFinite() && maxX.isFinite()) (maxX - minX).coerceAtLeast(1f) else w
                    val bh = if (minY.isFinite() && maxY.isFinite()) (maxY - minY).coerceAtLeast(1f) else h
                    onSelectionActionsRequested(begin, end, word, bx, by, bw, bh)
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
        if (documentHandle == 0L || begin < 0 || end <= begin || page !in 0 until pageCount) {
            return emptyList()
        }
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
        if (documentHandle == 0L || begin < 0 || end <= begin || page !in 0 until pageCount) return null
        val v = NativeEpub.selectionEndpoints(documentHandle, page, begin, end)
        if (v.size < 8) return null
        val mx = if (applyMargin) marginX.toFloat() else 0f
        val my = if (applyMargin) marginY.toFloat() else 0f
        val rtl = vertical && documentHandle != 0L && NativeEpub.isVerticalRtl(documentHandle)
        return if (vertical) {
            // Reading order top->bottom within a column; columns go right->left.
            val start = PointF(v[0] + v[2] * 0.5f + mx, v[1] + my)
            val endP = PointF(v[4] + v[6] * 0.5f + mx, v[5] + v[7] + my)
            if (rtl) start to endP else start to endP
        } else {
            PointF(v[0] + mx, v[1] + v[3] + my) to PointF(v[4] + v[6] + mx, v[5] + v[7] + my)
        }
    }

    private fun refreshScrollSelectionVisuals() {
        if (!continuous) return
        if (selBegin < 0 || selEnd <= selBegin || scrollSelPage < 0) {
            for ((_, view) in scrollPageViews) view.clearSelectionVisuals()
            return
        }
        val rects = selectionRectsFor(scrollSelPage, selBegin, selEnd, applyMargin = false)
            .map { RectF(it[0], it[1], it[0] + it[2], it[1] + it[3]) }
        val handles = if (selectionShowHandles) {
            selectionHandlePoints(scrollSelPage, selBegin, selEnd, applyMargin = false)
        } else {
            null
        }
        for ((p, view) in scrollPageViews) {
            if (p == scrollSelPage) view.setSelection(rects, handles) else view.clearSelectionVisuals()
        }
    }

    private fun selectionStart(x: Float, y: Float): Boolean {
        if (documentHandle == 0L) return false
        val packed = NativeEpub.wordAt(documentHandle, pageIndex, x - marginX, y - marginY, 0)
        if (packed == -1L) return false
        if (popupActive) onDismissPopupRequested()
        selBegin = (packed shr 32).toInt()
        selEnd = packed.toInt()
        anchorBegin = selBegin; anchorEnd = selEnd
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
        } else if (caret <= anchorBegin) {
            selEnd = anchorEnd; selBegin = caret
        } else {
            selBegin = anchorBegin; selEnd = anchorEnd
        }
        if (selBegin != prevBegin || selEnd != prevEnd) {
            page?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            onSelectionCleared()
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
        if (selBegin != prevBegin || selEnd != prevEnd) {
            page?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            onSelectionCleared()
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
        // One native pass on the worker (was: textAround x2 + textRange,
        // each re-parsing the whole chapter on the main thread).
        runOnWorker {
            val payload = try {
                synchronized(lock) {
                    if (documentHandle != doc) "" else NativeEpub.selectionLookup(doc, pg, begin, end)
                }
            } catch (_: Exception) {
                ""
            }
            val obj = try {
                JSONObject(payload)
            } catch (_: Exception) {
                null
            }
            val word = obj?.optString("word", "") ?: ""
            val sentence = obj?.optString("sentence", "") ?: ""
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
                    if (i == arr.length() - 1) {
                        lastRect = floatArrayOf(rx, ry, rw, rh)
                    }
                }
            }
            view.post {
                if (selBegin != begin || selEnd != end) return@post
                onSentenceReady(sentence)
                // Anchor at the last rect in screen coordinates (matching
                // selectionEndScroll and WebView Range.getBoundingClientRect).
                val loc = IntArray(2)
                view.getLocationOnScreen(loc)
                val x = loc[0] + (lastRect?.getOrElse(0) { 0f } ?: 0f) + marginX
                val y = loc[1] + (lastRect?.getOrElse(1) { 0f } ?: 0f) + marginY
                val w = lastRect?.getOrElse(2) { 0f } ?: 0f
                val h = lastRect?.getOrElse(3) { 0f } ?: 0f
                if (fromLookup) {
                    onTextSelected(ReaderLookup(word, sentence, obj?.optInt("offset") ?: 0, x, y, w, h, fromReader = true))
                } else if (word.isNotBlank()) {
                    val winLoc = IntArray(2)
                    view.getLocationInWindow(winLoc)
                    val bx = if (minX.isFinite()) winLoc[0] + minX + marginX else winLoc[0] + (lastRect?.getOrElse(0) { 0f } ?: 0f) + marginX
                    val by = if (minY.isFinite()) winLoc[1] + minY + marginY else winLoc[1] + (lastRect?.getOrElse(1) { 0f } ?: 0f) + marginY
                    val bw = if (minX.isFinite() && maxX.isFinite()) (maxX - minX).coerceAtLeast(1f) else w
                    val bh = if (minY.isFinite() && maxY.isFinite()) (maxY - minY).coerceAtLeast(1f) else h
                    onSelectionActionsRequested(begin, end, word, bx, by, bw, bh)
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
        val center = if (continuous) visibleScrollPageAtCenter() else pageIndex
        val pages = if (continuous) (center - 2).coerceAtLeast(0)..(center + 2).coerceAtMost(pageCount - 1) else center..center
        var first = Int.MAX_VALUE
        var end = -1
        for (pg in pages) {
            val x = if (continuous && vertical) (hScrollView?.scrollX ?: 0) - scrollXForPage(pg) else 0
            val y = if (continuous && !vertical) (scrollView?.scrollY ?: 0) - scrollYForPage(pg) else 0
            // Continuous pages draw through the scroll-axis padding (clipToPadding = false).
            val bounds = NativeEpub.visibleTextBounds(
                doc, pg, x - marginX, y - marginY, viewportWidth, viewportHeight,
            )
            if (bounds >= 0) {
                first = minOf(first, (bounds ushr 32).toInt())
                end = maxOf(end, bounds.toInt())
            }
        }
        if (end >= 0) return@synchronized first until end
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
        val found = withContext(Dispatchers.Default) { chapter.find(request.lines, request.active, visible, request.ahead) }
        if (found != null) audioCursor = found
        return found?.line
    }

    suspend fun followAudioLine(request: ListeningBridge.FollowCue): Boolean {
        val chapter = chapterForListening() ?: return false
        val visible = visibleAudioBounds()
        fun isVisible(range: IntRange) = !visible.isEmpty() && range.first <= visible.last && range.last >= visible.first
        val previous = audioCursor
        val advancing = request.navigation == ListeningBridge.CueNavigation.ADVANCE && previous != null &&
            previous.line == request.index - 1 && isVisible(previous.source)
        val match = withContext(Dispatchers.Default) {
            chapter.locate(request.index, request.text.orEmpty(), request.before, request.after, previous, advancing)
        }
        audioCursor = match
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
        // Byte distance between page anchors is unrelated to the position of text after
        // ruby, markup or illustrations. Use the same first rectangle as the highlight.
        val (target, rect) = synchronized(lock) {
            val doc = documentHandle
            if (doc == 0L || listeningSpine != loadedSpine) return
            val pg = NativeEpub.pageForSource(doc, source.first)
            if (pg !in 0 until pageCount) return
            pg to NativeEpub.selectionRects(doc, pg, source.first, source.last + 1)
        }
        if (rect.isEmpty()) {
            jumpToOffset(loadedSpine, source.first)
            return
        }
        val token = ++jumpToken
        val layout = installedLayout
        pendingJump = null
        container?.post {
            if (token != jumpToken || layout != installedLayout || !continuous || audioCursor?.source != source) return@post
            val offset = if (vertical) {
                listeningScrollOffset(scrollXForPage(target), rect[0], marginX, viewportWidth, true)
            } else {
                listeningScrollOffset(scrollYForPage(target), rect[1], marginY, viewportHeight, false)
            }
            scrollByPageTo(target, absoluteOffset = offset)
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
        val (target, intra) = synchronized(lock) {
            val doc = documentHandle
            if (doc == 0L || loadedSpine != spine) return
            val pg = NativeEpub.pageForSource(doc, offset)
            if (pg !in 0 until pageCount) {
                pendingJump = null
                return
            }
            val (_, lastAnchor) = anchorRange(doc)
            pg to intraFractionForOffset(doc, offset, pg, lastAnchor)
        }
        (container ?: page)?.post {
            // Superseded by a newer jump, or already applied at install.
            if (token != jumpToken) return@post
            pendingJump = null
            if (continuous) {
                scrollByPageTo(target, intra)
            } else {
                showPage(target, animate = false)
                reportProgress()
            }
        }
    }

    private fun refreshHighlightVisuals() {
        if (documentHandle == 0L) return
        if (continuous) {
            for ((p, view) in scrollPageViews) {
                view.setHighlights(highlightRectsFor(p, applyMargin = false))
            }
        } else {
            page?.setHighlights(highlightRectsFor(pageIndex, applyMargin = true))
        }
    }

    private fun highlightRectsFor(page: Int, applyMargin: Boolean): List<HighlightRect> {
        if (documentHandle == 0L || page !in 0 until pageCount) return emptyList()
        val out = ArrayList<HighlightRect>()
        val mx = if (applyMargin) marginX.toFloat() else 0f
        val my = if (applyMargin) marginY.toFloat() else 0f
        synchronized(lock) {
            val doc = documentHandle
            if (doc == 0L || page !in 0 until pageCount) return emptyList()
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
        }
        return out
    }

    fun clearSelection() {
        selBegin = -1; selEnd = -1
        anchorBegin = -1; anchorEnd = -1
        selectionShowHandles = true
        scrollSelPage = -1
        page?.setSelection(emptyList(), null)
        if (continuous) {
            for ((_, view) in scrollPageViews) view.clearSelectionVisuals()
        }
        onSelectionCleared()
    }

    fun highlightSelection(charCount: Int) {
        // charCount is code points: map via fragments.
        if (selBegin < 0 || charCount <= 0 || documentHandle == 0L) return
        val pg = if (continuous) scrollSelPage.coerceAtLeast(0) else pageIndex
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
        val pg = if (continuous) scrollSelPage.coerceAtLeast(0) else pageIndex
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
        val anchorView: View? = if (continuous) scrollPageViews[pg] else page
        anchorView?.getLocationOnScreen(loc)
        val ox = loc[0].toFloat() + if (continuous) 0f else marginX.toFloat()
        val oy = loc[1].toFloat() + if (continuous) 0f else marginY.toFloat()
        val bounds = RectF()
        for (i in 0..rects.size - 4 step 4) {
            val x = rects[i] + ox
            val y = rects[i + 1] + oy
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

    /** Set by the session layer: true for vertical-rl paging (page turn on X). */
    var verticalWriting: Boolean = true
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
            if (verticalWriting) {
                // Vertical RTL: swipe right -> forward.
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
            // Vertical-RTL reads right-to-left (forward slides right); horizontal-LTR slides left.
            val dir = (if (transitionForward) 1f else -1f) * (if (verticalWriting) -1f else 1f)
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
            val corner = (minOf(rect.width(), rect.height()) * 0.22f).coerceAtMost(resources.displayMetrics.density * 6f)
            canvas.drawRoundRect(rect, corner, corner, selectionPaint)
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

// â”€â”€â”€ Container: paged view + both scroll views in one hierarchy â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
//
// Paginated mode shows pagedView; continuous mode shows exactly one scroll
// view (vertical for horizontal text, horizontal for vertical-rl). Keeping
// all three mounted avoids recreating the Compose AndroidView on a mode
// switch; the session only toggles visibility and rebuilds the slots.

private class NativeReaderContainer(context: Context) : FrameLayout(context) {
    val pagedView: NativePageView = NativePageView(context)
    val scrollView: ScrollView = ScrollView(context).apply {
        isFillViewport = true
        overScrollMode = OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        visibility = View.GONE
    }
    val horizontalScroll: HorizontalScrollView = HorizontalScrollView(context).apply {
        isFillViewport = true
        overScrollMode = OVER_SCROLL_NEVER
        isHorizontalScrollBarEnabled = false
        visibility = View.GONE
    }
    val verticalPages: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    val horizontalPages: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
    }

    init {
        addView(pagedView, LayoutParams(-1, -1))
        scrollView.addView(verticalPages, FrameLayout.LayoutParams(-1, -2))
        horizontalScroll.addView(horizontalPages, FrameLayout.LayoutParams(-2, -1))
        addView(scrollView, LayoutParams(-1, -1))
        addView(horizontalScroll, LayoutParams(-1, -1))
    }
}
