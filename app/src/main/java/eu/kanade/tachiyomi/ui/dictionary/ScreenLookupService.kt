package eu.kanade.tachiyomi.ui.dictionary

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import chimahon.ocr.LiveViewport
import chimahon.ocr.ScreenLookupButtonLayout
import chimahon.ocr.history.SCREEN_OCR_HISTORY_DEFAULT_LIMIT
import chimahon.ocr.history.SCREEN_OCR_HISTORY_MAX_LIMIT
import chimahon.ocr.history.SCREEN_OCR_HISTORY_MIN_LIMIT
import chimahon.ocr.history.ScreenOcrHistoryEntry
import chimahon.ocr.history.ScreenOcrHistoryImage
import chimahon.ocr.history.ScreenOcrHistoryStore
import chimahon.ocr.history.ScreenOcrHistorySwipe
import chimahon.ocr.history.decodePreview
import chimahon.ocr.history.targetIndex
import chimahon.ocr.history.toScreenOcrHistoryImage
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.data.ocr.recognizePage
import eu.kanade.tachiyomi.util.system.notificationBuilder
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object ScreenLookupServiceState {
    var live = false
    val isRunning = MutableStateFlow(false)
    var isEntryInProgress = false
}

private class HistoryViewer(
    val entries: List<ScreenOcrHistoryEntry>,
    var index: Int,
)

private data class SilentCaptureRequest(
    val bitmap: Bitmap,
    val generation: Int,
)

class ScreenLookupService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    @Volatile private var imageReader: ImageReader? = null
    @Volatile private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var virtualDisplaySize: CaptureSize? = null
    private var lastCaptureError: String? = null
    private var floatingButton: View? = null
    private var floatingButtonParams: WindowManager.LayoutParams? = null
    private var silentButton: View? = null
    private var buttonLayout: ScreenLookupButtonLayout? = null
    private var captureJob: Job? = null
    private var live: LiveReadingSession? = null
    private var liveMode = false
    private var liveMessage: String? = null
    private var liveProgress: Int? = null
    private var resizeCheck: Runnable? = null
    private var overlayController: ScreenLookupOverlayController? = null
    private val historyStore = ScreenOcrHistoryStore()
    private var historyPreferencesJob: Job? = null
    private var historyViewer: HistoryViewer? = null
    private var historyViewerJob: Job? = null
    private val silentCaptureChannel = Channel<SilentCaptureRequest>(capacity = MAX_PENDING_SILENT_CAPTURES)
    private var silentCaptureWorkerJob: Job? = null
    @Volatile private var historyEnabled = false

    /** Bumped when history is disabled, so captures already in flight are dropped. */
    @Volatile private var historyGeneration = 0

    @Volatile private var historyLimit = SCREEN_OCR_HISTORY_DEFAULT_LIMIT
    private val closeSystemDialogsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                live?.stop()
            } else if (Intent.ACTION_CLOSE_SYSTEM_DIALOGS == intent.action) {
                overlayController?.dismiss()
            }
        }
    }
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            clampFloatingButton()
            if (live != null && captureSize() != virtualDisplaySize) {
                overlayController?.dismiss()
                resizeVirtualDisplay(captureSize())
            }
        }
    }
    private val windowManager: WindowManager
        get() = getSystemService()!!

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this,
            closeSystemDialogsReceiver,
            IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS).apply { addAction(Intent.ACTION_SCREEN_OFF) },
            ContextCompat.RECEIVER_EXPORTED,
        )
        runCatching {
            getSystemService<DisplayManager>()?.registerDisplayListener(displayListener, mainHandler)
        }
        observeHistoryPreferences()
    }

    private fun observeHistoryPreferences() {
        val preferences = runCatching { Injekt.get<DictionaryPreferences>() }.getOrNull() ?: return
        historyEnabled = preferences.ocrHistoryEnabled().get()
        historyLimit = preferences.ocrHistoryLimit().get().coerceIn(SCREEN_OCR_HISTORY_MIN_LIMIT, SCREEN_OCR_HISTORY_MAX_LIMIT)
        historyStore.setLimit(historyLimit)

        historyPreferencesJob = scope.launch {
            combine(
                preferences.ocrHistoryEnabled().changes(),
                preferences.ocrHistoryLimit().changes(),
            ) { enabled, limit -> enabled to limit }
                .collect { (enabled, limit) ->
                    historyEnabled = enabled
                    setSilentButtonVisible(enabled)
                    historyLimit = limit.coerceIn(SCREEN_OCR_HISTORY_MIN_LIMIT, SCREEN_OCR_HISTORY_MAX_LIMIT)
                    if (enabled) {
                        historyStore.setLimit(historyLimit)
                    } else {
                        historyGeneration++
                        clearPendingSilentCaptures()
                        historyViewerJob?.cancel()
                        historyViewer = null
                        historyStore.clear()
                        if (overlayController?.isHistoryShowing == true) {
                            overlayController?.dismiss()
                        }
                    }
                }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val resultData = intent.getProjectionIntent()
                if (resultCode == 0 || resultData == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, this.stringResource(MR.strings.screen_lookup_overlay_required), Toast.LENGTH_LONG).show()
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (projection != null) return START_NOT_STICKY
                liveMode = intent.getBooleanExtra(ScreenLookupPermissionActivity.LIVE, false)
                startLookupForeground()
                if (!startProjection(resultCode, resultData)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (liveMode) {
                    val touch = LiveTouchService.connected
                    if (touch == null) {
                        updateLiveStatus(R.string.live_failed)
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    live = LiveReadingSession(touch, ensureOverlayController(), ::updateLiveStatus) { stopSelf() }
                    live?.start(checkNotNull(imageReader), checkNotNull(virtualDisplaySize).viewport())
                } else {
                    showFloatingButton()
                }
                ScreenLookupServiceState.live = liveMode
                ScreenLookupServiceState.isRunning.value = true
                ScreenLookupTileService.requestUpdate(this)
            }
            ACTION_CAPTURE -> if (!liveMode) captureFromButton()
            ACTION_SHOW_BUTTON -> if (!liveMode) setFloatingButtonVisible(true)
            ACTION_STOP -> live?.stop() ?: stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        resizeCheck?.let(mainHandler::removeCallbacks)
        live?.stop()
        live = null
        runCatching { getSystemService<DisplayManager>()?.unregisterDisplayListener(displayListener) }
        runCatching { unregisterReceiver(closeSystemDialogsReceiver) }
        captureJob?.cancel()
        clearPendingSilentCaptures()
        silentCaptureChannel.close()
        historyPreferencesJob?.cancel()
        historyPreferencesJob = null
        historyViewerJob?.cancel()
        historyViewerJob = null
        historyViewer = null
        historyStore.clear()
        overlayController?.release()
        overlayController = null
        scope.cancel()
        removeFloatingButton()
        releaseProjection()
        ScreenLookupServiceState.live = false
        ScreenLookupServiceState.isRunning.value = false
        ScreenLookupTileService.requestUpdate(this)
        super.onDestroy()
    }

    private fun startLookupForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateLiveStatus(message: Int, progress: Int? = null) {
        liveMessage = getString(message)
        liveProgress = progress
        getSystemService(android.app.NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, ScreenLookupService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return notificationBuilder(Notifications.CHANNEL_COMMON) {
            setSmallIcon(R.drawable.ic_chimahon)
            setContentTitle(
                if (liveMode) this@ScreenLookupService.getString(R.string.live_reading_title)
                else this@ScreenLookupService.stringResource(MR.strings.screen_lookup_notification_title),
            )
            setContentText(
                if (liveMode) liveMessage ?: this@ScreenLookupService.getString(R.string.live_loading)
                else this@ScreenLookupService.stringResource(MR.strings.screen_lookup_notification_text),
            )
            setOnlyAlertOnce(true)
            liveProgress?.let { setProgress(100, it, false) }
            setOngoing(true)
            setShowWhen(false)
            setCategory(NotificationCompat.CATEGORY_SERVICE)
            setPriority(NotificationCompat.PRIORITY_LOW)
            addAction(
                R.drawable.ic_close_24dp,
                this@ScreenLookupService.stringResource(MR.strings.action_stop),
                stopIntent,
            )
        }.build()
    }

    private fun startProjection(resultCode: Int, resultData: Intent): Boolean {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, this.stringResource(MR.strings.screen_lookup_overlay_required), Toast.LENGTH_LONG).show()
            return false
        }
        if (projection != null) return true

        val manager = getSystemService<MediaProjectionManager>() ?: return false
        val nextProjection = runCatching { manager.getMediaProjection(resultCode, resultData) }
            .onFailure { logcat(LogPriority.ERROR, it) { "Failed to start media projection" } }
            .getOrNull()
            ?: return false

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                scope.launch { stopSelf() }
            }

            // Never create a second virtual display from a projection token. Ignore
            // duplicate setup callbacks and reject unmappable single-app captures.
            override fun onCapturedContentResize(width: Int, height: Int) {
                if (!liveMode) return
                resizeCheck?.let(mainHandler::removeCallbacks)
                resizeCheck = Runnable {
                    if (projection !== nextProjection) return@Runnable
                    val size = captureSize()
                    if (!captureMatchesDisplay(width, height, size.width, size.height)) {
                        live?.stop()
                        stopSelf()
                    } else if (virtualDisplay != null && size != virtualDisplaySize) {
                        overlayController?.dismiss()
                        resizeVirtualDisplay(size)
                    }
                }.also { mainHandler.postDelayed(it, 350) }
            }
        }
        nextProjection.registerCallback(callback, mainHandler)
        projection = nextProjection
        projectionCallback = callback
        return ensureVirtualDisplay()
    }

    private fun ensureVirtualDisplay(): Boolean {
        val mediaProjection = projection ?: return false
        val size = captureSize()
        if (virtualDisplay != null && imageReader != null) {
            if (virtualDisplaySize != size) resizeVirtualDisplay(size)
            return true
        }

        // Allocate reader before createVirtualDisplay so its surface is ready.
        // Only assign imageReader/virtualDisplay after both succeed — mirrors
        // PlayTranslate's pattern of not storing state until the VD is live.
        val buffer = size.bufferSize()
        val reader = ImageReader.newInstance(buffer.width, buffer.height, PixelFormat.RGBA_8888, if (liveMode) 3 else 2)
        virtualDisplaySize = size
        val vd = runCatching {
            mediaProjection.createVirtualDisplay(
                "ChimahonScreenLookup",
                buffer.width,
                buffer.height,
                resources.configuration.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                mainHandler,
            )
        }.onFailure { e ->
            logcat(LogPriority.ERROR, e) { "Failed to create screen lookup virtual display" }
            reader.close()
        }.getOrNull() ?: return false
        imageReader = reader
        virtualDisplay = vd
        return true
    }

    private fun resizeVirtualDisplay(size: CaptureSize) {
        val display = virtualDisplay ?: return
        val oldReader = imageReader
        val buffer = size.bufferSize()
        val newReader = ImageReader.newInstance(buffer.width, buffer.height, PixelFormat.RGBA_8888, if (liveMode) 3 else 2)

        try {
            display.resize(buffer.width, buffer.height, resources.configuration.densityDpi)
            display.setSurface(newReader.surface)
        } catch (e: Exception) {
            newReader.close()
            logcat(LogPriority.ERROR, e) { "VirtualDisplay resize failed" }
            live?.stop()
            releaseProjection()
            return
        }

        imageReader = newReader
        virtualDisplaySize = size
        live?.attach(newReader, size.viewport())
        if (oldReader != null) mainHandler.postDelayed({ oldReader.close() }, 500)
    }

    private fun captureFromButton() {
        if (overlayController?.isShowing == true) {
            overlayController?.dismiss()
            return
        }
        if (captureJob?.isActive == true) return

        captureJob = scope.launch {
            // Hide button so it isn't burned into the screenshot.
            setFloatingButtonVisible(false)
            try {
                val bitmap = captureWithProjection()
                if (bitmap == null) {
                    toastCaptureFailed()
                    return@launch
                }
                val historyImage = if (historyEnabled) {
                    withContext(Dispatchers.Default) {
                        runCatching { bitmap.toScreenOcrHistoryImage() }.getOrNull()
                    }
                } else {
                    null
                }
                showLookupOverlay(bitmap, historyImage)
            } finally {
                setFloatingButtonVisible(true)
            }
        }
    }

    private fun captureSilentlyFromButton() {
        if (!historyEnabled || captureJob?.isActive == true) return
        if (overlayController?.isShowing == true) {
            overlayController?.dismiss()
        }
        val generation = historyGeneration

        captureJob = scope.launch {
            // Hide the buttons so they aren't burned into the screenshot.
            setFloatingButtonVisible(false)
            val bitmap = try {
                captureWithProjection()
            } finally {
                setFloatingButtonVisible(true)
            }
            if (bitmap == null) {
                logcat(LogPriority.WARN) {
                    "Silent screen lookup capture failed: ${lastCaptureError ?: "unknown error"}"
                }
                return@launch
            }
            if (!historyEnabled || historyGeneration != generation) {
                if (!bitmap.isRecycled) bitmap.recycle()
                return@launch
            }
            ensureSilentCaptureWorker()
            if (silentCaptureChannel.trySend(SilentCaptureRequest(bitmap, generation)).isFailure) {
                if (!bitmap.isRecycled) bitmap.recycle()
                logcat(LogPriority.WARN) { "Dropped silent screen lookup capture: OCR queue full" }
            }
        }
    }

    private fun ensureSilentCaptureWorker() {
        if (silentCaptureWorkerJob?.isActive == true) return
        silentCaptureWorkerJob = scope.launch {
            for (request in silentCaptureChannel) {
                saveSilentCapture(request.bitmap, request.generation)
            }
        }
    }

    private fun clearPendingSilentCaptures() {
        silentCaptureWorkerJob?.cancel()
        silentCaptureWorkerJob = null
        while (true) {
            val pending = silentCaptureChannel.tryReceive().getOrNull() ?: break
            if (!pending.bitmap.isRecycled) pending.bitmap.recycle()
        }
    }

    private suspend fun saveSilentCapture(bitmap: Bitmap, generation: Int) {
        try {
            if (!historyEnabled || historyGeneration != generation) return
            val language = resolveOcrLanguage(
                Injekt.get<DictionaryPreferences>().profileStore.getActiveProfile().languageCode,
            )
            val image = withContext(Dispatchers.Default) {
                bitmap.toScreenOcrHistoryImage()
            }
            if (image == null) {
                logcat(LogPriority.WARN) { "Silent screen lookup history compression failed" }
                return
            }
            val blocks = withContext(Dispatchers.Default) {
                recognizePage(bitmap, language).toScreenLookupBlocks(language.bcp47)
            }
            if (!historyEnabled || historyGeneration != generation) return
            historyStore.add(image, blocks)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Silent screen lookup OCR failed" }
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private suspend fun captureWithProjection(): Bitmap? {
        lastCaptureError = null
        if (projection == null) return null
        if (!ensureVirtualDisplay()) return null

        // Drop pre-hide frame, then wait for SurfaceFlinger to recompose
        // without the button before acquiring a fresh frame.
        runCatching { imageReader?.acquireLatestImage()?.close() }
        delay(HIDE_BUTTON_DELAY_MS)
        return withContext(Dispatchers.Default) {
            runCatching { acquireBitmap() }
                .onFailure { e ->
                    lastCaptureError = e.message
                    logcat(LogPriority.ERROR, e) { "capture failed" }
                }
                .getOrNull()
        }
    }

    private suspend fun acquireBitmap(): Bitmap? {
        val reader = imageReader ?: return null
        repeat(2) { attempt ->
            try {
                reader.acquireLatestImage()?.use { return it.toBitmap() }
            } catch (_: IllegalStateException) {}
            if (attempt == 0) delay(48)
        }
        return null
    }

    private fun toastCaptureFailed() {
        toast(MR.strings.screen_lookup_capture_failed)
        lastCaptureError?.let { msg ->
            Toast.makeText(this, "Error: $msg", Toast.LENGTH_LONG).show()
        }
    }

    private fun showLookupOverlay(bitmap: Bitmap, historyImage: ScreenOcrHistoryImage?) {
        val controller = ensureOverlayController()
        val created = controller.show(bitmap) { blocks ->
            if (historyEnabled && historyImage != null) {
                historyStore.add(historyImage, blocks)
            }
        }
        if (created) bringFloatingButtonToFront()
    }

    private fun ensureOverlayController(): ScreenLookupOverlayController {
        return overlayController ?: ScreenLookupOverlayController(
            context = this,
            windowManager = windowManager,
            onDismiss = {
                historyViewerJob?.cancel()
                historyViewerJob = null
                historyViewer = null
                live?.resumeAfterPopup() ?: setFloatingButtonVisible(true)
            },
        ).also { overlayController = it }
    }

    fun dismissOverlay() {
        overlayController?.dismiss()
    }

    private fun openHistory() {
        if (!historyEnabled) return
        val controller = ensureOverlayController()
        historyViewerJob?.cancel()
        historyViewer = null
        val entries = historyStore.snapshot()
        val created = controller.showHistory(entries, historyStore.lastOpenedId) { entry ->
            val index = entries.indexOfFirst { it.id == entry.id }
            if (index >= 0) {
                val viewer = HistoryViewer(entries, index)
                historyViewer = viewer
                openHistoryEntry(viewer, index)
            }
        }
        if (created) bringFloatingButtonToFront()
    }

    private fun openHistoryEntry(viewer: HistoryViewer, index: Int) {
        historyViewerJob?.cancel()
        historyViewerJob = scope.launch {
            val entry = viewer.entries.getOrNull(index) ?: return@launch
            var bitmap: Bitmap? = null
            try {
                ensureActive()
                bitmap = withContext(NonCancellable + Dispatchers.IO) { entry.image.decodePreview() }
                ensureActive()
                val decoded = bitmap
                if (decoded == null) {
                    toast(KMR.strings.screen_ocr_history_open_failed)
                    return@launch
                }
                viewer.index = index
                historyStore.markOpened(entry.id)
                val controller = overlayController ?: return@launch
                val created = controller.showHistoryEntry(
                    decoded,
                    entry.blocks,
                    entry.displayLabel,
                    ::navigateHistoryViewer,
                )
                bitmap = null
                if (created) bringFloatingButtonToFront()
            } finally {
                bitmap?.takeUnless { it.isRecycled }?.recycle()
            }
        }
    }

    private fun navigateHistoryViewer(direction: ScreenOcrHistorySwipe) {
        val viewer = historyViewer ?: return
        val controller = overlayController ?: return
        if (!controller.isHistoryEntryShowing) return
        val target = direction.targetIndex(viewer.index, viewer.entries.size) ?: return
        openHistoryEntry(viewer, target)
    }

    private fun bringFloatingButtonToFront() {
        val btn = floatingButton ?: return
        val params = floatingButtonParams ?: return
        runCatching { windowManager.removeView(btn) }
        windowManager.addView(btn, params)
    }

    private fun Image.toBitmap(): Bitmap {
        val plane = planes.first()
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * width
        val paddedWidth = width + rowPadding / pixelStride
        val paddedBitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        paddedBitmap.copyPixelsFromBuffer(buffer)
        if (paddedWidth == width) return paddedBitmap

        return Bitmap.createBitmap(paddedBitmap, 0, 0, width, height).also {
            paddedBitmap.recycle()
        }
    }

    private fun showFloatingButton() {
        if (floatingButton != null || !Settings.canDrawOverlays(this)) return

        val layout = ScreenLookupButtonLayout(
            mainSize = buttonSizeDp().dp.coerceAtLeast(1),
            gap = SILENT_BUTTON_GAP_DP.dp,
            shadowInset = SHADOW_INSET_DP.dp,
            silentVisible = historyEnabled,
        )
        val buttonColor = buttonBackgroundColor()
        val mainButton = FrameLayout(this).apply {
            background = buttonBackground(buttonColor)
            elevation = 8.dp.toFloat()
            contentDescription = this@ScreenLookupService.stringResource(MR.strings.screen_lookup_capture_button)
            addView(
                ImageView(this@ScreenLookupService).apply {
                    setImageResource(R.drawable.ic_chimahon)
                    imageTintList = ColorStateList.valueOf(buttonIconColor(buttonColor))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setPadding(14.dp, 14.dp, 14.dp, 14.dp)
                },
                FrameLayout.LayoutParams(layout.mainSize, layout.mainSize),
            )
        }
        val silent = View(this).apply {
            background = buttonBackground(buttonColor)
            elevation = 8.dp.toFloat()
            contentDescription = this@ScreenLookupService.stringResource(
                KMR.strings.screen_lookup_silent_capture_button,
            )
            visibility = if (layout.silentVisible) View.VISIBLE else View.GONE
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            alpha = buttonAlpha()
            setPadding(layout.shadowInset, layout.shadowInset, layout.shadowInset, layout.shadowInset)
            clipChildren = false
            clipToPadding = false
            addView(mainButton, LinearLayout.LayoutParams(layout.mainSize, layout.mainSize))
            addView(
                silent,
                LinearLayout.LayoutParams(layout.silentSize, layout.silentSize).apply {
                    topMargin = layout.gap
                },
            )
        }

        val metrics = captureSize()
        val params = WindowManager.LayoutParams(
            layout.windowWidth,
            layout.windowHeight,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = metrics.width - layout.mainSize - 16.dp - layout.shadowInset
            y = (metrics.height * 0.42f).roundToInt() - layout.shadowInset
        }

        container.installDragHandler(params)
        floatingButton = container
        floatingButtonParams = params
        silentButton = silent
        buttonLayout = layout
        windowManager.addView(container, params)
    }

    private fun buttonBackground(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun View.installDragHandler(params: WindowManager.LayoutParams) {
        val touchSlop = 8.dp
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longPressHandled = false
        var downOnMain = false
        var downOnSilent = false
        val longPressRunnable = Runnable {
            if (!isAttachedToWindow || moved || !historyEnabled) return@Runnable
            longPressHandled = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            if (overlayController?.isHistoryGridShowing == true) return@Runnable
            openHistory()
        }

        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    longPressHandled = false
                    downOnMain = buttonLayout?.isMain(event.y.toInt()) == true
                    downOnSilent = buttonLayout?.isSilent(event.y.toInt()) == true
                    removeCallbacks(longPressRunnable)
                    if (historyEnabled && downOnMain) {
                        postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()
                    moved = moved || kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop
                    if (moved) removeCallbacks(longPressRunnable)
                    val bounds = captureSize()
                    val layout = buttonLayout ?: return@setOnTouchListener true
                    params.x = layout.clampX(startX + dx, bounds.width)
                    params.y = layout.clampY(startY + dy, bounds.height)
                    runCatching { windowManager.updateViewLayout(this, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPressRunnable)
                    if (!moved && !longPressHandled) {
                        when {
                            downOnMain -> captureFromButton()
                            downOnSilent && historyEnabled &&
                                event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout() ->
                                captureSilentlyFromButton()
                        }
                    }
                    longPressHandled = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(longPressRunnable)
                    longPressHandled = false
                    true
                }
                else -> false
            }
        }
    }

    private fun setFloatingButtonVisible(visible: Boolean) {
        floatingButton?.apply {
            alpha = if (visible) buttonAlpha() else 0f
            visibility = if (visible) View.VISIBLE else View.INVISIBLE
            isEnabled = visible
        }
    }

    private fun setSilentButtonVisible(visible: Boolean) {
        val button = floatingButton ?: return
        val params = floatingButtonParams ?: return
        val silent = silentButton ?: return
        val layout = buttonLayout ?: return
        if (layout.silentVisible == visible) return

        val next = layout.copy(silentVisible = visible)
        buttonLayout = next
        silent.visibility = if (visible) View.VISIBLE else View.GONE
        params.height = next.windowHeight
        runCatching { windowManager.updateViewLayout(button, params) }
        clampFloatingButton()
    }

    private fun removeFloatingButton() {
        floatingButton?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        floatingButton = null
        floatingButtonParams = null
        silentButton = null
        buttonLayout = null
    }

    private fun clampFloatingButton() {
        val params = floatingButtonParams ?: return
        val button = floatingButton ?: return
        val layout = buttonLayout ?: return
        val bounds = captureSize()
        params.x = layout.clampX(params.x, bounds.width)
        params.y = layout.clampY(params.y, bounds.height)
        runCatching { windowManager.updateViewLayout(button, params) }
    }

    private fun releaseProjection() {
        // Order matters: release VirtualDisplay first (detaches the surface),
        // then close ImageReader (abandons the BufferQueue). Closing the reader
        // before releasing the display leaves the VirtualDisplay pointing at an
        // abandoned surface — same race that caused the Android 16 log storm.
        // Mirrors PlayTranslate's teardown() order exactly.
        imageReader?.setOnImageAvailableListener(null, null)
        virtualDisplay?.release()
        virtualDisplay = null
        virtualDisplaySize = null
        // Close reader after display is released — BufferQueue can now be
        // abandoned cleanly with no one writing to it.
        imageReader?.close()
        imageReader = null

        val callback = projectionCallback
        val currentProjection = projection
        if (callback != null && currentProjection != null) {
            runCatching { currentProjection.unregisterCallback(callback) }
        }
        projectionCallback = null
        runCatching { projection?.stop() }
        projection = null
    }

    private fun CaptureSize.viewport() = LiveViewport(width, height)

    private fun CaptureSize.bufferSize(): CaptureSize {
        if (!liveMode) return this
        val view = viewport()
        return CaptureSize(view.width, view.height)
    }

    private fun captureSize(): CaptureSize {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            return CaptureSize(bounds.width(), bounds.height())
        }
        val size = android.graphics.Point()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealSize(size)
        return CaptureSize(size.x, size.y)
    }

    private fun Intent.getProjectionIntent(): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(EXTRA_RESULT_DATA)
        }
    }

    private fun toast(stringRes: dev.icerock.moko.resources.StringResource) {
        Toast.makeText(this, this.stringResource(stringRes), Toast.LENGTH_SHORT).show()
    }

    private val Int.dp: Int
        get() = (this * resources.displayMetrics.density).roundToInt()

    private data class CaptureSize(
        val width: Int,
        val height: Int,
    )

    private fun buttonSizeDp(): Int {
        return try {
            Injekt.get<DictionaryPreferences>().ocrButtonSize().get()
        } catch (_: Exception) {
            BUTTON_SIZE_DP
        }
    }

    private fun buttonAlpha(): Float {
        return try {
            Injekt.get<DictionaryPreferences>().ocrButtonAlpha().get()
        } catch (_: Exception) {
            BUTTON_ALPHA
        }
    }

    private fun buttonBackgroundColor(): Int {
        val stored = try {
            Injekt.get<DictionaryPreferences>().ocrButtonColor().get()
        } catch (_: Exception) {
            0
        }
        if (stored != 0) return stored
        return ContextCompat.getColor(this, R.color.tachiyomi_primary)
    }

    private fun buttonIconColor(background: Int): Int {
        // White icon on dark backgrounds, black icon on light backgrounds.
        val luminance = 0.299 * Color.red(background) + 0.587 * Color.green(background) + 0.114 * Color.blue(background)
        return if (luminance < 128) Color.WHITE else Color.BLACK
    }

    companion object {
        private const val ACTION_START = "eu.kanade.tachiyomi.dictionary.SCREEN_LOOKUP_START"
        private const val ACTION_STOP = "eu.kanade.tachiyomi.dictionary.SCREEN_LOOKUP_STOP"
        private const val ACTION_SHOW_BUTTON = "eu.kanade.tachiyomi.dictionary.SCREEN_LOOKUP_SHOW_BUTTON"
        private const val ACTION_CAPTURE = "eu.kanade.tachiyomi.dictionary.SCREEN_LOOKUP_CAPTURE"
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"
        private const val NOTIFICATION_ID = 320_420
        private const val BUTTON_SIZE_DP = 56
        private const val BUTTON_ALPHA = 0.92f
        private const val SILENT_BUTTON_GAP_DP = 8
        private const val SHADOW_INSET_DP = 16
        private const val IMAGE_TIMEOUT_MS = 1_500L
        private const val HIDE_BUTTON_DELAY_MS = 250L
        private const val MAX_PENDING_SILENT_CAPTURES = 4

        fun start(context: Context, resultCode: Int, resultData: Intent, live: Boolean = false) {
            val intent = Intent(context, ScreenLookupService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, resultData)
                .putExtra(ScreenLookupPermissionActivity.LIVE, live)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, ScreenLookupService::class.java).setAction(ACTION_STOP),
            )
        }

        fun showButton(context: Context) {
            context.startService(
                Intent(context, ScreenLookupService::class.java).setAction(ACTION_SHOW_BUTTON),
            )
        }

        fun capture(context: Context) {
            context.startService(
                Intent(context, ScreenLookupService::class.java).setAction(ACTION_CAPTURE),
            )
        }
    }
}
