package chimahon.local.ocr

import android.content.Context
import chimahon.ocr.LiveBox
import chimahon.ocr.LiveFrame
import chimahon.ocr.LiveLine
import chimahon.ocr.LiveOcr
import chimahon.ocr.decodeLiveLine
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job

/** Same local Paddle bundle as PaddleOcrEngine. No network or conversion. */
class MangaLiveOcr(context: Context) : LiveOcr {
    private val directory = File(context.filesDir, "paddle_ocr")
    private val vocabulary = mutableListOf("")
    private var handle = 0L

    override suspend fun prepare(progress: (Int) -> Unit) {
        val job = currentCoroutineContext().job
        check(handle == 0L)
        System.loadLibrary("chimahon_live")
        job.ensureActive()
        File(directory, "ppocrv6_dict.txt").useLines { lines ->
            for (token in lines) {
                job.ensureActive()
                vocabulary += token
            }
        }
        vocabulary += " "
        progress(20)
        val threads = detectPerformanceCores().coerceIn(2, 4)
        handle = create()
        for (rec in listOf(false, true)) {
            job.ensureActive()
            val name = if (rec) "manga_rec_fp16" else "manga_det_fp16"
            val ok = load(
                handle, rec, File(directory, "$name.param").path, File(directory, "$name.bin").path, threads, job,
            )
            job.ensureActive()
            check(ok) { "Cannot load $name from the installed Paddle OCR bundle" }
            progress(if (rec) 100 else 45)
        }
    }

    private external fun create(): Long
    private external fun destroy(handle: Long)
    private external fun load(handle: Long, rec: Boolean, param: String, bin: String, threads: Int, job: Job): Boolean
    private external fun nativePlane(
        handle: Long, source: ByteBuffer, position: Int, limit: Int, w: Int, h: Int,
        rowStride: Int, pixelStride: Int, reset: Boolean, destination: ByteBuffer?,
    ): Long
    private external fun predict(
        handle: Long, frame: ByteBuffer, fw: Int, fh: Int, l: Int, t: Int, r: Int, b: Int,
        rec: Boolean, w: Int, h: Int, vocab: Int,
    ): FloatArray?

    override fun processPlane(
        source: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int,
        reset: Boolean, destination: LiveFrame?,
    ) = nativePlane(
        handle, source, source.position(), source.limit(), width, height,
        rowStride, pixelStride, reset, destination?.pixels,
    )

    override fun detect(frame: LiveFrame, region: LiveBox): List<LiveBox> {
        val longest = max(region.width, region.height)
        val scale = longest.coerceIn(480, 960).toFloat() / longest
        fun aligned(n: Int) = max(2, (n * scale / 32).roundToInt()) * 32
        val w = aligned(region.width)
        val h = aligned(region.height)
        val scores = checkNotNull(
            predict(handle, frame.pixels, frame.width, frame.height, region.left, region.top,
                region.right, region.bottom, false, w, h, vocabulary.size),
        )
        val queue = IntArray(scores.size)
        val boxes = mutableListOf<LiveBox>()
        // Flood-fill DB kernels. Use component area/perimeter for axis-aligned expansion.
        for (start in scores.indices) {
            if (scores[start] < 0.15f) continue
            var x0 = w
            var x1 = 0
            var y0 = h
            var y1 = 0
            var sum = 0f
            var head = 0
            var tail = 0
            fun enqueue(i: Int) {
                if (scores[i] < 0.15f) return
                sum += scores[i]
                scores[i] = 0f
                queue[tail++] = i
            }
            enqueue(start)
            while (head < tail) {
                val i = queue[head++]
                val x = i % w
                val y = i / w
                x0 = min(x0, x)
                x1 = max(x1, x + 1)
                y0 = min(y0, y)
                y1 = max(y1, y + 1)
                if (x > 0) enqueue(i - 1)
                if (x + 1 < w) enqueue(i + 1)
                if (y > 0) enqueue(i - w)
                if (y + 1 < h) enqueue(i + w)
            }
            if (tail < 9 || sum / tail < 0.25f || min(x1 - x0, y1 - y0) < 2) continue
            val pad = 1.4f * tail / (2 * (x1 - x0 + y1 - y0))
            fun sx(x: Float) = region.left + (x * region.width / w).roundToInt().coerceIn(0, region.width)
            fun sy(y: Float) = region.top + (y * region.height / h).roundToInt().coerceIn(0, region.height)
            boxes += LiveBox(sx(x0 - pad), sy(y0 - pad), sx(x1 + pad), sy(y1 + pad))
        }
        return boxes
    }

    override fun recognize(frame: LiveFrame, box: LiveBox): LiveLine {
        val width = (48f * (box.length + 10) / (box.thickness + 10)).roundToInt().coerceIn(16, 1536)
        val output = checkNotNull(
            predict(handle, frame.pixels, frame.width, frame.height, box.left, box.top,
                box.right, box.bottom, true, width, 48, vocabulary.size),
        )
        check(output.size % vocabulary.size == 0)
        val ids = IntArray(output.size / vocabulary.size)
        val scores = FloatArray(ids.size) { Float.NEGATIVE_INFINITY }
        for (t in ids.indices) {
            for (v in vocabulary.indices) {
                val score = output[t * vocabulary.size + v]
                if (score > scores[t]) {
                    scores[t] = score
                    ids[t] = v
                }
            }
        }
        return decodeLiveLine(ids, scores, vocabulary)
    }

    override fun close() {
        if (handle != 0L) destroy(handle)
        handle = 0L
    }
}
