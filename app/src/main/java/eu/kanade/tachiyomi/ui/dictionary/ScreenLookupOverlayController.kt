package eu.kanade.tachiyomi.ui.dictionary

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import chimahon.DictionaryRepository
import chimahon.MediaInfo
import chimahon.ocr.CropPresets
import chimahon.ocr.OcrLanguage
import chimahon.ocr.history.ScreenOcrHistoryEntry
import chimahon.ocr.history.ScreenOcrHistoryPopup
import chimahon.ocr.history.ScreenOcrHistorySwipe
import eu.kanade.tachiyomi.data.ocr.recognizePage
import eu.kanade.tachiyomi.ui.reader.viewer.OcrLookupPopup
import eu.kanade.tachiyomi.ui.reader.viewer.OcrTextBlock
import eu.kanade.tachiyomi.ui.reader.viewer.extractOcrLookupString
import eu.kanade.tachiyomi.ui.reader.viewer.isLookupStartChar
import eu.kanade.tachiyomi.ui.reader.viewer.orderedFullText
import eu.kanade.tachiyomi.ui.reader.viewer.toOrderedOffset
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.view.setComposeContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.abs
import tachiyomi.core.common.i18n.stringResource as contextStringResource

private const val HISTORY_SWIPE_THRESHOLD_DP = 48

private data class NormalizedRegion(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

private class HistoryPage(
    val image: Bitmap,
    val blocks: List<OcrTextBlock>,
    val label: String,
    val onSwipe: (ScreenOcrHistorySwipe) -> Unit,
)

private sealed interface OverlayContent {
    class Lookup(
        val screenshot: Bitmap,
        val onOcrCompleted: ((List<OcrTextBlock>) -> Unit)?,
    ) : OverlayContent

    class History(
        val entries: List<ScreenOcrHistoryEntry>,
        val lastOpenedId: Long?,
        val onSelect: (ScreenOcrHistoryEntry) -> Unit,
    ) : OverlayContent

    class HistoryEntry(val page: HistoryPage) : OverlayContent
}

internal class ScreenLookupOverlayController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onDismiss: () -> Unit,
) {
    private var overlayView: ComposeView? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private val activeProfileState = mutableStateOf<chimahon.anki.AnkiProfile?>(null)
    private var overlayBackHandler: (() -> Boolean)? = null
    private var overlayBackCallback: Any? = null
    private val content = mutableStateOf<OverlayContent?>(null)
    private var historyGridState = LazyGridState()
    private val lookupWarmupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lookupWarmupJob: Job? = null

    val isShowing: Boolean
        get() = overlayView != null

    val isHistoryGridShowing: Boolean
        get() = content.value is OverlayContent.History

    val isHistoryEntryShowing: Boolean
        get() = content.value is OverlayContent.HistoryEntry

    val isHistoryShowing: Boolean
        get() = content.value is OverlayContent.History || content.value is OverlayContent.HistoryEntry

    fun show(
        nextScreenshot: Bitmap,
        onOcrCompleted: ((List<OcrTextBlock>) -> Unit)? = null,
    ): Boolean = showContent(OverlayContent.Lookup(nextScreenshot, onOcrCompleted))

    fun showHistory(
        entries: List<ScreenOcrHistoryEntry>,
        lastOpenedId: Long?,
        onSelect: (ScreenOcrHistoryEntry) -> Unit,
    ): Boolean = showContent(OverlayContent.History(entries, lastOpenedId, onSelect))

    fun showHistoryEntry(
        image: Bitmap,
        blocks: List<OcrTextBlock>,
        label: String,
        onSwipe: (ScreenOcrHistorySwipe) -> Unit,
    ): Boolean = showContent(OverlayContent.HistoryEntry(HistoryPage(image, blocks, label, onSwipe)))

    private fun showContent(next: OverlayContent): Boolean {
        val profile = activeProfile()
        activeProfileState.value = profile
        warmUp(profile)

        val existing = overlayView
        if (existing != null) {
            overlayBackHandler = null
            content.value = next
            return false
        }

        val owner = OverlayLifecycleOwner().also {
            it.performCreate()
            it.performStart()
            it.performResume()
        }
        lifecycleOwner = owner

        val view = ComposeView(context).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) {
                        handleBack()
                    }
                    true
                } else {
                    false
                }
            }
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setComposeContent {
                OverlayContentHost(
                    contentState = content,
                    activeProfile = activeProfileState.value ?: profile,
                    onClose = { dismiss() },
                    onBack = { overlayBackHandler = it },
                    gridState = historyGridState,
                )
            }
        }

        val params = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            } else {
                @Suppress("DEPRECATION")
                flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            }
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        content.value = next
        windowManager.addView(view, params)
        overlayView = view
        view.requestFocus()
        registerBackCallback(view)
        return true
    }

    private fun activeProfile(): chimahon.anki.AnkiProfile {
        return Injekt.get<DictionaryPreferences>().profileStore.getActiveProfile()
    }

    private fun warmUp(profile: chimahon.anki.AnkiProfile) {
        lookupWarmupJob?.cancel()
        lookupWarmupJob = lookupWarmupScope.launch {
            Injekt.get<DictionaryRepository>().warmUp(getDictionaryPaths(context, profile), profile.id)
        }
    }

    fun dismiss() {
        dismiss(notify = true)
    }

    private fun dismiss(notify: Boolean) {
        overlayView?.let { view ->
            unregisterBackCallback(view)
            runCatching { windowManager.removeView(view) }
        }
        overlayView = null
        overlayBackHandler = null
        content.value = null
        lifecycleOwner?.performDestroy()
        lifecycleOwner = null
        if (notify) {
            historyGridState = LazyGridState()
            onDismiss()
        }
    }

    fun release() {
        dismiss(notify = false)
        lookupWarmupJob?.cancel()
        lookupWarmupJob = null
        activeProfileState.value = null
    }

    private fun handleBack() {
        if (overlayBackHandler?.invoke() != true) {
            dismiss()
        }
    }

    private fun registerBackCallback(view: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val callback = OnBackInvokedCallback { handleBack() }
        overlayBackCallback = callback
        view.findOnBackInvokedDispatcher()
            ?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
    }

    private fun unregisterBackCallback(view: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        (overlayBackCallback as? OnBackInvokedCallback)?.let { callback ->
            view.findOnBackInvokedDispatcher()
                ?.unregisterOnBackInvokedCallback(callback)
        }
        overlayBackCallback = null
    }
}

private class OverlayLifecycleOwner :
    LifecycleOwner,
    SavedStateRegistryOwner,
    ViewModelStoreOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    override val lifecycle: Lifecycle = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry = savedStateController.savedStateRegistry
    override val viewModelStore: ViewModelStore = store

    fun performCreate() {
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    fun performStart() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
    }

    fun performResume() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun performDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }
}

@Composable
private fun OverlayContentHost(
    contentState: State<OverlayContent?>,
    activeProfile: chimahon.anki.AnkiProfile,
    onClose: () -> Unit,
    onBack: ((() -> Boolean) -> Unit)?,
    gridState: LazyGridState,
) {
    when (val content = contentState.value) {
        is OverlayContent.Lookup -> {
            DisposableEffect(content) {
                onDispose { content.screenshot.recycleIfNeeded() }
            }
            val regionSelect = remember(content) {
                Injekt.get<DictionaryPreferences>().screenLookupRegionSelect().get()
            }
            ScreenLookupOverlay(
                screenshot = content.screenshot,
                activeProfile = activeProfile,
                onClose = onClose,
                onBack = onBack,
                onOcrCompleted = content.onOcrCompleted,
                initialRegionSelect = regionSelect,
            )
        }
        is OverlayContent.History -> {
            ScreenOcrHistoryPopup(
                entries = content.entries,
                lastOpenedId = content.lastOpenedId,
                onSelect = content.onSelect,
                onClose = onClose,
                gridState = gridState,
            )
        }
        is OverlayContent.HistoryEntry -> {
            DisposableEffect(content) {
                onDispose { content.page.image.recycleIfNeeded() }
            }
            ScreenLookupOverlay(
                screenshot = content.page.image,
                activeProfile = activeProfile,
                onClose = onClose,
                onBack = onBack,
                initialBlocks = content.page.blocks,
                displayImage = content.page.image,
                historyLabel = content.page.label,
                onHistorySwipe = content.page.onSwipe,
            )
        }
        null -> Unit
    }
}

private fun Bitmap.recycleIfNeeded() {
    if (!isRecycled) recycle()
}

private fun OcrTextBlock.remapFromCrop(
    ox: Float,
    oy: Float,
    sx: Float,
    sy: Float,
): OcrTextBlock {
    fun remapX(v: Float) = (ox + v * sx).coerceIn(0f, 1f)
    fun remapY(v: Float) = (oy + v * sy).coerceIn(0f, 1f)
    return copy(
        xmin = remapX(xmin),
        ymin = remapY(ymin),
        xmax = remapX(xmax),
        ymax = remapY(ymax),
        lineGeometries = lineGeometries?.map { line ->
            line.copy(
                xmin = remapX(line.xmin),
                ymin = remapY(line.ymin),
                xmax = remapX(line.xmax),
                ymax = remapY(line.ymax),
            )
        },
    )
}

@Composable
internal fun ScreenLookupOverlay(
    screenshot: Bitmap,
    activeProfile: chimahon.anki.AnkiProfile,
    onClose: () -> Unit,
    onBack: ((() -> Boolean) -> Unit)? = null,
    initialBlocks: List<OcrTextBlock>? = null,
    displayImage: Bitmap? = null,
    historyLabel: String? = null,
    onHistorySwipe: ((ScreenOcrHistorySwipe) -> Unit)? = null,
    onOcrCompleted: ((List<OcrTextBlock>) -> Unit)? = null,
    initialRegionSelect: Boolean = false,
    type: String = "screen",
    mediaInfo: MediaInfo? = null,
    titleId: String? = null,
    onRequestSentenceAudio: (suspend () -> ByteArray?)? = null,
) {
    val context = LocalContext.current
    val localDensity = LocalDensity.current
    val repository = remember { Injekt.get<DictionaryRepository>() }
    val dictionaryPreferences = remember { Injekt.get<DictionaryPreferences>() }
    val overlayPreference = remember { dictionaryPreferences.showScreenLookupOverlay() }
    val showOverlay by overlayPreference.collectAsState()
    val boxScaleX = dictionaryPreferences.ocrBoxScaleX().get()
    val boxScaleY = dictionaryPreferences.ocrBoxScaleY().get()
    val currentOnOcrCompleted by rememberUpdatedState(onOcrCompleted)
    val currentOnHistorySwipe by rememberUpdatedState(onHistorySwipe)

    var matchedCharCount by remember(screenshot) { mutableIntStateOf(0) }
    var matchOffset by remember(screenshot) { mutableIntStateOf(0) }
    var blocks by remember(screenshot) { mutableStateOf(initialBlocks ?: emptyList()) }
    var isLoading by remember(screenshot) { mutableStateOf(initialBlocks == null) }
    var error by remember(screenshot) { mutableStateOf<String?>(null) }
    var selection by remember(screenshot) { mutableStateOf<OcrSelection?>(null) }
    var selectionPanel by remember(screenshot) { mutableStateOf<OcrSelectionPanelState?>(null) }
    var lookupNonce by remember(screenshot) { mutableIntStateOf(0) }
    var awaitingRegion by remember(screenshot, initialBlocks) {
        mutableStateOf(initialRegionSelect && initialBlocks == null)
    }
    var selectedRegion by remember(screenshot, initialBlocks) {
        mutableStateOf<NormalizedRegion?>(null)
    }
    var dragStart by remember(screenshot, initialBlocks) { mutableStateOf<Offset?>(null) }
    var dragCurrent by remember(screenshot, initialBlocks) { mutableStateOf<Offset?>(null) }

    val canSwipeHistory = displayImage != null && selection == null && selectionPanel == null && onHistorySwipe != null
    val historySwipeThreshold = with(localDensity) { HISTORY_SWIPE_THRESHOLD_DP.dp.toPx() }

    SideEffect {
        onBack?.invoke {
            when {
                awaitingRegion -> onClose()
                selectionPanel != null -> selectionPanel = null
                selection != null -> selection = null
                else -> onClose()
            }
            true
        }
    }

    LaunchedEffect(screenshot, activeProfile.languageCode, initialBlocks, awaitingRegion, selectedRegion) {
        if (initialBlocks != null) {
            blocks = initialBlocks
            isLoading = false
            error = null
            return@LaunchedEffect
        }

        if (awaitingRegion) {
            isLoading = false
            error = null
            return@LaunchedEffect
        }

        isLoading = true
        error = null
        blocks = emptyList()
        val language = OcrLanguage.entries.find {
            it.bcp47.equals(activeProfile.languageCode, ignoreCase = true)
        } ?: OcrLanguage.JAPANESE

        val region = selectedRegion
        val fullWidth = screenshot.width
        val fullHeight = screenshot.height
        var cropLeft = 0
        var cropTop = 0
        var cropW = fullWidth
        var cropH = fullHeight
        val cropped: Bitmap? = if (region != null) {
            if (screenshot.isRecycled || fullWidth <= 0 || fullHeight <= 0) {
                return@LaunchedEffect
            }
            cropLeft = (region.left * fullWidth).toInt().coerceIn(0, fullWidth - 1)
            cropTop = (region.top * fullHeight).toInt().coerceIn(0, fullHeight - 1)
            val cropRight = (region.right * fullWidth).toInt().coerceIn(cropLeft + 1, fullWidth)
            val cropBottom = (region.bottom * fullHeight).toInt().coerceIn(cropTop + 1, fullHeight)
            cropW = (cropRight - cropLeft).coerceAtLeast(1)
            cropH = (cropBottom - cropTop).coerceAtLeast(1)
            Bitmap.createBitmap(screenshot, cropLeft, cropTop, cropW, cropH)
        } else {
            null
        }

        try {
            runCatching {
                withContext(Dispatchers.Default) {
                    if (cropped != null) {
                        val ox = cropLeft.toFloat() / fullWidth
                        val oy = cropTop.toFloat() / fullHeight
                        val sx = cropW.toFloat() / fullWidth
                        val sy = cropH.toFloat() / fullHeight
                        recognizePage(cropped, language)
                            .toScreenLookupBlocks(language.bcp47)
                            .map { it.remapFromCrop(ox, oy, sx, sy) }
                    } else {
                        recognizePage(screenshot, language)
                            .toScreenLookupBlocks(language.bcp47)
                    }
                }
            }.onSuccess {
                blocks = it
                currentOnOcrCompleted?.invoke(it)
                if (it.isEmpty()) {
                    error = context.contextStringResource(MR.strings.screen_lookup_no_text)
                }
            }.onFailure {
                error = it.message ?: context.contextStringResource(MR.strings.screen_lookup_capture_failed)
            }
        } finally {
            if (cropped != null && cropped !== screenshot && !cropped.isRecycled) cropped.recycle()
        }
        isLoading = false
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(canSwipeHistory, screenshot, historySwipeThreshold) {
                if (!canSwipeHistory) return@pointerInput
                val onSwipe = currentOnHistorySwipe ?: return@pointerInput
                var distance = 0f
                var triggered = false
                detectHorizontalDragGestures(
                    onDragStart = {
                        distance = 0f
                        triggered = false
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        if (triggered) return@detectHorizontalDragGestures
                        distance += dragAmount
                        if (abs(distance) >= historySwipeThreshold) {
                            triggered = true
                            change.consume()
                            onSwipe(
                                if (distance < 0f) {
                                    ScreenOcrHistorySwipe.OLDER
                                } else {
                                    ScreenOcrHistorySwipe.NEWER
                                },
                            )
                        }
                    },
                    onDragEnd = {
                        distance = 0f
                        triggered = false
                    },
                    onDragCancel = {
                        distance = 0f
                        triggered = false
                    },
                )
            },
    ) {
        val widthPx = with(localDensity) { maxWidth.toPx() }
        val heightPx = with(localDensity) { maxHeight.toPx() }
        val fittedRect = remember(displayImage, widthPx, heightPx) {
            displayImage?.let { fitImageRect(it.width, it.height, widthPx, heightPx) }
        }
        val canvasBlocks = remember(blocks, fittedRect, widthPx, heightPx) {
            if (fittedRect != null) {
                remapBlocksToCanvas(blocks, fittedRect, widthPx, heightPx)
            } else {
                blocks
            }
        }

        LaunchedEffect(widthPx, heightPx) {
            selection = null
            selectionPanel = null
            matchedCharCount = 0
            matchOffset = 0
        }

        if (displayImage != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
            )
            Image(
                bitmap = remember(displayImage) { displayImage.asImageBitmap() },
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (awaitingRegion) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(awaitingRegion) {
                        if (!awaitingRegion) return@pointerInput
                        val minDragPx = 24.dp.toPx()
                        val canvasWidth = size.width.toFloat()
                        val canvasHeight = size.height.toFloat()
                        var start = Offset.Zero
                        var end = Offset.Zero
                        detectDragGestures(
                            onDragStart = { offset ->
                                start = offset
                                end = offset
                                dragStart = offset
                                dragCurrent = offset
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                end = change.position
                                dragCurrent = end
                            },
                            onDragEnd = {
                                val dx = abs(end.x - start.x)
                                val dy = abs(end.y - start.y)
                                if (dx >= minDragPx && dy >= minDragPx && canvasWidth > 0f && canvasHeight > 0f) {
                                    val left = (minOf(start.x, end.x) / canvasWidth).coerceIn(0f, 1f)
                                    val top = (minOf(start.y, end.y) / canvasHeight).coerceIn(0f, 1f)
                                    val right = (maxOf(start.x, end.x) / canvasWidth).coerceIn(0f, 1f)
                                    val bottom = (maxOf(start.y, end.y) / canvasHeight).coerceIn(0f, 1f)
                                    selectedRegion = NormalizedRegion(left, top, right, bottom)
                                    awaitingRegion = false
                                }
                                dragStart = null
                                dragCurrent = null
                            },
                            onDragCancel = {
                                dragStart = null
                                dragCurrent = null
                            },
                        )
                    },
            ) {
                val scrim = Color.Black.copy(alpha = 0.4f)
                val start = dragStart
                val current = dragCurrent
                if (start == null || current == null) {
                    drawRect(color = scrim, size = size)
                } else {
                    val left = minOf(start.x, current.x).coerceIn(0f, size.width)
                    val right = maxOf(start.x, current.x).coerceIn(0f, size.width)
                    val top = minOf(start.y, current.y).coerceIn(0f, size.height)
                    val bottom = maxOf(start.y, current.y).coerceIn(0f, size.height)
                    drawRect(scrim, Offset(0f, 0f), Size(size.width, top))
                    drawRect(scrim, Offset(0f, bottom), Size(size.width, size.height - bottom))
                    drawRect(scrim, Offset(0f, top), Size(left, bottom - top))
                    drawRect(scrim, Offset(right, top), Size(size.width - right, bottom - top))
                    drawRect(
                        color = Color.White,
                        topLeft = Offset(left, top),
                        size = Size(right - left, bottom - top),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }

            Surface(
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 16.dp),
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 3.dp,
            ) {
                Text(
                    text = "Drag to select an area",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }

            Row(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = {
                        dragStart = null
                        dragCurrent = null
                        selectedRegion = null
                        awaitingRegion = false
                    },
                ) {
                    Text("Full screen")
                }
                FilledTonalButton(
                    onClick = onClose,
                ) {
                    Text("Cancel")
                }
            }
        }

        if (!awaitingRegion) {
            OcrBlockCanvas(
                blocks = canvasBlocks,
                showBoxes = displayImage != null || showOverlay,
                boxScaleX = boxScaleX,
                boxScaleY = boxScaleY,
                activeBlock = selection?.block,
                activeMatchCount = matchedCharCount,
                activeMatchOffset = matchOffset,
                selection = selection,
                onBlockTapped = { tapped, tapX, tapY ->
                    selectionPanel = null
                    val lineHit = tapped.screenLookupLineHit(tapX, tapY, widthPx, heightPx)
                    val charOffset = tapped.toOrderedOffset(tapped.screenLookupCharOffset(tapX, tapY, widthPx, heightPx))
                    val text = tapped.orderedFullText
                    if (selection?.block == tapped && selection?.sentenceOffset == charOffset) {
                        selection = null
                        matchedCharCount = 0
                        matchOffset = 0
                    } else if (charOffset in text.indices && isLookupStartChar(text[charOffset])) {
                        val lookupString = extractOcrLookupString(text, charOffset)
                        if (lookupString.isNotBlank()) {
                            val anchorGeo = lineHit?.let { tapped.lineGeometries?.getOrNull(it.value) }
                            val anchorMinX = anchorGeo?.xmin ?: tapped.xmin
                            val anchorMinY = anchorGeo?.ymin ?: tapped.ymin
                            val anchorMaxX = anchorGeo?.xmax ?: tapped.xmax
                            val anchorMaxY = anchorGeo?.ymax ?: tapped.ymax
                            lookupNonce++
                            matchedCharCount = 0
                            matchOffset = 0
                            selection = OcrSelection(
                                block = tapped,
                                lookupString = lookupString,
                                sentence = text,
                                sentenceOffset = charOffset,
                                anchorX = anchorMinX * widthPx,
                                anchorY = anchorMinY * heightPx,
                                anchorWidth = (anchorMaxX - anchorMinX) * widthPx,
                                anchorHeight = (anchorMaxY - anchorMinY) * heightPx,
                            )
                        } else {
                            selection = null
                        }
                    } else {
                        selection = null
                    }
                },
                onEmptyTap = {
                    selection = null
                    selectionPanel = null
                },
                onBlockLongPressed = { tapped, ax, ay, aw, ah ->
                    val text = tapped.orderedFullText
                    if (text.isNotBlank()) {
                        selection = null
                        selectionPanel = OcrSelectionPanelState(text, ax, ay, aw, ah)
                    }
                },
            )
        }

        selectionPanel?.let { panel ->
            OcrSelectionPanel(
                state = panel,
                onDismiss = { selectionPanel = null },
                isScreenCoordinates = false,
            )
        }

        if (!awaitingRegion) {
            OcrStatusOverlay(
                isLoading = isLoading,
                error = error,
                loadingText = stringResource(MR.strings.screen_lookup_finding_text),
                modifier = Modifier.align(Alignment.Center),
            )
        }

        if (displayImage == null) {
            if (!awaitingRegion) {
                FilledTonalIconButton(
                    onClick = { overlayPreference.set(!showOverlay) },
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 16.dp),
                ) {
                    Icon(
                        imageVector = if (showOverlay) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (showOverlay) "Hide OCR overlay" else "Show OCR overlay",
                    )
                }
            }
        } else if (historyLabel != null) {
            Surface(
                modifier = Modifier.align(Alignment.TopStart).padding(top = 16.dp, start = 16.dp),
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 3.dp,
            ) {
                Text(
                    text = historyLabel,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        val selected = selection
        val cropMode = activeProfile.ankiCropMode
        val cropPresetKey = activeProfile.ankiCropPreset
        val cropPreset = chimahon.ocr.CropPresets.aspectByKey(cropPresetKey)

        if (selected != null) {
            val fitted = fittedRect
            val cropAnchorX: Float
            val cropAnchorY: Float
            val cropAnchorWidth: Float
            val cropAnchorHeight: Float
            if (displayImage != null && fitted != null && fitted.width > 0f && fitted.height > 0f) {
                val scaleX = screenshot.width / fitted.width
                val scaleY = screenshot.height / fitted.height
                cropAnchorX = (selected.anchorX - fitted.left) * scaleX
                cropAnchorY = (selected.anchorY - fitted.top) * scaleY
                cropAnchorWidth = selected.anchorWidth * scaleX
                cropAnchorHeight = selected.anchorHeight * scaleY
            } else {
                cropAnchorX = selected.anchorX
                cropAnchorY = selected.anchorY
                cropAnchorWidth = selected.anchorWidth
                cropAnchorHeight = selected.anchorHeight
            }

            val (popupScreenshot, popupOnRequestScreenshot) = if (cropMode == "no_screenshot") {
                null to null
            } else if (cropPreset != null) {
                val cropped = cropAroundAnchor(
                    bitmap = screenshot,
                    anchorX = cropAnchorX,
                    anchorY = cropAnchorY,
                    anchorWidth = cropAnchorWidth,
                    anchorHeight = cropAnchorHeight,
                    aspectX = cropPreset.x,
                    aspectY = cropPreset.y,
                )
                cropped to { cropped }
            } else {
                screenshot to { screenshot }
            }

            key(selected.lookupString, lookupNonce) {
                OcrLookupPopup(
                    visible = true,
                    lookupString = selected.lookupString,
                    fullText = selected.sentence,
                    charOffset = selected.sentenceOffset,
                    onDismiss = { selection = null },
                    repository = repository,
                    anchorX = selected.anchorX,
                    anchorY = selected.anchorY,
                    anchorWidth = selected.anchorWidth,
                    anchorHeight = selected.anchorHeight,
                    isVertical = selected.block.vertical,
                    activeProfile = activeProfile,
                    type = type,
                    mediaInfo = mediaInfo,
                    screenshot = popupScreenshot,
                    onRequestScreenshot = popupOnRequestScreenshot,
                    onRequestSentenceAudio = onRequestSentenceAudio,
                    usePopup = false,
                    titleId = titleId,
                    onTermMatched = { count, off ->
                        matchedCharCount = count
                        matchOffset = off
                    },
                )
            }
        }
    }
}
