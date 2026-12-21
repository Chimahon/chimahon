package chimahon.local.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import chimahon.ocr.Charspot
import chimahon.ocr.CharspotGrid
import chimahon.ocr.EngineLine
import chimahon.ocr.OcrLanguage
import chimahon.ocr.WritingDirection
import chimahon.ocr.charspotGrid
import chimahon.ocr.charspotVocabulary
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.floor
import org.json.JSONObject

/** muscgab/manga-ocr-charspot-nano v1.1.1. NMS and reading order are part of the ONNX graph. */
class CharspotNano(directory: File) : Charspot {
    private val vocabulary = JSONObject(File(directory, "vocab.json").readText()).getJSONArray("characters").let {
        charspotVocabulary(List(it.length()) { i -> it.getString(i) })
    }
    private val env = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setInterOpNumThreads(1)
        env.createSession(File(directory, "model.onnx").absolutePath, options)
    }

    override fun close() = session.close()

    override fun read(bitmap: Bitmap, lines: List<EngineLine>, language: OcrLanguage) = lines.map { line ->
        val box = line.bbox
        val x = floor(box.left * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
        val y = floor(box.top * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
        val w = ceil(box.right * bitmap.width).toInt().coerceIn(x + 1, bitmap.width) - x
        val h = ceil(box.bottom * bitmap.height).toInt().coerceIn(y + 1, bitmap.height) - y
        val grid = charspotGrid(w, h)
        val crop = Bitmap.createBitmap(bitmap, x, y, w, h)
        val pixels = try {
            input(crop, grid)
        } finally {
            if (crop !== bitmap) crop.recycle()
        }
        val shape = longArrayOf(1, 3, grid.height.toLong(), grid.width.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(pixels), shape).use { tensor ->
            session.run(mapOf("img" to tensor)).use { output ->
                fun tensor(name: String) = output.get(name).get() as OnnxTensor
                val ids = tensor("ids")
                val order = tensor("order")
                val boxes = tensor("boxes")
                val count = ids.info.shape.single()
                require(order.info.shape.single() == count && boxes.info.shape.contentEquals(longArrayOf(count, 4L)))
                val text = StringBuilder()
                val spans = mutableListOf<Float>()
                if (count > 0) {
                    val classes = ids.longBuffer
                    val sequence = order.longBuffer
                    val coords = boxes.floatBuffer
                    val vertical = line.writingDirection == WritingDirection.TTB
                    val axis = if (vertical) 1 else 0
                    val length = if (vertical) grid.imageHeight else grid.imageWidth
                    repeat(count.toInt()) {
                        val i = sequence.get().toInt()
                        require(i in 0 until count.toInt())
                        val token = vocabulary[classes[i].toInt()]
                        text.append(token)
                        val start = (coords[i * 4 + axis] / length).coerceIn(0f, 1f)
                        val end = (coords[i * 4 + axis + 2] / length).coerceIn(start, 1f)
                        repeat(token.length) { j ->
                            spans += start + (end - start) * j / token.length
                            spans += start + (end - start) * (j + 1) / token.length
                        }
                    }
                }
                if (text.isBlank()) line else EngineLine(text.toString(), box, line.writingDirection, language, spans)
            }
        }
    }

    private fun input(crop: Bitmap, grid: CharspotGrid): FloatArray {
        val w = grid.imageWidth
        val h = grid.imageHeight
        val resized = Bitmap.createScaledBitmap(crop, w, h, true)
        val rgb = IntArray(w * h)
        try {
            resized.getPixels(rgb, 0, w, 0, 0, w, h)
        } finally {
            if (resized !== crop) resized.recycle()
        }
        val plane = grid.width * grid.height
        val pixels = FloatArray(3 * plane)
        val border = IntArray(2 * (w + h))
        for (c in 0..2) {
            fun channel(i: Int) = (rgb[i] ushr (16 - 8 * c)) and 255
            for (i in 0 until w) {
                border[i] = channel(i)
                border[w + i] = channel((h - 1) * w + i)
            }
            for (j in 0 until h) {
                border[2 * w + j] = channel(j * w)
                border[2 * w + h + j] = channel(j * w + w - 1)
            }
            border.sort()
            val median = (border[w + h - 1] + border[w + h]) / 2
            pixels.fill(median.toFloat(), plane * c, plane * (c + 1))
            for (j in 0 until h) for (i in 0 until w) {
                pixels[c * plane + j * grid.width + i] = channel(j * w + i).toFloat()
            }
        }
        return pixels
    }
}
