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
import android.view.animation.DecelerateInterpolator
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.viewinterop.AndroidView
import chimahon.nativeepub.LongPressGate
import chimahon.nativeepub.NativeEpub
import chimahon.novel.data.epub.EpubBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs

// ─── The native alternative to ReaderWebView ────────────────────────────────
//
// Same callback surface as ReaderWebView (bridge commands in, lookup / image
// tap / progress callbacks out) so ReaderScreen can swap engines behind the
// `native_reader_engine` preference. Text chapters render through the
// vendored native engine (chimahon/nativeepub); image-only chapters are
// never handed here (ReaderScreen routes them to the WebView path).

@Composable
fun NativeReaderView(
    modifier: Modifier = Modifier,
    bridge: WebViewBridge,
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
    onTextSelected: (word: String, sentence: String, x: Float, y: Float, w: Float, h: Float) -> Unit = { _, _, _, _, _, _ -> },
    onSentenceReady: (sentence: String) -> Unit = {},
    onDismissPopupRequested: () -> Unit = {},
    onInternalLinkClicked: (url: String) -> Unit = {},
    onSelectionRectsReceived: ((String) -> Unit)? = null,
    onPageTurned: () -> Unit = {},
    onImageTapped: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember { NativeReaderSession(context.applicationContext) }

    // (Re)open the book when the ViewModel/document changes. Opening is
    // native-side and quick; layouts happen per chapter on the views below.
    LaunchedEffect(viewModel) {
        withContext(Dispatchers.IO) { session.open(viewModel) }
    }

    DisposableEffect(session) {
        onDispose { scope.launch(Dispatchers.IO) { session.close() } }
    }

    // Chapter index / progress from the bridge drive layout+restore, exactly
    // like LoadChapter / JumpToFragment do for the WebView.
    var chapterUrl by remember { mutableStateOf<String?>(null) }
    var chapterProgress by remember { mutableStateOf(0.0) }
    var jumpFragment by remember { mutableStateOf<String?>(null) }

    // Drain bridge commands into native state. The WebView never sees these
    // while the native engine is selected. Polling on a short tick keeps the
    // bridge contract (pendingCommands list) without a second channel.
    // Handled commands are tracked by identity: reloading the same data
    // class twice (retry) must re-apply, so remove each once processed and
    // never dedupe by value.
    LaunchedEffect(bridge) {
        while (true) {
            val pending = bridge.pendingCommands.toList()
            if (pending.isEmpty()) {
                kotlinx.coroutines.delay(33)
                continue
            }
            for (cmd in pending) {
                bridge.pendingCommands.remove(cmd)
                when (cmd) {
                    is WebViewCommand.LoadChapter -> {
                        chapterUrl = cmd.url
                        chapterProgress = cmd.progress
                        jumpFragment = null
                    }
                    is WebViewCommand.LoadChapterHtml -> {
                        chapterUrl = cmd.url
                        chapterProgress = cmd.progress
                        jumpFragment = null
                    }
                    is WebViewCommand.JumpToFragment -> jumpFragment = cmd.fragment
                    is WebViewCommand.ApplySettings -> Unit // settings arrive as props
                    is WebViewCommand.ClearSelection -> session.clearSelection()
                    is WebViewCommand.Paginate -> session.paginate(cmd.forward)
                    is WebViewCommand.ChangeMode -> Unit // continuous handled by ReaderScreen choice
                    is WebViewCommand.ChangeFocusMode -> Unit
                    is WebViewCommand.UpdateTextColor -> Unit
                    is WebViewCommand.HighlightSelection -> session.highlightSelection(cmd.charCount)
                    is WebViewCommand.GetSelectionRects -> {
                        withContext(Dispatchers.IO) {
                            val json = session.selectionRectsJson(cmd.charCount, cmd.startOffset)
                            onSelectionRectsReceived?.invoke(json)
                        }
                    }
                }
            }
        }
    }

    // React to chapter-state changes from the drain (update{} alone is not
    // reliably re-invoked on state read only inside it). Layout on IO.
    LaunchedEffect(chapterUrl, chapterProgress, jumpFragment, readerSettings) {
        val url = chapterUrl ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            session.loadChapterIfNeeded(url, chapterProgress, jumpFragment)
        }
    }

    Box(modifier = modifier.background(Color(readerSettings.backgroundColor))) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                NativePageView(ctx).apply {
                    session.attach(this, viewModel, bridge, readerSettings,
                        onNextChapter, onPreviousChapter, onProgressChanged, onTap,
                        onTapTop, onTapBottom, swipeThresholdPx, tapZonePercent,
                        isPopupActive, onTextSelected, onSentenceReady,
                        onDismissPopupRequested, onInternalLinkClicked, onPageTurned,
                        onImageTapped)
                }
            },
            update = { view ->
                session.updateSettings(viewModel, readerSettings, isPopupActive)
            },
        )
    }
}

// ─── Session: book handle + per-chapter document, all native work off-main ─

private class NativeReaderSession(private val appContext: Context) {
    // Serializes native handle access: layout/render run on IO, gestures on
    // main, close from disposal — all touch the same document handle.
    private val lock = Any()
    private var bookHandle = 0L
    private var documentHandle = 0L
    private var pageCount = 0
    private var pageIndex = 0
    private var vertical = false
    private var currentBitmap: Bitmap? = null
    private var page: NativePageView? = null
    private var viewModel: ReaderViewModel? = null
    private var bridge: WebViewBridge? = null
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
    private var onTextSelected: (String, String, Float, Float, Float, Float) -> Unit = { _, _, _, _, _, _ -> }
    private var onSentenceReady: (String) -> Unit = {}
    private var onDismissPopupRequested: () -> Unit = {}
    private var onInternalLinkClicked: (String) -> Unit = {}
    private var onPageTurned: () -> Unit = {}
    private var onImageTapped: (String) -> Unit = {}

    // Selection state (source-byte range in the current chapter)
    private var selBegin = -1
    private var selEnd = -1

    fun attach(
        page: NativePageView,
        viewModel: ReaderViewModel,
        bridge: WebViewBridge,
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
        onTextSelected: (String, String, Float, Float, Float, Float) -> Unit,
        onSentenceReady: (String) -> Unit,
        onDismissPopupRequested: () -> Unit,
        onInternalLinkClicked: (String) -> Unit,
        onPageTurned: () -> Unit,
        onImageTapped: (String) -> Unit,
    ) {
        this.page = page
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
        this.onImageTapped = onImageTapped
        continuous = settings.continuousMode
        page.selectionListener = object : NativePageView.SelectionListener {
            override fun onSelectionStart(x: Float, y: Float): Boolean = selectionStart(x, y)
            override fun onSelectionExtend(x: Float, y: Float) = selectionExtend(x, y)
            override fun onSelectionEnd() = selectionEnd()
            override fun onSelectionHandle(handle: Int, x: Float, y: Float) = selectionHandle(handle, x, y)
            override fun onSelectionCleared() = clearSelection()
        }
        page.verticalWriting = settings.verticalWriting
        page.flingThresholdPx = swipeThresholdPx
        page.tapListener = object : NativePageView.TapListener {
            override fun onTap(x: Float, y: Float) = handleTap(x, y)
            override fun onSwipeForward() = turnForward()
            override fun onSwipeBackward() = turnBackward()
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
        loadedSpine = -1
        loadedUrl = null
    }

    fun close() {
        synchronized(lock) {
            closeDocumentOnly()
            closeBookOnly()
        }
    }

    private fun closeDocumentOnly() {
        if (documentHandle != 0L) {
            NativeEpub.closeDocument(documentHandle)
            documentHandle = 0L
        }
        currentBitmap?.recycle()
        currentBitmap = null
        pageCount = 0
        pageIndex = 0
        loadedSpine = -1
        loadedUrl = null
    }

    private fun closeBookOnly() {
        if (bookHandle != 0L) {
            NativeEpub.closeBook(bookHandle)
            bookHandle = 0L
        }
    }

    fun updateSettings(viewModel: ReaderViewModel, settings: ReaderSettings, isPopupActive: Boolean) {
        this.viewModel = viewModel
        val changed = settings != this.settings
        this.settings = settings
        popupActive = isPopupActive
        continuous = settings.continuousMode
        tapZonePercent = settings.tapZonePercent
        // Gesture flags must track live settings, not attach-time values.
        page?.verticalWriting = settings.verticalWriting
        page?.flingThresholdPx = swipeThresholdPx
        // NOTE: no relayout here — update{} runs on the main thread during
        // composition. The chapter load in update{} re-runs layout whenever
        // the url/progress changes; appearance-only changes set settingsDirty
        // and are picked up by loadChapterIfNeeded's force path below.
        if (changed && documentHandle != 0L) settingsDirty = true
    }

    private var settingsDirty = false

    /** Load [url]'s chapter if it isn't the one on screen. [progress] < 0 keeps the page. */
    fun loadChapterIfNeeded(url: String?, progress: Double, fragment: String?, force: Boolean = false) {
        if (url == null || bookHandle == 0L) return
        val effectiveForce = force || settingsDirty
        settingsDirty = false
        if (!effectiveForce && url == loadedUrl && documentHandle != 0L) {
            if (!fragment.isNullOrEmpty()) jumpToFragment(fragment)
            return
        }
        val vm = viewModel ?: return
        val spine = vm.getSpineIndexForHref(url) ?: return
        if (!effectiveForce && spine == loadedSpine && documentHandle != 0L) {
            loadedUrl = url
            if (!fragment.isNullOrEmpty()) jumpToFragment(fragment)
            return
        }
        // Virtual books: hand the override in before layout (the loader has
        // already produced the XHTML; the bridge's LoadChapterHtml carries it,
        // and contentOverride holds the same string).
        val overrideHtml = vm.document.contentOverride[spine]
        if (overrideHtml != null) {
            runCatching { NativeEpub.setChapterOverride(bookHandle, spine, overrideHtml) }
        }
        val targetPage = if (progress >= 0.0 && pageCount > 0) {
            (progress * (pageCount - 1)).toInt().coerceIn(0, pageCount - 1)
        } else 0
        layoutChapter(spine, targetPage)
        loadedUrl = url
        if (!fragment.isNullOrEmpty()) jumpToFragment(fragment)
    }

    private fun layoutChapter(spine: Int, targetPage: Int) {
        val view = page ?: return
        val w = view.width.coerceAtLeast(1)
        val h = view.height.coerceAtLeast(1)
        viewportWidth = w
        viewportHeight = h
        val density = appContext.resources.displayMetrics.density
        // Parity with the WebView: padding settings are percentages of the
        // viewport (hPad = iw * pct / 200 each side; content = iw*(100-pct)/100),
        // plus the vertical-mode bottom overlap of one font-size. The old
        // dp interpretation made a 10% setting nearly invisible.
        val hPad = (w * settings.horizontalPadding / 200.0).toInt()
        val vPad = (h * settings.verticalPadding / 200.0).toInt()
        val bottomOverlap = if (settings.verticalWriting) {
            kotlin.math.ceil(settings.fontSize * density).toInt()
        } else 0
        contentWidth = (w * (100.0 - settings.horizontalPadding) / 100.0).toInt().coerceAtLeast(1)
        contentHeight = (h * (100.0 - settings.verticalPadding) / 100.0).toInt()
            .minus(bottomOverlap).minus(2).coerceAtLeast(1)
        marginX = hPad
        marginY = vPad

        val font = resolveFontPath()
        val doc = synchronized(lock) {
            closeDocumentOnly()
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
                )
            } catch (e: Exception) {
                android.util.Log.w("NativeReader", "openDocument failed", e)
                0L
            }
        }
        if (doc == 0L) return
        documentHandle = doc
        loadedSpine = spine
        vertical = NativeEpub.isVertical(doc)
        pageCount = NativeEpub.pageCount(doc).coerceAtLeast(1)
        pageIndex = targetPage.coerceIn(0, pageCount - 1)
        // Progress restore via source anchor when available (survives relayout).
        showPage(pageIndex, animate = false)
        reportProgress()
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
            // Single font: the reader's chosen face wins over publisher
            // @font-face stacks (except the engine's embedded-font path,
            // which the JNI layer resolves separately).
            appendLine("body * { font-family: inherit !important; }")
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
            if (settings.avoidPageBreak) {
                appendLine("img, svg, figure, table { break-inside: avoid !important; }")
            }
            if (settings.justifyText) {
                appendLine("p, div, li, blockquote { text-align: justify !important; }")
            }
        }
    }

    /**
     * Publisher stylesheets through Chimahon's own sanitizer — the exact
     * text the WebView would receive. Sheets are NUL-framed in reading
     * order; the JNI layer falls back to raw CSS when this is empty.
     * Only linked sheets are sanitized here (inline <style> content is
     * already sanitized for virtual books via sanitizeReaderHtml, and for
     * zip books the engine's own cascade handles it).
     */
    private fun sanitizedSheetsFor(spine: Int): String? {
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
        Regex("(?i)<link[^>]*rel=[\"']?stylesheet[\"']?[^>]*href=[\"']([^\"']+)[\"'][^>]*>").findAll(html).forEach { m ->
            val href = m.groupValues[1]
            val cssFile = File(chapterFile.parentFile, href)
            if (cssFile.isFile) {
                runCatching { sheets += sanitizeReaderCss(cssFile.readText()) }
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

    private fun jumpToFragment(id: String) {
        if (documentHandle == 0L) return
        val p = NativeEpub.pageForId(documentHandle, id)
        if (p in 0 until pageCount) {
            pageIndex = p
            showPage(p, animate = false)
            reportProgress()
        }
    }

    fun paginate(forward: Boolean) {
        // Called from the bridge drain (main). Rendering is IO work; hop via
        // the view queue (same thread the gesture handlers run on), then do
        // the render there — page turns are user-paced, so main-thread
        // render of one page (~10-30ms) is acceptable and keeps ordering.
        page?.post { if (forward) turnForward() else turnBackward() }
    }

    private fun turnForward() {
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
        val anchor = NativeEpub.pageAnchor(documentHandle, pageIndex)
        val total = NativeEpub.pageAnchor(documentHandle, pageCount - 1)
        if (anchor >= 0 && total > 0) {
            onProgressChanged((anchor.toDouble() / total).coerceIn(0.0, 1.0))
        } else {
            onProgressChanged(if (pageCount == 1) 0.0 else pageIndex.toDouble() / (pageCount - 1))
        }
    }

    private fun showPage(index: Int, animate: Boolean, forward: Boolean = true) {
        val view = page ?: return
        if (documentHandle == 0L) return
        val bitmap = renderBitmap(documentHandle, index) ?: return
        val old = currentBitmap
        currentBitmap = bitmap
        // View touches must happen on the main thread (layout/render run on
        // IO); post{} hops without allocating a new runnable per frame.
        view.post {
            view.setBitmap(bitmap, animate, forward)
            if (old !== bitmap) old?.recycle()
            // Re-pin selection/highlight rects for the new page.
            refreshSelectionRects()
        }
    }

    private fun renderBitmap(handle: Long, page: Int): Bitmap? {
        val rgba = synchronized(lock) {
            try { NativeEpub.renderPage(handle, page) } catch (_: Exception) { return null }
        }
        if (rgba.size != contentWidth * contentHeight * 4) return null
        val content = Bitmap.createBitmap(contentWidth, contentHeight, Bitmap.Config.ARGB_8888)
        content.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
        val out = Bitmap.createBitmap(viewportWidth, viewportHeight, Bitmap.Config.ARGB_8888)
        out.eraseColor(settings.backgroundColor)
        Canvas(out).drawBitmap(content, marginX.toFloat(), marginY.toFloat(), null)
        content.recycle()
        return out
    }

    // ── Tap / swipe ─────────────────────────────────────────────────────────

    private fun handleTap(x: Float, y: Float) {
        if (popupActive) {
            onDismissPopupRequested()
            return
        }
        // Image tap wins over tap zones: open the illustration (zoom + OCR),
        // the same path the WebView reader uses through NovelImageViewer.
        if (documentHandle != 0L) {
            val json = NativeEpub.imageAt(documentHandle, pageIndex, x - marginX, y - marginY)
            if (json.isNotEmpty() && json != "{}") {
                val res = JSONObject(json).optString("resource", "")
                if (res.isNotEmpty()) {
                    onImageTapped(res)
                    return
                }
            }
            val link = NativeEpub.linkAt(documentHandle, pageIndex, x - marginX, y - marginY)
            if (link.isNotEmpty()) {
                onInternalLinkClicked(link)
                return
            }
        }
        val view = page ?: return
        val zone = (view.width * tapZonePercent / 100f).coerceAtLeast(1f)
        when {
            vertical -> {
                if (x < zone) turnForward()
                else if (x > view.width - zone) turnBackward()
                else if (y < zone) onTapTop()
                else if (y > view.height - zone) onTapBottom()
                else onTap()
            }
            else -> {
                if (x > view.width - zone) turnForward()
                else if (x < zone) turnBackward()
                else if (y < zone) onTapTop()
                else if (y > view.height - zone) onTapBottom()
                else onTap()
            }
        }
    }

    // ── Selection ───────────────────────────────────────────────────────────

    private fun selectionStart(x: Float, y: Float): Boolean {
        if (documentHandle == 0L) return false
        val packed = NativeEpub.wordAt(documentHandle, pageIndex, x - marginX, y - marginY)
        if (packed == -1L) return false
        selBegin = (packed shr 32).toInt()
        selEnd = packed.toInt()
        refreshSelectionRects()
        return true
    }

    private fun selectionExtend(x: Float, y: Float) {
        if (documentHandle == 0L || selBegin < 0) return
        val caret = NativeEpub.caretAt(documentHandle, pageIndex, x - marginX, y - marginY)
        if (caret < 0) return
        if (caret < selBegin) {
            selEnd = selBegin; selBegin = caret
        } else {
            selEnd = caret
        }
        refreshSelectionRects()
    }

    private fun selectionHandle(handle: Int, x: Float, y: Float) {
        if (documentHandle == 0L || selBegin < 0) return
        val caret = NativeEpub.caretAt(documentHandle, pageIndex, x - marginX, y - marginY)
        if (caret < 0) return
        if (handle == 0) selBegin = caret.coerceAtMost(selEnd) else selEnd = caret.coerceAtLeast(selBegin)
        refreshSelectionRects()
    }

    private fun selectionEnd() {
        if (selBegin < 0 || selEnd <= selBegin) return
        val view = page ?: return
        val book = bookHandle
        if (book == 0L) return
        onSentenceReady(NativeEpub.textAround(book, loadedSpine, selBegin, 240))
        view.post {
            val word = NativeEpub.textRange(book, loadedSpine, selBegin, selEnd)
            val sentence = NativeEpub.textAround(book, loadedSpine, selBegin, 240)
            val rects = selectionRects(selBegin, selEnd)
            // Anchor the popup at the selection's last rect (where the
            // WebView's Range.getBoundingClientRect lands for RTL/vertical
            // selections), not the union box which jumps across columns.
            val last = rects.lastOrNull()
            val x = (last?.getOrElse(0) { 0f } ?: 0f) + marginX
            val y = (last?.getOrElse(1) { 0f } ?: 0f) + marginY
            val w = last?.getOrElse(2) { 0f } ?: 0f
            val h = last?.getOrElse(3) { 0f } ?: 0f
            onTextSelected(word, sentence, x, y, w, h)
        }
    }

    fun clearSelection() {
        selBegin = -1; selEnd = -1
        page?.setSelection(emptyList(), null)
    }

    fun highlightSelection(charCount: Int) {
        // Bridge parity: highlight the first charCount chars of the selection.
        if (selBegin >= 0 && charCount > 0) {
            selEnd = selBegin + charCount
            refreshSelectionRects()
        }
    }

    fun selectionRectsJson(charCount: Int, startOffset: Int): String {
        if (documentHandle == 0L) return "[]"
        val begin = if (startOffset >= 0) startOffset else selBegin
        if (begin < 0) return "[]"
        val end = begin + charCount
        val rects = NativeEpub.selectionRects(documentHandle, pageIndex, begin, end)
        val sb = StringBuilder("[")
        var i = 0
        while (i + 3 < rects.size + 1 && i + 3 <= rects.lastIndex) {
            if (i > 0) sb.append(',')
            sb.append('[').append(rects[i]).append(',').append(rects[i + 1]).append(',')
                .append(rects[i + 2]).append(',').append(rects[i + 3]).append(']')
            i += 4
        }
        return sb.append(']').toString()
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
        val start = rects.firstOrNull()
        val end = rects.lastOrNull()
        val handles = if (start != null && end != null) {
            PointF(start.left, (start.top + start.bottom) / 2f) to PointF(end.right, (end.top + end.bottom) / 2f)
        } else null
        view.setSelection(rects, handles)
    }
}

// ─── The page view (gestures ported from the standalone reader) ────────────

private class NativePageView(context: Context) : View(context) {
    interface SelectionListener {
        fun onSelectionStart(x: Float, y: Float): Boolean
        fun onSelectionExtend(x: Float, y: Float)
        fun onSelectionEnd()
        fun onSelectionHandle(handle: Int, x: Float, y: Float)
        fun onSelectionCleared()
    }

    interface TapListener {
        fun onTap(x: Float, y: Float)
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
    private var longPressFired = false
    private var selectionRects: List<RectF> = emptyList()
    private var handles: Pair<PointF, PointF>? = null
    private val selectionPaint = Paint().apply { color = 0x553F7DFF; style = Paint.Style.FILL }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8B5E3C.toInt() }
    private val handleInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    private val handleRadius = resources.displayMetrics.density * 7f
    private val handleTouchRadius = resources.displayMetrics.density * 24f
    private val dragSlop = resources.displayMetrics.density * 3f
    private var lastDragX = 0f
    private var lastDragY = 0f

    /** Set by the session layer: true for vertical-rl paging (page turn on X). */
    var verticalWriting: Boolean = true
    /** Fling distance floor in px, from Chimahon's chapterSwipeDistance. */
    var flingThresholdPx: Int = 96

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            tapListener?.onTap(e.x, e.y)
            performClick()
            return true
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
            // (vertical scroll) is handled by ReaderScreen's WebView choice.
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

    private fun measure() {
        val bmp = bitmap ?: return
        offsetX = (width - bmp.width) * 0.5f
        offsetY = (height - bmp.height) * 0.5f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        measure()
        val old = previousBitmap
        if (old != null && transition < 1f) {
            val shift = width * (1f - transition)
            val oldX = if (transitionForward) offsetX - shift else offsetX + shift
            val newX = if (transitionForward) offsetX + shift else offsetX - shift
            canvas.drawBitmap(old, oldX, offsetY, bitmapPaint)
            canvas.drawBitmap(bmp, newX, offsetY, bitmapPaint)
        } else {
            canvas.drawBitmap(bmp, offsetX, offsetY, bitmapPaint)
        }
        for (rect in selectionRects) canvas.drawRect(rect, selectionPaint)
        handles?.let { (start, end) ->
            drawHandle(canvas, start)
            drawHandle(canvas, end)
        }
    }

    private fun drawHandle(canvas: Canvas, point: PointF) {
        canvas.drawCircle(point.x, point.y, handleRadius, handlePaint)
        canvas.drawCircle(point.x, point.y, handleRadius * 0.45f, handleInnerPaint)
    }

    private fun handleAt(x: Float, y: Float): Int {
        val pair = handles ?: return -1
        val sd = Math.hypot((x - pair.first.x).toDouble(), (y - pair.first.y).toDouble())
        val ed = Math.hypot((x - pair.second.x).toDouble(), (y - pair.second.y).toDouble())
        val sIn = sd <= handleTouchRadius
        val eIn = ed <= handleTouchRadius
        if (!sIn && !eIn) return -1
        return if (sIn && eIn) {
            val projection = (x - (pair.first.x + pair.second.x) * 0.5f) * (pair.second.x - pair.first.x) +
                (y - (pair.first.y + pair.second.y) * 0.5f) * (pair.second.y - pair.first.y)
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
                val handle = handleAt(event.x, event.y)
                if (handle >= 0) {
                    draggingHandle = handle
                    lastDragX = event.x; lastDragY = event.y
                    selectionListener?.onSelectionHandle(handle, event.x, event.y)
                    return true
                }
                if (selectionRects.isNotEmpty()) {
                    selectionListener?.onSelectionCleared()
                    return true
                }
                longPressGate.onDown(event)
            }
            MotionEvent.ACTION_MOVE -> {
                longPressGate.onMove(event)
                if (draggingHandle >= 0) {
                    if (Math.hypot((event.x - lastDragX).toDouble(), (event.y - lastDragY).toDouble()) < dragSlop) return true
                    lastDragX = event.x; lastDragY = event.y
                    selectionListener?.onSelectionHandle(draggingHandle, event.x, event.y)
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
                if (draggingHandle >= 0) {
                    selectionListener?.onSelectionHandle(draggingHandle, event.x, event.y)
                    draggingHandle = -1
                    return true
                }
                if (selecting) {
                    selecting = false
                    longPressFired = false
                    selectionListener?.onSelectionEnd()
                    return true
                }
                // Slow drags are not page turns (fling handles those); only
                // guard the tap path below.
                if (event.eventTime - event.downTime > ViewConfiguration.getLongPressTimeout()) {
                    longPressFired = false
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
                if (selecting) {
                    selecting = false
                    selectionListener?.onSelectionEnd()
                }
                draggingHandle = -1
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
