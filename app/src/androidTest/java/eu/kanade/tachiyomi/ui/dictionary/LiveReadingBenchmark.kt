package eu.kanade.tachiyomi.ui.dictionary

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Debug
import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chimahon.ocr.LiveBox
import chimahon.ocr.LiveFrame
import chimahon.ocr.LiveLine
import chimahon.ocr.LiveOcr
import chimahon.ocr.LiveViewport
import chimahon.ocr.window
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.system.measureNanoTime
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in with -e liveBench record|compare. Never installs models or captures the screen. */
@RunWith(AndroidJUnit4::class)
class LiveReadingBenchmark {
    private val tag = "LiveBench"
    private val view = LiveViewport(1080, 2160)
    private val samples = listOf(
        "今日は晴れです。" to LiveBox(40, 100, 520, 154),
        "カタカナと人々" to LiveBox(44, 280, 488, 334),
        "𠮷野家と薔薇" to LiveBox(44, 420, 400, 474),
        "縦書きの日本語" to LiveBox(840, 220, 894, 570),
        "長い文章でも正しい位置を選択できるか確認します。" to LiveBox(30, 850, 1050, 894),
    )

    @Test
    fun compareOnDevice() {
        val args = InstrumentationRegistry.getArguments()
        val mode = args.getString("liveBench")
        assumeTrue(mode == "record" || mode == "compare")
        check(Process.is64Bit() && "arm64-v8a" in Build.SUPPORTED_64_BIT_ABIS)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val backend = args.getString("engine", "chimahon.local.ocr.MangaLiveOcr")
        val detail = args.getString("detail", "736").toInt()
        val iterations = args.getString("iterations", "30").toInt().coerceIn(5, 500)
        val file = File(context.filesDir, "live-reading-reference.json")
        val reference = if (mode == "compare") JSONObject(file.readText()) else null
        val frame = fixture()
        val engine = Class.forName(backend).getConstructor(Context::class.java).newInstance(context) as LiveOcr
        val detection = ArrayList<Long>()
        val recognition = ArrayList<Long>()
        val output = JSONObject().put("backend", backend).put("detail", detail)
        val lines = JSONArray()
        var boxes = emptyList<LiveBox>()
        var peakPss = Debug.getPss()
        try {
            runBlocking { engine.prepare(view, detail) {} }
            Log.i(tag, "backend=$backend detail=$detail coverage=${engine.executionCoverage}")
            repeat(iterations) {
                detection += measureNanoTime { boxes = engine.detect(frame, view.full) }
                for ((i, sample) in samples.withIndex()) {
                    val box = sample.second
                    val window = box.window(.5f)
                    lateinit var line: LiveLine
                    recognition += measureNanoTime { line = engine.recognize(frame, box, window) }
                    check(line.centers.all(Float::isFinite))
                    if (it == 0) {
                        val stepScale = line.timesteps * window.unpaddedWidth.toDouble() /
                            window.bucketWidth / (window.to - window.from)
                        lines.put(
                            i,
                            JSONObject().put("text", line.text).put("centers", JSONArray(line.centers))
                                .put("steps", stepScale),
                        )
                    }
                }
                peakPss = maxOf(peakPss, Debug.getPss())
            }
            output.put("lines", lines).put("boxes", JSONArray(boxes.map {
                JSONArray(listOf(it.left, it.top, it.right, it.bottom))
            }))
        } catch (e: ArithmeticException) {
            Log.e(tag, "Parity failed. NaN/Inf in model output", e)
            throw e
        } finally {
            engine.close()
        }
        val highWater = File("/proc/self/status").useLines { seq -> seq.firstOrNull { it.startsWith("VmHWM") } }
        Log.i(tag, "detMs=${summary(detection)} recMs=${summary(recognition)} peakPssKiB=$peakPss $highWater")
        val expected = samples.map { it.first }
        val actual = samples.indices.map { lines.getJSONObject(it).getString("text") }
        Log.i(tag, "NaN/Inf=0 boxes=${boxes.size} fixtureCER=${cer(expected, actual)}")
        check(boxes.isNotEmpty() && actual.any { it.isNotBlank() }) { "Empty OCR result" }
        if (reference == null) {
            file.writeText(output.toString())
            return
        }
        val original = reference.getJSONArray("lines")
        val texts = samples.indices.map { original.getJSONObject(it).getString("text") }
        val shifts = samples.indices.flatMap { i ->
            if (texts[i] != actual[i]) return@flatMap emptyList<Double>()
            val line = original.getJSONObject(i)
            val a = line.getJSONArray("centers")
            val b = lines.getJSONObject(i).getJSONArray("centers")
            check(a.length() == b.length())
            (0 until a.length()).map { abs(a.getDouble(it) - b.getDouble(it)) * line.getDouble("steps") }
        }
        val old = reference.getJSONArray("boxes")
        val available = boxes.toMutableList()
        val ious = (0 until old.length()).map { i ->
            val rect = old.getJSONArray(i)
            val box = LiveBox(rect.getInt(0), rect.getInt(1), rect.getInt(2), rect.getInt(3))
            fun iou(other: LiveBox): Double {
                val area = box.intersect(other)?.area ?: return 0.0
                return area.toDouble() / (box.area + other.area - area)
            }
            val best = available.maxByOrNull(::iou) ?: return@map 0.0
            iou(best).also { if (it > 0) available.remove(best) }
        }
        val error = cer(texts, actual)
        val shift = shifts.maxOrNull() ?: Double.POSITIVE_INFINITY
        Log.i(tag, "referenceCER=$error maxCTCShift=$shift meanIoU=${ious.average()} minIoU=${ious.minOrNull()}")
        check(error == 0.0 && shift <= 1.01 && ious.all { it >= .7 } && available.isEmpty())
    }

    private fun summary(samples: List<Long>): String {
        val sorted = samples.sorted()
        fun percentile(f: Double) = sorted[ceil(f * sorted.size).toInt() - 1] / 1e6
        return "median=${percentile(.5)},p95=${percentile(.95)},n=${sorted.size}"
    }

    private fun fixture(): LiveFrame {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        for ((text, box) in samples) {
            paint.textSize = box.thickness * .8f
            if (box.vertical) {
                text.forEachIndexed { index, c ->
                    canvas.drawText(c.toString(), box.left + 5f, box.top + 42f + index * 49f, paint)
                }
            } else {
                canvas.drawText(text, box.left + 3f, box.bottom - 10f, paint)
            }
        }
        val frame = LiveFrame(view.width, view.height)
        bitmap.copyPixelsToBuffer(frame.pixels)
        frame.pixels.rewind()
        bitmap.recycle()
        return frame
    }

    private fun cer(expected: List<String>, actual: List<String>): Double {
        var count = 0
        var distance = 0
        for (i in expected.indices) {
            val a = expected[i].codePoints().toArray()
            val b = actual[i].codePoints().toArray()
            count += a.size
            var row = IntArray(b.size + 1) { it }
            for (j in a.indices) {
                val next = IntArray(row.size)
                next[0] = j + 1
                for (k in b.indices) {
                    next[k + 1] = minOf(next[k] + 1, row[k + 1] + 1, row[k] + if (a[j] == b[k]) 0 else 1)
                }
                row = next
            }
            distance += row.last()
        }
        return distance.toDouble() / maxOf(1, count)
    }
}
