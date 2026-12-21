package chimahon.local.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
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
    private external fun predict(handle: Long, rec: Boolean, rgba: ByteBuffer, w: Int, h: Int, vocab: Int): FloatArray?

    private fun run(rec: Boolean, image: Bitmap, w: Int, h: Int): FloatArray {
        val resized = Bitmap.createScaledBitmap(image, w, h, true)
        val rgba = ByteBuffer.allocateDirect(resized.byteCount)
        resized.copyPixelsToBuffer(rgba)
        if (resized !== image) resized.recycle()
        return checkNotNull(predict(handle, rec, rgba, w, h, vocabulary.size)) { "Invalid Paddle output" }
    }

    override fun detect(frame: Bitmap): List<Rect> {
        val scale = 960f / max(frame.width, frame.height)
        fun aligned(n: Int) = max(1, (n * scale / 32).roundToInt()) * 32
        val w = aligned(frame.width)
        val h = aligned(frame.height)
        val scores = run(false, frame, w, h)
        val queue = IntArray(scores.size)
        val boxes = mutableListOf<Rect>()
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
            fun sx(x: Float) = (x * frame.width / w).roundToInt().coerceIn(0, frame.width)
            fun sy(y: Float) = (y * frame.height / h).roundToInt().coerceIn(0, frame.height)
            boxes += Rect(sx(x0 - pad), sy(y0 - pad), sx(x1 + pad), sy(y1 + pad))
        }
        return boxes
    }

    override fun recognize(frame: Bitmap, box: Rect): LiveLine {
        val matrix = Matrix()
        if (box.height() > box.width() * 1.3f) matrix.setRotate(-90f)
        val crop = Bitmap.createBitmap(frame, box.left, box.top, box.width(), box.height(), matrix, false)
        val width = (48f * crop.width / crop.height).roundToInt().coerceIn(16, 1536)
        val output = try {
            run(true, crop, width, 48)
        } finally {
            if (crop !== frame) crop.recycle()
        }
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
