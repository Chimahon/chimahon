package eu.kanade.tachiyomi.ui.dictionary

import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import chimahon.DictionaryRepository
import chimahon.ocr.LiveLine
import chimahon.ocr.LiveOcr
import chimahon.ocr.ReadingBounds
import chimahon.ocr.liveLookupStart
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.abs

internal data class LiveMatch(val line: String, val offset: Int, val box: Rect, val frame: Bitmap)

/** All input and reader ownership transitions run on main. Native calls are serialized. */
internal class LiveReadingSession(
    private val touch: LiveTouchService,
    private val overlay: ScreenLookupOverlayController,
    private val stopService: () -> Unit,
) {
    private val targets = LiveTargets(touch)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, error -> fail(error) },
    )
    private val repository = Injekt.get<DictionaryRepository>()
    private val profile = Injekt.get<DictionaryPreferences>().profileStore.getActiveProfile()
    private lateinit var paths: chimahon.DictionaryPaths
    private var engine: LiveOcr? = null
    private var reader: ImageReader? = null
    private var latest: Image? = null
    private var samples: IntArray? = null
    private var scratch = IntArray(48 * 80)
    private var pending: Job? = null
    private var closed = false
    private var ready = false
    private var replaying = false
    private var generation = 0L
    private var page: Page? = null

    private class Page(val frame: Bitmap, val boxes: List<Rect>) {
        val lines = mutableMapOf<Rect, LiveLine>()
    }

    fun start(source: ImageReader) {
        touch.session = this
        attach(source)
        scope.launch {
            paths = withContext(worker) { getDictionaryPaths(touch, profile) }
            if (paths.termPaths.isEmpty()) {
                Toast.makeText(touch, R.string.live_no_dictionary, Toast.LENGTH_LONG).show()
                stop()
                return@launch
            }
            Toast.makeText(touch, R.string.live_loading, Toast.LENGTH_SHORT).show()
            withContext(worker) {
                repository.warmUp(paths, profile.id)
                engine = Class.forName("chimahon.local.ocr.MangaLiveOcr")
                    .getConstructor(android.content.Context::class.java)
                    .newInstance(touch.applicationContext) as LiveOcr
            }
            ready = true
            Toast.makeText(touch, R.string.live_reading_summary, Toast.LENGTH_SHORT).show()
            settle()
        }
    }

    fun attach(source: ImageReader?) {
        reader?.setOnImageAvailableListener(null, null)
        latest?.close()
        latest = null
        samples = null
        page = null
        invalidate()
        reader = source
        source?.setOnImageAvailableListener({ input ->
            if (reader !== input || closed) return@setOnImageAvailableListener
            try {
                val next = input.acquireLatestImage() ?: return@setOnImageAvailableListener
                latest?.close()
                latest = next
                if (!overlay.isShowing && !replaying && changed(next)) {
                    page = null
                    invalidate()
                    settle()
                }
            } catch (e: Exception) {
                fail(e)
            }
        }, main)
    }

    private fun changed(image: Image): Boolean {
        val plane = image.planes.first()
        val buffer = plane.buffer
        val last = samples
        val next = scratch
        var differences = 0
        for (i in next.indices) {
            val y = (2 * (i / 48) + 1) * image.height / 160
            val x = (2 * (i % 48) + 1) * image.width / 96
            val offset = y * plane.rowStride + x * plane.pixelStride
            val value = buffer.get(offset + 1).toInt() and 255
            next[i] = value
            if (last != null && abs(last[i] - value) > 18) differences++
        }
        if (last != null && differences < 4) return false
        scratch = last ?: IntArray(next.size)
        samples = next
        return true
    }

    fun screenChanged() {
        if (closed || overlay.isShowing || replaying) return
        invalidate()
        page = null
        samples = null
        settle()
    }

    private fun invalidate() {
        generation++
        pending?.cancel()
        pending = null
        targets.clear()
    }

    private fun settle() {
        if (!ready || closed || replaying || overlay.isShowing || latest == null) return
        pending = scope.launch {
            delay(275)
            val image = latest ?: return@launch
            if (page != null && changed(image)) page = null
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
            val epoch = generation
            targets.install(current.boxes, image.width, image.height) { box, x, y, path, duration ->
                // Leave the View's input callback before detaching it.
                main.post {
                    if (epoch == generation && pending?.isActive != true && !closed && !overlay.isShowing) {
                        targets.clear()
                        pending = scope.launch { handle(current, box, x, y, path, duration) }
                    }
                }
            }
        }
    }

    private suspend fun handle(current: Page, box: Rect, x: Float, y: Float, path: Path?, duration: Long) {
        if (path == null) {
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
            if (result != null) {
                overlay.showLive(result)
                return
            }
        }
        // A delayed miss must not activate UI that has replaced the tapped screen.
        delay(55)
        if (touch.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true) {
            stop()
            return
        }
        replaying = true
        try {
            touch.replay(path ?: Path().apply { moveTo(x, y) }, if (path == null) 60 else duration)
        } finally {
            replaying = false
        }
        page = null
        samples = null
        settle()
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
        if (closed) return
        // The next clean frame can reuse recognition if the background stayed unchanged.
        invalidate()
        settle()
    }

    private fun fail(error: Throwable) {
        if (closed || error is CancellationException) return
        android.util.Log.e("LiveReading", "Live OCR stopped", error)
        Toast.makeText(touch, R.string.live_failed, Toast.LENGTH_LONG).show()
        stop()
    }

    fun stop() {
        if (closed) return
        closed = true
        touch.session = null
        attach(null)
        scope.cancel()
        CoroutineScope(worker).launch { engine?.close() }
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
        for (y in 0 until height) {
            buffer.limit(y * plane.rowStride + width * 4)
            buffer.position(y * plane.rowStride)
            packed.put(buffer)
        }
        packed.rewind()
        bitmap.copyPixelsFromBuffer(packed)
    }
    return bitmap
}
