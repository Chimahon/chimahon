package chimahon.local.ocr

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import chimahon.ocr.EngineLine
import chimahon.ocr.NormalizedBBox
import chimahon.ocr.OcrBitmapDecoder
import chimahon.ocr.OcrHitTester
import chimahon.ocr.OcrLanguage
import chimahon.ocr.OcrPreprocessor
import chimahon.ocr.WritingDirection
import desktop.ocr.ScreenAiNative
import java.io.Closeable
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber

class LensEngine(private val context: Context) : chimahon.ocr.OcrEngine, Closeable {

    override val name: String = "Local OCR"

    @Volatile
    private var initialized = false

    private val lock = Any()

    private val assetRoot: File
        get() = File(context.filesDir, "screenai_models")

    fun init(): Boolean = synchronized(lock) {
        if (initialized) return true
        val start = SystemClock.elapsedRealtime()
        if (!ScreenAiNative.ensureLoaded()) {
            Log.e(TAG, "chimahon_screenai_jni library is unavailable")
            return false
        }
        val root = assetRoot
        if (!root.isDirectory) {
            Log.w(TAG, "ScreenAI models directory missing: ${root.absolutePath}")
            return false
        }
        val ok = ScreenAiNative.nativeInit(root.absolutePath)
        initialized = ok
        val elapsed = SystemClock.elapsedRealtime() - start
        if (ok) {
            Log.i(TAG, "Desktop ScreenAI initialized in ${elapsed}ms from ${root.absolutePath}")
        } else {
            Log.w(
                TAG,
                "Desktop ScreenAI nativeInit failed (${elapsed}ms). Ensure chromescreenai native lib and gocr/gocr_models exist under ${root.absolutePath}",
            )
        }
        ok
    }

    fun isInitialized(): Boolean = initialized

    override suspend fun recognize(
        bytes: ByteArray,
        language: OcrLanguage,
    ): List<EngineLine> {
        if (!initialized && !init()) return emptyList()
        val decoded = try {
            OcrBitmapDecoder.decode(bytes)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode image for local OCR", e)
            return emptyList()
        }
        var workBitmap = decoded
        try {
            val maxDim = ScreenAiNative.nativeMaxDimension()
            if (maxDim > 0 && (decoded.width > maxDim || decoded.height > maxDim)) {
                val scale = min(maxDim.toFloat() / decoded.width, maxDim.toFloat() / decoded.height)
                val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
                val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
                workBitmap = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
            }
            val w = workBitmap.width
            val h = workBitmap.height
            if (w <= 0 || h <= 0) return emptyList()

            val argb = IntArray(w * h)
            workBitmap.getPixels(argb, 0, w, 0, 0, w, h)
            val rgba = argbToPremulRgba(argb)
            val protoBytes = ScreenAiNative.nativePerformOCR(rgba, w, h, false)
                ?: return emptyList()
            if (protoBytes.isEmpty()) return emptyList()

            val annotation = PROTO.decodeFromByteArray<VaVisualAnnotation>(protoBytes)
            return toEngineLines(annotation, w, h, language)
        } catch (e: Exception) {
            Log.w(TAG, "Local ScreenAI recognize failed", e)
            return emptyList()
        } finally {
            if (workBitmap !== decoded) workBitmap.recycle()
            decoded.recycle()
        }
    }

    fun destroy() = synchronized(lock) {
        if (initialized) {
            try {
                ScreenAiNative.nativeShutdown()
            } catch (_: Throwable) {
            }
            initialized = false
        }
    }

    override fun close() {
        destroy()
    }

    private fun argbToPremulRgba(argb: IntArray): ByteArray {
        val out = ByteArray(argb.size * 4)
        for (i in argb.indices) {
            val c = argb[i]
            val a = (c ushr 24) and 0xFF
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val o = i * 4
            if (a == 255) {
                out[o] = r.toByte()
                out[o + 1] = g.toByte()
                out[o + 2] = b.toByte()
                out[o + 3] = 255.toByte()
            } else if (a == 0) {
                out[o] = 0
                out[o + 1] = 0
                out[o + 2] = 0
                out[o + 3] = 0
            } else {
                out[o] = ((r * a) / 255).toByte()
                out[o + 1] = ((g * a) / 255).toByte()
                out[o + 2] = ((b * a) / 255).toByte()
                out[o + 3] = a.toByte()
            }
        }
        return out
    }

    private fun toEngineLines(
        annotation: VaVisualAnnotation,
        imgW: Int,
        imgH: Int,
        fallbackLanguage: OcrLanguage,
    ): List<EngineLine> {
        if (imgW <= 0 || imgH <= 0) return emptyList()
        val lines = ArrayList<EngineLine>(annotation.lines.size)
        for (line in annotation.lines) {
            val rect = line.boundingBox ?: continue
            val bbox = rectToNormalizedBox(rect, imgW, imgH) ?: continue
            val rawText = if (line.utf8String.isNotEmpty()) {
                line.utf8String
            } else {
                line.words.joinToString("") { w ->
                    w.utf8String + if (w.hasSpaceAfter) " " else ""
                }.trim()
            }
            val cleaned = OcrPreprocessor.clean(rawText)
            if (cleaned.isBlank()) continue

            val dir = when (line.direction) {
                3 -> WritingDirection.TTB
                2 -> WritingDirection.RTL
                1 -> WritingDirection.LTR
                else -> if (rect.width <= rect.height) WritingDirection.TTB else WritingDirection.LTR
            }
            val lang = LANGUAGE_MAP[line.language.lowercase()] ?: fallbackLanguage
            val spans = buildCharSpans(
                cleanedLineText = cleaned,
                lineBox = bbox,
                isVertical = dir == WritingDirection.TTB,
                line = line,
                imgW = imgW,
                imgH = imgH,
            )
            lines.add(
                EngineLine(
                    text = cleaned,
                    bbox = bbox,
                    writingDirection = dir,
                    language = lang,
                    charSpans = spans,
                ),
            )
        }
        return lines
    }

    private fun rectToNormalizedBox(rect: VaRect, imgW: Int, imgH: Int): NormalizedBBox? {
        if (rect.width <= 0 || rect.height <= 0) return null
        val angleRadRaw = Math.toRadians(rect.angle.toDouble())
        val cx: Double
        val cy: Double
        if (abs(angleRadRaw) > 1e-4) {
            val dx = rect.width * 0.5
            val dy = rect.height * 0.5
            cx = rect.x + dx * cos(angleRadRaw) - dy * sin(angleRadRaw)
            cy = rect.y + dx * sin(angleRadRaw) + dy * cos(angleRadRaw)
        } else {
            cx = rect.x + rect.width * 0.5
            cy = rect.y + rect.height * 0.5
        }
        val halfW = rect.width * 0.5
        val halfH = rect.height * 0.5
        val l = ((cx - halfW) / imgW).coerceIn(0.0, 1.0)
        val t = ((cy - halfH) / imgH).coerceIn(0.0, 1.0)
        val r = ((cx + halfW) / imgW).coerceIn(0.0, 1.0)
        val b = ((cy + halfH) / imgH).coerceIn(0.0, 1.0)
        if (r - l <= 0.0 || b - t <= 0.0) return null
        val folded = foldRotation(angleRadRaw)
        return NormalizedBBox(l, t, r, b, folded)
    }

    private fun foldRotation(radInput: Double): Double {
        var angle = radInput
        while (angle > PI / 4.0) angle -= PI / 2.0
        while (angle < -PI / 4.0) angle += PI / 2.0
        return if (abs(angle) < 0.05) 0.0 else angle
    }

    private fun buildCharSpans(
        cleanedLineText: String,
        lineBox: NormalizedBBox,
        isVertical: Boolean,
        line: VaLineBox,
        imgW: Int,
        imgH: Int,
    ): List<Float>? {
        val rawSymbols = line.words.flatMap { it.symbols }
        val tokens: List<Pair<String, NormalizedBBox>> = if (rawSymbols.isNotEmpty()) {
            rawSymbols.mapNotNull { sym ->
                val txt = OcrPreprocessor.clean(sym.utf8String).filterNot { it.isWhitespace() }
                val box = sym.boundingBox?.let { rectToNormalizedBox(it, imgW, imgH) }
                if (txt.isEmpty() || box == null) null else txt to box
            }
        } else {
            line.words.mapNotNull { word ->
                val txt = OcrPreprocessor.clean(word.utf8String).filterNot { it.isWhitespace() }
                val box = word.boundingBox?.let { rectToNormalizedBox(it, imgW, imgH) }
                if (txt.isEmpty() || box == null) null else txt to box
            }
        }
        if (tokens.isEmpty()) return null

        val axisLen = if (isVertical) lineBox.height else lineBox.width
        val axisStart = if (isVertical) lineBox.top else lineBox.left
        if (axisLen <= 0.0) return null

        val matched = ArrayList<Triple<IntRange, Float, Float>>(tokens.size)
        var cursor = 0
        var matchedChars = 0
        for ((tokText, tokBox) in tokens) {
            while (cursor < cleanedLineText.length && cleanedLineText[cursor].isWhitespace()) cursor++
            if (cursor >= cleanedLineText.length) break
            val idx = if (cleanedLineText.regionMatches(cursor, tokText, 0, tokText.length)) {
                cursor
            } else {
                val found = cleanedLineText.indexOf(tokText, cursor)
                if (found in cursor..(cursor + 4)) found else -1
            }
            if (idx < 0) continue

            val t0 = if (isVertical) tokBox.top else tokBox.left
            val t1 = if (isVertical) tokBox.bottom else tokBox.right
            val s0 = ((t0 - axisStart) / axisLen).toFloat().coerceIn(0f, 1f)
            val s1 = ((t1 - axisStart) / axisLen).toFloat().coerceIn(s0, 1f)
            matched.add(Triple(idx until (idx + tokText.length), s0, s1))
            matchedChars += tokText.length
            cursor = idx + tokText.length
        }
        if (matched.isEmpty() || matchedChars * 2 < cleanedLineText.length) return null

        val out = FloatArray(cleanedLineText.length * 2)
        var filledUntil = 0
        var prevEnd = 0f
        for ((range, rawStart, rawEnd) in matched) {
            val s0 = max(rawStart, prevEnd)
            val s1 = max(rawEnd, s0)
            if (range.first > filledUntil) {
                subdivideSpan(cleanedLineText, filledUntil, range.first, prevEnd, s0, out)
            }
            subdivideSpan(cleanedLineText, range.first, range.last + 1, s0, s1, out)
            filledUntil = range.last + 1
            prevEnd = s1
        }
        if (filledUntil < cleanedLineText.length) {
            subdivideSpan(cleanedLineText, filledUntil, cleanedLineText.length, prevEnd, 1f, out)
        }
        // Close inter-glyph gaps at midpoints so matched-word highlights form
        // one continuous solid strip instead of detached per-character bars.
        val count = cleanedLineText.length
        if (count > 0) {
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
        }
        return out.toList()
    }

    private fun subdivideSpan(
        text: String,
        startIdx: Int,
        endIdx: Int,
        spanStart: Float,
        spanEnd: Float,
        out: FloatArray,
    ) {
        if (startIdx >= endIdx) return
        var totalWeight = 0f
        for (idx in startIdx until endIdx) {
            totalWeight += OcrHitTester.charWeight(text[idx])
        }
        val span = (spanEnd - spanStart).coerceAtLeast(0f)
        var acc = 0f
        for (idx in startIdx until endIdx) {
            val w = if (totalWeight > 0f) OcrHitTester.charWeight(text[idx]) / totalWeight else 1f / (endIdx - startIdx)
            val c0 = spanStart + span * acc
            acc += w
            val c1 = if (idx == endIdx - 1) spanEnd else (spanStart + span * acc)
            out[idx * 2] = c0
            out[idx * 2 + 1] = max(c0, c1)
        }
    }

    @Serializable
    private data class VaVisualAnnotation(
        @ProtoNumber(2) val lines: List<VaLineBox> = emptyList(),
    )

    @Serializable
    private data class VaLineBox(
        @ProtoNumber(1) val words: List<VaWordBox> = emptyList(),
        @ProtoNumber(2) val boundingBox: VaRect? = null,
        @ProtoNumber(3) val utf8String: String = "",
        @ProtoNumber(4) val language: String = "",
        @ProtoNumber(7) val direction: Int = 0,
    )

    @Serializable
    private data class VaWordBox(
        @ProtoNumber(1) val symbols: List<VaSymbolBox> = emptyList(),
        @ProtoNumber(2) val boundingBox: VaRect? = null,
        @ProtoNumber(3) val utf8String: String = "",
        @ProtoNumber(6) val hasSpaceAfter: Boolean = false,
    )

    @Serializable
    private data class VaSymbolBox(
        @ProtoNumber(1) val boundingBox: VaRect? = null,
        @ProtoNumber(2) val utf8String: String = "",
    )

    @Serializable
    private data class VaRect(
        @ProtoNumber(1) val x: Int = 0,
        @ProtoNumber(2) val y: Int = 0,
        @ProtoNumber(3) val width: Int = 0,
        @ProtoNumber(4) val height: Int = 0,
        @ProtoNumber(5) val angle: Float = 0f,
    )

    companion object {
        private const val TAG = "LensEngine"
        private val PROTO = ProtoBuf { encodeDefaults = false }
        private val LANGUAGE_MAP = OcrLanguage.entries.associateBy { it.bcp47.lowercase() }
    }
}
