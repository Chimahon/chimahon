package eu.kanade.tachiyomi.ui.dictionary

import android.app.KeyguardManager
import android.graphics.Path
import android.graphics.Rect
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.util.Log
import chimahon.DictionaryRepository
import chimahon.ocr.LiveBox
import chimahon.ocr.LiveFrame
import chimahon.ocr.LiveLine
import chimahon.ocr.LiveOcr
import chimahon.ocr.LiveViewport
import chimahon.ocr.LiveWindow
import chimahon.ocr.ReadingBounds
import chimahon.ocr.anchor
import chimahon.ocr.liveLookupMatch
import chimahon.ocr.window
import chimahon.ocr.withoutFurigana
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

internal data class LiveMatch(val line: String, val offset: Int, val box: Rect, val crop: LiveBox, val frame: LiveFrame) {
    val generation = frame.generation
    var miningContext: Pair<String, Int>? = null
}

/** All input and reader ownership transitions run on main. Native calls are serialized. */
internal class LiveReadingSession(
    private val touch: LiveTouchService,
    private val overlay: ScreenLookupOverlayController,
    private val status: (Int, Int?) -> Unit,
    private val stopService: () -> Unit,
) {
    private val preferences = Injekt.get<DictionaryPreferences>()
    private val targets = LiveTargets(touch, preferences.liveDrag().get())
    private val filterFurigana = preferences.liveFurigana().get()
    private val detail = preferences.liveDetail().get()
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

    private lateinit var viewport: LiveViewport
    private var snapshot: LiveFrame? = null
    private var afterPopup = Long.MIN_VALUE

    private data class LineKey(val box: LiveBox, val window: LiveWindow)

    private inner class Page(val frame: LiveFrame, val boxes: List<LiveBox>) {
        val lines = mutableMapOf<LineKey, LiveLine>()

        fun read(box: LiveBox, position: Float): LiveLine {
            lines.entries.firstOrNull { (key, _) ->
                key.box == box && position in key.window.from..key.window.to
            }?.let { return it.value }
            val window = box.window(position)
            return lines.getOrPut(LineKey(box, window)) { engine!!.recognize(frame, box, window) }
        }
    }

    fun start(source: ImageReader, size: LiveViewport) {
        touch.session = this
        attach(source, size)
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
                    candidate.prepare(size, detail) { percent ->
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
            latest?.let { changed(it) }
            status(R.string.live_reading_summary, null)
            settle()
        }
    }

    fun attach(source: ImageReader?, size: LiveViewport = viewport) {
        viewport = size
        snapshot = null
        afterPopup = Long.MIN_VALUE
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
                } else if (ready && !overlay.isShowing && state.phase != LivePhase.POPUP_OPEN &&
                    next.timestamp > afterPopup
                ) {
                    val resume = afterPopup != Long.MIN_VALUE
                    afterPopup = Long.MIN_VALUE
                    if ((changed(next) || resume) && invalidate()) settle()
                }
            } catch (e: Exception) {
                fail(e)
            }
        }, main)
    }

    private fun changed(image: Image): Boolean {
        val plane = image.planes.first()
        return changes.record(
            engine!!.processPlane(
                plane.buffer, image.width, image.height, plane.rowStride, plane.pixelStride, changes.resetBaseline,
            ),
        )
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
        if (!ready || state.phase != LivePhase.IDLE || latest == null || afterPopup != Long.MIN_VALUE) return
        state.settle()
        work = scope.launch {
            delay(275)
            // Barrier: cancelled native calls must finish before reusing the direct snapshot.
            withContext(worker) { ensureActive() }
            val image = latest ?: return@launch
            if (locked) return@launch stop()
            val view = viewport
            if (image.width != view.width || image.height != view.height) return@launch stop()
            val previous = page
            val current = if (previous != null && changes.dirty == 0) previous else {
                val frame = snapshot ?: LiveFrame(view.width, view.height).also { snapshot = it }
                val plane = image.planes.first()
                synchronized(frame) {
                    frame.generation++
                    engine!!.processPlane(
                        plane.buffer, image.width, image.height, plane.rowStride, plane.pixelStride, false, frame,
                    )
                }
                val region = if (previous == null) view.full else view.dirtyRegion(changes.dirty)
                val retained = previous?.boxes.orEmpty().filter { it.intersect(region) == null }
                val detected = withContext(worker) {
                    engine!!.detect(frame, region).filter {
                        it.thickness >= 6 && it.area < frame.width.toLong() * frame.height / 8
                    }
                }
                val boxes = retained + detected
                Page(frame, if (filterFurigana) boxes.withoutFurigana() else boxes).also { next ->
                    previous?.lines?.filterKeys { it.box in retained }?.let { next.lines.putAll(it) }
                    changes.settled()
                    page = next
                }
            }
            state.ready()
            val epoch = state.revision
            val physical = current.boxes.associateBy { view.screen(it).rect() }
            targets.install(physical.keys.toList(), view.screenWidth, view.screenHeight) { target, x, y, path, duration ->
                if (epoch != state.revision || state.phase != LivePhase.READY) return@install
                if (locked) return@install stop()
                if (path != null) {
                    replay(path, duration, miss = false)
                } else {
                    val box = physical[target] ?: return@install
                    state.recognize(signature())
                    targets.clear()
                    work = scope.launch { recognize(current, view, box, x, y) }
                }
            }
        }
    }

    private suspend fun recognize(current: Page, view: LiveViewport, box: LiveBox, x: Float, y: Float) {
        val result = withContext(worker) {
            val position = view.position(box, x, y)
            val line = current.read(box, position)
            val hit = line.hit(position) ?: return@withContext null
            val text = if (hit >= line.centers.size - 3 && line.text.last() !in sentenceEnds) {
                val next = current.nextLine(box)
                if (next == null) line.text else {
                    line.text + current.read(next, 0f).text
                }
            } else {
                line.text
            }
            val word = liveLookupMatch(text, hit) {
                repository.matchLength(it, paths, profile.languageCode.ifBlank { "ja" })
            } ?: return@withContext null
            LiveMatch(text, word.offset, view.screen(line.anchor(box, word)).rect(), box, current.frame)
        }
        if (locked) return stop()
        if (result != null) {
            state.popup()
            // The modal overlay covers the display. Ignore its entire region
            // until the first frame strictly newer than the last covered one.
            afterPopup = latest?.timestamp ?: 0L
            overlay.showLive(result)
            work = scope.launch {
                result.miningContext = withContext(worker) {
                    var before = ""
                    var after = ""
                    val tapped = current.read(box, view.position(box, x, y)).text
                    var cursor = box
                    for (i in 1..3) {
                        ensureActive()
                        if ((before + tapped.take(result.offset)).any { it in sentenceEnds }) break
                        cursor = current.nextLine(cursor, reverse = true) ?: break
                        before = current.read(cursor, 1f).text + before
                    }
                    cursor = box
                    for (i in 1..3) {
                        ensureActive()
                        if ((tapped.drop(result.offset) + after).any { it in sentenceEnds }) break
                        cursor = current.nextLine(cursor) ?: break
                        after += current.read(cursor, 0f).text
                    }
                    liveSentence(before + tapped + after, before.length + result.offset)
                }
            }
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

    private fun Page.nextLine(box: LiveBox, reverse: Boolean = false): LiveBox? {
        val vertical = box.vertical
        fun LiveBox.project() = if (vertical) {
            ReadingBounds(top, bottom, -right, -left)
        } else {
            ReadingBounds(left, right, top, bottom)
        }
        val bounds = box.project()
        return boxes.mapNotNull { candidate ->
            if (candidate.vertical != vertical) return@mapNotNull null
            val other = candidate.project()
            val distance = if (reverse) other.nextDistance(bounds) else bounds.nextDistance(other)
            distance?.let { candidate to it }
        }.minByOrNull { it.second }?.first
    }

    fun resumeAfterPopup() {
        if (state.phase != LivePhase.POPUP_OPEN) return
        work?.cancel()
        state.resume()
        afterPopup = maxOf(afterPopup, latest?.timestamp ?: 0L)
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
