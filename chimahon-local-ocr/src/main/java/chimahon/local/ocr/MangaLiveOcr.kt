package chimahon.local.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import chimahon.ocr.LiveLine
import chimahon.ocr.LiveOcr
import chimahon.ocr.decodeLiveLine
import java.io.File
import java.net.URL
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Loaded reflectively like PaddleOcrBridge so builds without local OCR still compile. */
class MangaLiveOcr(context: Context) : LiveOcr {
    private val directory = File(context.noBackupFilesDir, "manga-v03").apply { mkdirs() }
    private val env = OrtEnvironment.getEnvironment()
    private val vocabulary = listOf("") +
        model("ppocrv6_dict.txt", "4f0f8971ecb95e3a4d278985d6eaac154413e81fda0b4c941db17389580e9e9b").readLines() +
        listOf(" ")
    private val detector: OrtSession
    private val recognizer: OrtSession

    init {
        val det = model("det/manga_det.onnx", "97c434ae8deaad83513fb132b605d5085a3af8ffac2cb15e2aa096815c206172")
        val rec = model("rec/manga_rec.onnx", "5288bd221a9a047c6b7d1ff56bb98de8c875fb613df98ebe8754946448bda540")
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(3)
            options.setInterOpNumThreads(1)
            detector = env.createSession(det.path, options)
            recognizer = try {
                env.createSession(rec.path, options)
            } catch (e: Exception) {
                detector.close()
                throw e
            }
        }
    }

    private fun model(path: String, hash: String): File {
        val file = File(directory, path.substringAfterLast('/'))
        val revision = "d65838996a00ef6b1c73ca3a700d7a8c5fbbef8a"
        val url = URL("https://huggingface.co/Kellenok/PP-OCRv6_manga/resolve/$revision/$path")
        if (file.exists()) return file
        val tmp = File.createTempFile("ocr", ".part", directory)
        try {
            val connection = url.openConnection().apply {
                connectTimeout = 15000
                readTimeout = 30000
            }
            val digest = MessageDigest.getInstance("SHA-256")
            java.security.DigestInputStream(connection.getInputStream(), digest).use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } == hash)
            check(tmp.renameTo(file))
            return file
        } finally {
            tmp.delete()
        }
    }

    private fun run(session: OrtSession, image: Bitmap, w: Int, h: Int): FloatBuffer {
        val resized = Bitmap.createScaledBitmap(image, w, h, true)
        val size = w * h
        val pixels = IntArray(size)
        resized.getPixels(pixels, 0, w, 0, 0, w, h)
        if (resized !== image) resized.recycle()
        val data = FloatArray(size * 3)
        val means = floatArrayOf(0.485f, 0.456f, 0.406f)
        val deviations = floatArrayOf(0.229f, 0.224f, 0.225f)
        // Match the reference OpenCV BGR input, planar NCHW.
        for (channel in 0..2) {
            val mean = if (session === detector) means[channel] else 0.5f
            val std = if (session === detector) deviations[channel] else 0.5f
            for (i in pixels.indices) {
                val value = (pixels[i] ushr (8 * channel)) and 255
                data[channel * size + i] = (value / 255f - mean) / std
            }
        }
        val shape = longArrayOf(1, 3, h.toLong(), w.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { input ->
            session.run(mapOf(session.inputNames.first() to input)).use { output ->
                return (output[0] as OnnxTensor).floatBuffer
            }
        }
    }

    override fun detect(frame: Bitmap): List<Rect> {
        val scale = 960f / max(frame.width, frame.height)
        fun aligned(n: Int) = max(1, (n * scale / 32).roundToInt()) * 32
        val w = aligned(frame.width)
        val h = aligned(frame.height)
        val map = run(detector, frame, w, h)
        check(map.remaining() == w * h)
        val scores = FloatArray(w * h).also { map.get(it) }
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
            run(recognizer, crop, width, 48)
        } finally {
            if (crop !== frame) crop.recycle()
        }
        check(output.remaining() % vocabulary.size == 0)
        val ids = IntArray(output.remaining() / vocabulary.size)
        val scores = FloatArray(ids.size) { Float.NEGATIVE_INFINITY }
        for (t in ids.indices) {
            for (v in vocabulary.indices) {
                val score = output.get()
                if (score > scores[t]) {
                    scores[t] = score
                    ids[t] = v
                }
            }
        }
        return decodeLiveLine(ids, scores, vocabulary)
    }

    override fun close() {
        recognizer.close()
        detector.close()
    }
}
