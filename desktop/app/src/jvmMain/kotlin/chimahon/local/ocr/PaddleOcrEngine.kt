package chimahon.local.ocr

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import chimahon.ocr.EngineLine
import chimahon.ocr.NormalizedBBox
import chimahon.ocr.OcrBitmapDecoder
import chimahon.ocr.OcrLanguage
import chimahon.ocr.WritingDirection
import java.io.Closeable
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore

data class PaddleOcrOptions(
    val thresh: Float = 0.15f,
    val boxThresh: Float = 0.25f,
    val unclipRatio: Float = 1.40f,
    val filterFurigana: Boolean = false,
    val numThreads: Int = 4,
)

data class PaddleOcrResult(
    val lines: List<EngineLine>,
    val totalMs: Long,
    val prepMs: Long,
    val detMs: Long,
    val postMs: Long,
    val cropMs: Long,
    val recMs: Long,
    val rawBoxCount: Int,
    val furiganaCount: Int,
) {
    val benchmark: String
        get() = "Total: ${totalMs}ms (Prep: ${prepMs}ms, Det: ${detMs}ms, Post: ${postMs}ms, Crop: ${cropMs}ms, Rec: ${recMs}ms) | Boxes: $rawBoxCount, Lines: ${lines.size}"
}

class PaddleOcrEngine(
    context: Context,
) : chimahon.ocr.OcrEngine, Closeable {
    private val TAG = "PaddleOcrEngine"
    private val appContext = context.applicationContext

    override val name: String = "Paddle OCR"

    @Volatile
    private var isInitialized = false

    companion object {
        private const val MODEL_DIR = "paddle_ocr"
        private const val DET_PARAM = "manga_det_fp16.param"
        private const val DET_BIN = "manga_det_fp16.bin"
        private const val REC_PARAM = "manga_rec_fp16.param"
        private const val REC_BIN = "manga_rec_fp16.bin"
        private const val DICT_TXT = "ppocrv6_dict.txt"

        private val INFER_PERMITS: Int =
            if (Runtime.getRuntime().availableProcessors() >= 8) 2 else 1

        private val lock = Any()
        private val inferPermits = Semaphore(INFER_PERMITS)

        internal fun desktopPlatform(): String? {
            val os = System.getProperty("os.name").lowercase()
            val arch = System.getProperty("os.arch").lowercase()
            val isX64 = arch == "amd64" || arch == "x86_64" || arch == "x64"
            if (!isX64) return null
            return when {
                "win" in os -> "windows-x64"
                "linux" in os -> "linux-x64"
                else -> null
            }
        }

        internal fun nativeLibName(platform: String): String =
            if (platform.startsWith("windows")) "libpaddle_ocr.dll" else "libpaddle_ocr.so"
    }

    private val deviceThreads: Int by lazy {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        if (cores >= 8) 4 else (cores / 2).coerceAtLeast(1)
    }

    fun init(): Boolean = init(PaddleOcrOptions(numThreads = deviceThreads))

    fun init(options: PaddleOcrOptions): Boolean = synchronized(lock) {
        if (isInitialized) return true

        val platform = desktopPlatform()
        if (platform == null) {
            Log.e(TAG, "Unsupported desktop OS/arch: ${System.getProperty("os.name")} / ${System.getProperty("os.arch")}")
            return false
        }

        val modelDir = File(appContext.filesDir, MODEL_DIR)
        val libFile = File(File(modelDir, "lib/$platform"), nativeLibName(platform))
        if (!libFile.isFile) {
            Log.w(TAG, "Missing desktop Paddle native library: ${libFile.absolutePath}")
            return false
        }

        try {
            System.load(libFile.absolutePath)
            Log.i(TAG, "${libFile.name} loaded from ${libFile.absolutePath}")
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "Failed to load ${libFile.absolutePath}", e)
            return false
        }

        val start = SystemClock.elapsedRealtime()
        val success = nativeInit(
            detParamAbsPath = File(modelDir, DET_PARAM).absolutePath,
            detBinAbsPath = File(modelDir, DET_BIN).absolutePath,
            recParamAbsPath = File(modelDir, REC_PARAM).absolutePath,
            recBinAbsPath = File(modelDir, REC_BIN).absolutePath,
            dictAbsPath = File(modelDir, DICT_TXT).absolutePath,
            numThreads = options.numThreads,
        )
        if (success) {
            isInitialized = true
            val elapsed = SystemClock.elapsedRealtime() - start
            Log.i(TAG, "Paddle OCR engine initialized in ${elapsed}ms")
        } else {
            Log.e(TAG, "Failed to initialize Paddle OCR engine from ${modelDir.absolutePath}")
        }
        return success
    }

    fun isInitialized(): Boolean = isInitialized

    override suspend fun recognize(
        bytes: ByteArray,
        language: OcrLanguage,
    ): List<EngineLine> {
        inferPermits.acquire()
        try {
            if (!isInitialized) {
                init()
            }
            if (!isInitialized) return emptyList()
            val bitmap = try {
                OcrBitmapDecoder.decode(bytes)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to decode image for paddle OCR", e)
                return emptyList()
            }
            return try {
                recognizeLocked(bitmap, PaddleOcrOptions(numThreads = deviceThreads), language).lines
            } finally {
                bitmap.recycle()
            }
        } finally {
            inferPermits.release()
        }
    }

    private fun recognizeLocked(
        bitmap: Bitmap,
        options: PaddleOcrOptions,
        language: OcrLanguage,
    ): PaddleOcrResult {
        if (!isInitialized) {
            init(options)
        }
        if (!isInitialized) {
            return PaddleOcrResult(emptyList(), 0, 0, 0, 0, 0, 0, 0, 0)
        }

        val software = if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: return PaddleOcrResult(emptyList(), 0, 0, 0, 0, 0, 0, 0, 0)
        }
        try {
            val raw = nativeProcess(
                bitmap = software,
                thresh = options.thresh,
                boxThresh = options.boxThresh,
                unclipRatio = options.unclipRatio,
                filterFurigana = options.filterFurigana,
                numThreads = options.numThreads,
            )
            val result = parseOutput(raw, language, software.width, software.height)
            Log.i(TAG, "recognize: ${result.benchmark}")
            return result
        } finally {
            if (software !== bitmap) software.recycle()
        }
    }

    private fun parseOutput(raw: String, language: OcrLanguage, imgW: Int, imgH: Int): PaddleOcrResult {
        if (raw.isBlank()) return PaddleOcrResult(emptyList(), 0, 0, 0, 0, 0, 0, 0, 0)

        var totalMs = 0L
        var prepMs = 0L
        var detMs = 0L
        var postMs = 0L
        var cropMs = 0L
        var recMs = 0L
        var rawBoxCount = 0
        var furiganaCount = 0
        val lines = mutableListOf<EngineLine>()

        val rawLines = raw.split("\n")
        for (lineStr in rawLines) {
            if (lineStr.isBlank()) continue
            if (lineStr.startsWith("TIMING|")) {
                val parts = lineStr.split("|")
                if (parts.size >= 8) {
                    totalMs = parts[1].toLongOrNull() ?: 0L
                    prepMs = parts[2].toLongOrNull() ?: 0L
                    detMs = parts[3].toLongOrNull() ?: 0L
                    postMs = parts[4].toLongOrNull() ?: 0L
                    cropMs = parts[5].toLongOrNull() ?: 0L
                    recMs = parts[6].toLongOrNull() ?: 0L
                    rawBoxCount = parts[7].toIntOrNull() ?: 0
                }
            } else if (lineStr.startsWith("LINE|")) {
                val parts = lineStr.split("|", limit = 8)
                if (parts.size >= 8) {
                    val bboxCoords = parts[3].split(",")
                    val ptsCoords = parts[4].split(",")
                    val isVertical = (parts[5] == "1")
                    val isFurigana = (parts[6] == "1")
                    val text = parts[7]

                    if (isFurigana) furiganaCount++
                    if (text.isBlank()) continue

                    if (bboxCoords.size == 4) {
                        val left = bboxCoords[0].toDoubleOrNull() ?: continue
                        val top = bboxCoords[1].toDoubleOrNull() ?: continue
                        val right = bboxCoords[2].toDoubleOrNull() ?: continue
                        val bottom = bboxCoords[3].toDoubleOrNull() ?: continue

                        lines.add(
                            EngineLine(
                                text = text,
                                bbox = NormalizedBBox(
                                    left = left,
                                    top = top,
                                    right = right,
                                    bottom = bottom,
                                    rotation = quadRotation(ptsCoords, imgW, imgH),
                                ),
                                writingDirection = if (isVertical) WritingDirection.TTB else WritingDirection.LTR,
                                language = language,
                            ),
                        )
                    }
                }
            } else if (lineStr.startsWith("CHARPOS|") && lines.isNotEmpty()) {
                val payload = lineStr.removePrefix("CHARPOS|")
                val spans = payload.split(",").mapNotNull { it.toFloatOrNull() }
                val last = lines.last()
                if (spans.size == last.text.length * 2) {
                    lines[lines.lastIndex] = last.copy(charSpans = closeSpanGaps(spans))
                }
            }
        }

        return PaddleOcrResult(
            lines = lines,
            totalMs = totalMs,
            prepMs = prepMs,
            detMs = detMs,
            postMs = postMs,
            cropMs = cropMs,
            recMs = recMs,
            rawBoxCount = rawBoxCount,
            furiganaCount = furiganaCount,
        )
    }

    private fun closeSpanGaps(spans: List<Float>): List<Float> {
        val count = spans.size / 2
        if (count <= 0) return spans
        val out = FloatArray(spans.size) { spans[it].coerceIn(0f, 1f) }
        out[0] = 0f
        for (i in 0 until count - 1) {
            val endI = out[i * 2 + 1]
            val startNext = out[(i + 1) * 2]
            if (startNext > endI) {
                val mid = (endI + startNext) * 0.5f
                out[i * 2 + 1] = mid
                out[(i + 1) * 2] = mid
            }
        }
        out[(count - 1) * 2 + 1] = 1f
        return out.toList()
    }

    private fun quadRotation(ptsCoords: List<String>, imgW: Int, imgH: Int): Double {
        if (ptsCoords.size != 8 || imgW <= 0 || imgH <= 0) return 0.0
        val x1 = ptsCoords[0].toDoubleOrNull() ?: return 0.0
        val y1 = ptsCoords[1].toDoubleOrNull() ?: return 0.0
        val x2 = ptsCoords[2].toDoubleOrNull() ?: return 0.0
        val y2 = ptsCoords[3].toDoubleOrNull() ?: return 0.0
        val dx = (x2 - x1) * imgW
        val dy = (y2 - y1) * imgH
        if (dx == 0.0 && dy == 0.0) return 0.0
        var angle = atan2(dy, dx)
        while (angle > PI / 4) angle -= PI / 2
        while (angle < -PI / 4) angle += PI / 2
        return if (abs(angle) < 0.05) 0.0 else angle
    }

    fun destroy() {
        runBlocking {
            repeat(INFER_PERMITS) { inferPermits.acquire() }
        }
        try {
            synchronized(lock) {
                if (isInitialized) {
                    try {
                        nativeRelease()
                    } catch (_: Throwable) {
                    }
                    isInitialized = false
                    Log.i(TAG, "Paddle OCR Engine closed")
                }
            }
        } finally {
            repeat(INFER_PERMITS) { inferPermits.release() }
        }
    }

    override fun close() {
        destroy()
    }

    private external fun nativeInit(
        detParamAbsPath: String,
        detBinAbsPath: String,
        recParamAbsPath: String,
        recBinAbsPath: String,
        dictAbsPath: String,
        numThreads: Int,
    ): Boolean

    private external fun nativeProcess(
        bitmap: Bitmap,
        thresh: Float,
        boxThresh: Float,
        unclipRatio: Float,
        filterFurigana: Boolean,
        numThreads: Int,
    ): String

    private external fun nativeRelease()
}
