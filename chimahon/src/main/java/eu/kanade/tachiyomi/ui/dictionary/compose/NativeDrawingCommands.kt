package eu.kanade.tachiyomi.ui.dictionary.compose

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF

/** Float record from dc_body_characters. Offsets are UTF-16 units within the drawing. */
private object BodyCharacter {
    const val STRIDE = 7
    const val OFFSET = 0
    const val CODE_POINT = 1
    const val CONTEXT = 2
    const val X = 3
    const val Y = 4
    const val WIDTH = 5
    const val HEIGHT = 6
}

/** Immutable native-generated commands; hit testing, selection and text are native too. */
internal class NativeCommandSurface(
    private val drawing: NativePortableDrawing,
    private val source: Int,
    private val scale: Float,
    override val width: Int,
    override val height: Int,
    override val x: Int = 0,
    override val y: Int = 0,
    private val headword: String? = null,
    private val textColor: Int? = null,
) : NativeGlossaryItem {
    private val viewport = Rect()
    @Volatile private var raster: Bitmap? = null
    private val rasterBounds = Rect()
    private val bitmapSource = Rect()
    // 1:1 blit: filtering would sample the same pixels and only costs time.
    private val bitmapPaint = Paint()
    private var rasterColor: Int? = null
    val hasStaleFonts: Boolean get() = false
    val text: String by lazy { drawing.text(source) }

    private fun copyWith(
        nx: Int = x,
        ny: Int = y,
        nhw: String? = headword,
        nColor: Int? = textColor,
    ): NativeCommandSurface = NativeCommandSurface(drawing, source, scale, width, height, nx, ny, nhw, nColor).also { next ->
        if (nColor == textColor) {
            synchronized(this) {
                val existing = raster
                if (existing != null && !rasterBounds.isEmpty && rasterColor == textColor) {
                    next.raster = existing
                    next.rasterBounds.set(rasterBounds)
                    next.rasterColor = rasterColor
                }
            }
        }
    }

    override fun moved(dx: Int, dy: Int) = copyWith(nx = x + dx, ny = y + dy)

    fun asHeadword(expression: String) = copyWith(nhw = expression)

    fun tinted(color: Int) = copyWith(nColor = color)

    fun lookupAt(px: Float, py: Float): String? = hitAt(px, py)?.lookup

    fun hitAt(px: Float, py: Float): NativeGlossaryHit? {
        val result = drawing.hitAt(source, (px - x) / scale, (py - y) / scale) ?: return null
        val href = result.getOrNull(6).orEmpty()
        if (href.isNotEmpty()) return NativeGlossaryHit(href = href).also { it.surface = this }
        val character = result[5].toInt()
        if (headword != null) {
            if (character < 0) return null
            val char = character.toChar()
            val kanji = Character.UnicodeScript.of(char.code) == Character.UnicodeScript.HAN
            return NativeGlossaryHit(lookup = if (kanji) char.toString() else headword, kanji = kanji)
                .also { it.surface = this; it.textOffset = result[2].toInt() }
        }
        val word = result[0]
        if (word.isEmpty()) return null
        return NativeGlossaryHit(lookup = word, sentence = result[1], sentenceOffset = result[4].toInt())
            .also { it.surface = this; it.textOffset = result[3].toInt() }
    }

    fun selectionRects(offset: Int, codePoints: Int): List<RectF> {
        val flat = drawing.selectionRects(source, offset, codePoints)
        return List(flat.size / 4) { index ->
            val left = x + flat[index * 4] * scale
            val top = y + flat[index * 4 + 1] * scale
            RectF(left, top, left + flat[index * 4 + 2] * scale, top + flat[index * 4 + 3] * scale)
        }
    }

    fun nearestCharRange(px: Float, py: Float): IntArray? =
        drawing.nearestCharRange(source, (px - x) / scale, (py - y) / scale)

    fun sourceBounds(): IntArray? = drawing.sourceBounds(source)

    fun rangeRects(startOffset: Int, endOffset: Int): List<RectF> {
        val flat = drawing.rangeRects(source, startOffset, endOffset)
        return List(flat.size / 4) { index ->
            val left = x + flat[index * 4] * scale
            val top = y + flat[index * 4 + 1] * scale
            RectF(left, top, left + flat[index * 4 + 2] * scale, top + flat[index * 4 + 3] * scale)
        }
    }

    /** The characters to stand on, as part of the [surface]th text of a document. */
    fun characters(surface: Int): List<NativeGlossaryCharacter> {
        val flat = drawing.bodyCharacters(source)
        return List(flat.size / BodyCharacter.STRIDE) { index ->
            val base = index * BodyCharacter.STRIDE
            val left = x + flat[base + BodyCharacter.X] * scale
            val top = y + flat[base + BodyCharacter.Y] * scale
            val right = left + flat[base + BodyCharacter.WIDTH] * scale
            val bottom = top + flat[base + BodyCharacter.HEIGHT] * scale
            NativeGlossaryCharacter(
                surface,
                offset = flat[base + BodyCharacter.OFFSET].toInt(),
                codePoint = flat[base + BodyCharacter.CODE_POINT].toInt(),
                run = flat[base + BodyCharacter.CONTEXT].toInt(),
                bounds = RectF(left, top, right, bottom),
            )
        }.sortedBy { it.offset }
    }

    fun rangeText(startOffset: Int, endOffset: Int): String =
        drawing.rangeText(source, startOffset, endOffset)

    @Synchronized
    fun preRasterize(maxHeightPx: Int): Int {
        if (width <= 0 || height <= 0 || maxHeightPx <= 0) return 0
        val h = minOf(height, maxHeightPx)
        val w = width
        if (raster != null && rasterColor == textColor &&
            rasterBounds.left == 0 && rasterBounds.top == 0 &&
            rasterBounds.right >= w && rasterBounds.bottom >= h
        ) {
            return h
        }
        val pixels = raster?.takeIf { it.width >= w && it.height >= h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { raster = it }
        drawing.raster(source, scale, 0, 0, w, h, pixels, textColor)
        rasterBounds.set(0, 0, w, h)
        rasterColor = textColor
        return h
    }

    @Synchronized
    fun clearRaster() {
        raster = null
        rasterBounds.setEmpty()
    }

    @Synchronized
    override fun draw(canvas: Canvas, paint: Paint) {
        val checkpoint = canvas.save()
        try {
            canvas.translate(x.toFloat(), y.toFloat())
            if (headword != null) canvas.clipRect(0, 0, width, height)
            if (!canvas.getClipBounds(viewport) || !viewport.intersect(0, 0, width, height)) return
            val w = viewport.width()
            val h = viewport.height()
            var bitmap = raster
            val hit = bitmap != null && rasterColor == textColor && rasterBounds.contains(viewport)
            if (!hit) {
                val resized = bitmap == null || bitmap.width < w || bitmap.height < h
                if (resized) {
                    bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    raster = bitmap
                }
                val pixels = checkNotNull(bitmap)
                drawing.raster(source, scale, viewport.left, viewport.top, w, h, pixels, textColor)
                rasterBounds.set(viewport)
                rasterColor = textColor
                bitmapSource.set(0, 0, w, h)
                canvas.drawBitmap(pixels, bitmapSource, viewport, bitmapPaint)
            } else {
                val pixels = checkNotNull(bitmap)
                bitmapSource.set(
                    viewport.left - rasterBounds.left,
                    viewport.top - rasterBounds.top,
                    viewport.right - rasterBounds.left,
                    viewport.bottom - rasterBounds.top,
                )
                canvas.drawBitmap(pixels, bitmapSource, viewport, bitmapPaint)
            }
        } finally { canvas.restoreToCount(checkpoint) }
    }
}
