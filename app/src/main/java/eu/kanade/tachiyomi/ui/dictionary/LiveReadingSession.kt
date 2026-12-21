package eu.kanade.tachiyomi.ui.dictionary

import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.util.Log
import chimahon.DictionaryRepository
import chimahon.ocr.LiveLine
import chimahon.ocr.LiveOcr
import chimahon.ocr.ReadingBounds
import chimahon.ocr.liveLookupStart
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.ocr.ModelDownloader
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal data class LiveMatch(val line: String, val offset: Int, val box: Rect, val frame: Bitmap)

/** All input and reader ownership transitions run on main. Native calls are serialized. */
internal class LiveReadingSession(
    private val touch: LiveTouchService,
    private val overlay: ScreenLookupOverlayController,
    private val status: (Int, Int?) -> Unit,
    private val stopService: () -> Unit,
) {
    private val targets = LiveTargets(touch, Injekt.get<DictionaryPreferences>().liveDrag().get())
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Live OCR") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, error -> fail(error) },
    )
    private val repository = Injekt.get<DictionaryRepository>()
    private val profile = Injekt.get<DictionaryPreferences>().profileStore.getActiveProfile()
    private lateinit var paths: chimahon.DictionaryPaths
    private var engine: LiveOcr? = null
    private var reader: ImageReader? = null
    private var latest: Image? = null
    private val changes = FrameChanges()
    private val state = LiveSessionState()
    private var work: Job? = null
    private var replayJob: Job? = null
    private val closed get() = state.phase == LivePhase.CLOSED
    private val locked get() = touch.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
    private var ready = false
    private var failures = 0
    private var page: Page? = null

    private class Page(val frame: Bitmap, val boxes: List<Rect>) {
        val lines = mutableMapOf<Rect, LiveLine>()
    }

    fun start(source: ImageReader) {
        touch.session = this
        attach(source)
        scope.launch {
            status(R.string.live_loading, 0)
            paths = withContext(worker) { getDictionaryPaths(touch, profile) }
            if (paths.termPaths.isEmpty() || !withContext(worker) { Injekt.get<ModelDownloader>().isPaddleDownloaded }) {
                status(if (paths.termPaths.isEmpty()) R.string.live_no_dictionary else R.string.live_models_required, null)
                stop()
                return@launch
            }
            withContext(worker) {
                repository.warmUp(paths, profile.id)
                ensureActive()
                val candidate = Class.forName("chimahon.local.ocr.MangaLiveOcr")
                    .getConstructor(android.content.Context::class.java)
                    .newInstance(touch.applicationContext) as LiveOcr
                try {
                    ensureActive()
                    candidate.prepare { percent ->
                        main.post { if (!closed && !ready) status(R.string.live_loading, percent) }
                    }
                    ensureActive()
                    engine = candidate
                } catch (error: Throwable) {
                    candidate.close()
                    throw error
                }
            }
            ready = true
            status(R.string.live_reading_summary, null)
            settle()
        }
    }

    fun attach(source: ImageReader?) {
        reader?.setOnImageAvailableListener(null, null)
        latest?.close()
        latest = null
        changes.reset()
        page = null
        invalidate()
        reader = source
        source?.setOnImageAvailableListener({ input ->
            if (reader !== input || closed) return@setOnImageAvailableListener
            try {
                val next = try {
                    input.acquireLatestImage().also { failures = 0 }
                } catch (e: IllegalStateException) {
                    Log.w("LiveReading", "Transient ImageReader failure", e)
                    if (++failures >= 3) fail(e)
                    return@setOnImageAvailableListener
                } ?: return@setOnImageAvailableListener
                latest?.close()
                latest = next
                if (locked) {
                    stop()
                } else if (!overlay.isShowing && changed(next)) {
                    page = null
                    if (invalidate()) settle()
                }
            } catch (e: Exception) {
                fail(e)
            }
        }, main)
    }

    private fun changed(image: Image): Boolean {
        val plane = image.planes.first()
        return changes.update(plane.buffer, image.width, image.height, plane.rowStride, plane.pixelStride)
    }

    private fun signature() = TapFrame(
        latest?.timestamp ?: Long.MIN_VALUE, changes.fingerprint, touch.externalWindow, touch.externalPackage,
    )

    fun screenChanged() {
        if (closed) return
        if (locked) return stop()
        if (!invalidate()) return
        page = null
        changes.reset()
        settle()
    }

    private fun invalidate(): Boolean {
        if (!state.invalidate()) return false
        work?.cancel()
        targets.clear()
        return true
    }

    private fun settle() {
        if (!ready || state.phase != LivePhase.IDLE || latest == null) return
        state.settle()
        work = scope.launch {
            delay(275)
            val image = latest ?: return@launch
            if (locked) return@launch stop()
            val width = image.width
            val height = image.height
            val current = page ?: run {
                val frame = image.copyFrame()
                val boxes = withContext(worker) {
                    engine!!.detect(frame).filter {
                        it.width() >= 5 && it.height() >= 5 &&
                            it.width().toLong() * it.height() < frame.width.toLong() * frame.height / 8
                    }.sortedByDescending { it.width() * it.height() }
                }
                Page(frame, boxes).also { page = it }
            }
            state.ready()
            val epoch = state.revision
            targets.install(current.boxes, width, height) { box, x, y, path, duration ->
                if (epoch != state.revision || state.phase != LivePhase.READY) return@install
                if (locked) return@install stop()
                if (path != null) {
                    replay(path, duration, miss = false)
                } else {
                    state.recognize(signature())
                    targets.clear()
                    work = scope.launch { recognize(current, box, x, y) }
                }
            }
        }
    }

    private suspend fun recognize(current: Page, box: Rect, x: Float, y: Float) {
        val result = withContext(worker) {
            val line = current.lines.getOrPut(box) { engine!!.recognize(current.frame, box) }
            val position = if (box.height() > box.width() * 1.3f) {
                (y - box.top) / box.height()
            } else {
                (x - box.left) / box.width()
            }
            val hit = line.hit(position) ?: return@withContext null
            val text = if (hit >= line.centers.size - 3 && line.text.last() !in sentenceEnds) {
                val next = current.nextLine(box)
                if (next == null) line.text else {
                    line.text + current.lines.getOrPut(next) { engine!!.recognize(current.frame, next) }.text
                }
            } else {
                line.text
            }
            val offset = liveLookupStart(text, hit) {
                repository.matchLength(it, paths, profile.languageCode.ifBlank { "ja" })
            } ?: return@withContext null
            LiveMatch(text, offset, box, current.frame)
        }
        if (locked) return stop()
        if (result != null) {
            state.popup()
            overlay.showLive(result)
        } else if (state.canForwardMiss(signature(), locked)) {
            replay(Path().apply { moveTo(x, y) }, 60, miss = true)
        } else {
            screenChanged()
        }
    }

    private fun replay(path: Path, duration: Long, miss: Boolean) {
        state.replay()
        // Not a child of work. Motion may invalidate a tap but cannot cancel a swipe.
        replayJob = scope.launch {
            try {
                targets.clear()
                delay(55)
                if (locked) return@launch stop()
                if (!miss || state.canForwardMiss(signature(), locked)) touch.replay(path, duration)
            } finally {
                if (!closed) {
                    state.resume()
                    page = null
                    changes.reset()
                    settle()
                }
            }
        }
    }

    private val sentenceEnds = setOf('。', '！', '？', '!', '?', '.', '」')

    private fun Page.nextLine(box: Rect): Rect? {
        val vertical = box.height() > box.width() * 1.3f
        fun Rect.project() = if (vertical) {
            ReadingBounds(top, bottom, -right, -left)
        } else {
            ReadingBounds(left, right, top, bottom)
        }
        val bounds = box.project()
        return boxes.mapNotNull { candidate ->
            if ((candidate.height() > candidate.width() * 1.3f) != vertical) return@mapNotNull null
            bounds.nextDistance(candidate.project())?.let { candidate to it }
        }.minByOrNull { it.second }?.first
    }

    fun resumeAfterPopup() {
        if (state.phase != LivePhase.POPUP_OPEN) return
        state.resume()
        if (latest?.let(::changed) == true) page = null
        settle()
    }

    private fun fail(error: Throwable) {
        if (closed || error is CancellationException) return
        android.util.Log.e("LiveReading", "Live OCR stopped", error)
        status(R.string.live_failed, null)
        stop()
    }

    fun stop() {
        if (closed) return
        state.close()
        targets.close()
        replayJob?.cancel()
        touch.session = null
        attach(null)
        scope.cancel()
        CoroutineScope(worker).launch {
            try {
                engine?.close()
            } finally {
                worker.close()
            }
        }
        stopService()
    }
}

private fun Image.copyFrame(): Bitmap {
    val plane = planes.first()
    val buffer = plane.buffer.duplicate()
    check(plane.pixelStride == 4)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    if (plane.rowStride == width * 4) {
        bitmap.copyPixelsFromBuffer(buffer)
    } else {
        // Some producers omit trailing padding on the last row.
        val packed = java.nio.ByteBuffer.allocateDirect(width * height * 4)
        val base = buffer.position()
        for (y in 0 until height) {
            buffer.limit(base + y * plane.rowStride + width * 4)
            buffer.position(base + y * plane.rowStride)
            packed.put(buffer)
        }
        packed.rewind()
        bitmap.copyPixelsFromBuffer(packed)
    }
    return bitmap
}
