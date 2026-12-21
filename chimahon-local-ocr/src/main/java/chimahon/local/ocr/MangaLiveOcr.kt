package chimahon.local.ocr

import android.content.Context
import chimahon.ocr.LiveBox
import chimahon.ocr.LiveFrame
import chimahon.ocr.LiveLine
import chimahon.ocr.LiveOcr
import chimahon.ocr.LiveViewport
import chimahon.ocr.LiveWindow
import chimahon.ocr.decodeLiveLine
import chimahon.ocr.window
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job

/** Same local Paddle bundle as PaddleOcrEngine. No network or conversion. */
class MangaLiveOcr(context: Context) : LiveOcr {
    override val executionCoverage = "NCNN CPU (all operators, no external delegate)"
    private val directory = File(context.filesDir, "paddle_ocr")
    private lateinit var vocabulary: List<String>
    private var handle = 0L

    private var limit = 736
    private var loading: Job? = null

    // Called synchronously by the native weight reader. The existing keep
    // rule for chimahon.** preserves this name without pinning coroutine APIs.
    @Suppress("unused")
    private fun isLoading(): Boolean = loading?.isActive == true

    override suspend fun prepare(view: LiveViewport, detail: Int, progress: (Int) -> Unit) {
        require(detail == 736 || detail == 960)
        limit = detail
        val job = currentCoroutineContext().job
        check(handle == 0L)
        System.loadLibrary("chimahon_live")
        job.ensureActive()
        vocabulary = readLiveVocabulary(File(directory, "ppocrv6_dict.txt"), job)
        progress(20)
        val threads = detectPerformanceCores().coerceIn(2, 4)
        handle = create()
        loading = job
        try {
            loadNetworks(job, threads, progress)
        } finally {
            loading = null
        }
        // Exercise the real detector shape and the common 256-wide rec bucket.
        val dummy = LiveFrame(220, 48)
        val region = LiveBox(0, 0, dummy.width, dummy.height)
        detectRegion(dummy, region, view.full)
        job.ensureActive()
        progress(90)
        recognize(dummy, region, region.window(.5f))
        job.ensureActive()
        progress(100)
    }

    private fun loadNetworks(job: Job, threads: Int, progress: (Int) -> Unit) {
        for (rec in listOf(false, true)) {
            job.ensureActive()
            val name = if (rec) "manga_rec_fp16" else "manga_det_fp16"
            val ok = load(
                handle, rec, File(directory, "$name.param").path, File(directory, "$name.bin").path, threads,
            )
            job.ensureActive()
            check(ok) { "Cannot load $name from the installed Paddle OCR bundle" }
            progress(if (rec) 70 else 45)
        }
    }

    private external fun create(): Long
    private external fun destroy(handle: Long)
    private external fun load(handle: Long, rec: Boolean, param: String, bin: String, threads: Int): Boolean
    private external fun nativePlane(
        handle: Long, source: ByteBuffer, position: Int, limit: Int, w: Int, h: Int,
        rowStride: Int, pixelStride: Int, reset: Boolean, destination: ByteBuffer?,
    ): Long
    private external fun predict(
        handle: Long, frame: ByteBuffer, fw: Int, fh: Int, l: Int, t: Int, r: Int, b: Int,
        rec: Boolean, w: Int, h: Int, vocab: Int, width: Int, start: Float, end: Float, skew: Float,
    ): FloatArray?

    override fun processPlane(
        source: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int,
        reset: Boolean, destination: LiveFrame?,
    ) = nativePlane(
        handle, source, source.position(), source.limit(), width, height,
        rowStride, pixelStride, reset, destination?.pixels,
    )

    override fun detect(frame: LiveFrame, region: LiveBox) = detectRegion(frame, region, region)

    private fun detectRegion(frame: LiveFrame, region: LiveBox, shape: LiveBox): List<LiveBox> {
        val longest = max(shape.width, shape.height)
        val scale = longest.coerceIn(480, limit).toFloat() / longest
        fun aligned(n: Int) = max(2, (n * scale / 32).roundToInt()) * 32
        val output = checkNotNull(
            predict(
                handle, frame.pixels, frame.width, frame.height, region.left, region.top, region.right, region.bottom,
                false, aligned(shape.width), aligned(shape.height), vocabulary.size, 0, 0f, 1f, 0f,
            ),
        ) { "Unexpected detector output" }
        return List(output.size / 5) { index ->
            val i = index * 5
            LiveBox(
                output[i].toInt(), output[i + 1].toInt(), output[i + 2].toInt(), output[i + 3].toInt(), output[i + 4],
            )
        }
    }

    override fun recognize(frame: LiveFrame, box: LiveBox, window: LiveWindow): LiveLine {
        val output = checkNotNull(
            predict(
                handle, frame.pixels, frame.width, frame.height, box.left, box.top, box.right, box.bottom,
                true, window.bucketWidth, 48, vocabulary.size, window.unpaddedWidth, window.from, window.to, box.skew,
            ),
        ) { "Unexpected recognizer output or dictionary size" }
        val ids = IntArray(output.size / 2) { output[2 * it].toInt() }
        val scores = FloatArray(ids.size) { output[2 * it + 1] }
        return decodeLiveLine(ids, scores, vocabulary, window)
    }

    override fun close() {
        if (handle != 0L) destroy(handle)
        handle = 0L
    }
}

/** Match the installed NCNN recognizer's CTC indices, including empty dictionary rows. */
internal fun readLiveVocabulary(file: File, job: Job): List<String> {
    job.ensureActive()
    return buildList {
        add("")
        file.useLines { lines ->
            for (token in lines) {
                job.ensureActive()
                add(token)
            }
        }
        add(" ")
    }
}
