package eu.kanade.tachiyomi.ui.reader.viewer

import android.graphics.Matrix
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import chimahon.ocr.OcrHitTester
import eu.kanade.tachiyomi.ui.controller.CursorGlyph
import eu.kanade.tachiyomi.ui.controller.TextCursorTarget

/**
 * The OCR text of the pages a viewer shows. Its characters are placed in the window, so the viewer has
 * to report every movement of its pages to the cursor.
 */
abstract class OcrCursorTarget : TextCursorTarget {
    /** The pages to read, in order. */
    protected abstract val views: List<ReaderPageImageView>

    /** The offset comes first because it tells most characters apart. */
    private data class Position(val offset: Int, val view: ReaderPageImageView, val block: OcrTextBlock)

    override fun glyphs(): List<CursorGlyph> = views
        .flatMap { view -> view.ocrBlocks.map { view to it } }
        // A text box across two pages is in both.
        .distinctBy { (_, block) -> block.sharedId ?: Any() }
        .flatMapIndexed { index, (view, block) -> glyphs(view, block, index) }

    override fun toWindow(rect: Rect) = rect

    override fun lookup(glyph: CursorGlyph) {
        val (offset, view, block) = glyph.id as Position
        if (!isLookupStartChar(block.fullText[offset])) return
        // A page that was panned only gets to its new place when it is drawn.
        view.postOnAnimation { view.post { view.lookUpOcr(block, offset) } }
    }

    /** How far to scroll to show [rect] with some room around it, or zero if it is already in view. */
    protected fun distanceTo(rect: Rect): Offset {
        val shown = viewport
        if (shown.intersect(rect) == rect) return Offset.Zero
        val room = shown.deflate(shown.minDimension / 4)
        return Offset(
            minOf(0f, rect.left - room.left) + maxOf(0f, rect.right - room.right),
            minOf(0f, rect.top - room.top) + maxOf(0f, rect.bottom - room.bottom),
        )
    }

    protected fun View.boundsInWindow(): Rect {
        val at = IntArray(2).also(::getLocationInWindow)
        return Rect(Offset(at[0].toFloat(), at[1].toFloat()), Size(width.toFloat(), height.toFloat()))
    }

    private fun glyphs(view: ReaderPageImageView, block: OcrTextBlock, index: Int): List<CursorGlyph> {
        val image = view.pageView as? OcrSubsamplingImageView ?: return emptyList()
        val at = IntArray(2).also(image::getLocationInWindow)
        val scale = generateSequence<View>(image) { it.parent as? View }.fold(1f) { scale, it -> scale * it.scaleX }
        val geometries = block.lineGeometries?.takeIf { it.size == block.lines.size } ?: block.evenLines()
        val starts = block.lines.runningFold(0) { start, line -> start + line.length }
        return buildList {
            for (line in block.orderedLineIndices()) {
                val text = block.lines[line]
                val geometry = geometries[line]
                val bounds = image.getLineRect(geometry, view.ocrBoxScaleX, view.ocrBoxScaleY) ?: return emptyList()
                val vertical = block.vertical || text.length > 1 &&
                    OcrHitTester.isLineVertical(false, bounds.left, bounds.top, bounds.right, bounds.bottom)
                val placement = Matrix().apply {
                    setRotate(geometry.rotation, bounds.centerX(), bounds.centerY())
                    postScale(scale, scale)
                    postTranslate(at[0].toFloat(), at[1].toFloat())
                }
                // Words written with spaces do not go on in the next line.
                var startsRun = isEmpty() || text.firstOrNull()?.let(::isCjkOrKanaChar) == false
                var i = 0
                while (i < text.length) {
                    val codePoint = text.codePointAt(i)
                    val end = i + Character.charCount(codePoint)
                    if (Character.isWhitespace(codePoint)) {
                        startsRun = true
                    } else {
                        val rect = image.getLineSubstringRect(
                            text, geometry, i, end, view.ocrBoxScaleX, view.ocrBoxScaleY, block.vertical,
                        ) ?: return emptyList()
                        val center = floatArrayOf(rect.centerX(), rect.centerY()).also(placement::mapPoints)
                        val size = Size(rect.width(), rect.height()) * scale
                        val place = Rect(Offset(center[0] - size.width / 2, center[1] - size.height / 2), size)
                        val id = Position(starts[line] + i, view, block)
                        add(CursorGlyph(id, codePoint, place, vertical, index, startsRun))
                        startsRun = false
                    }
                    i = end
                }
            }
        }
    }

    /** For text without the place of each line: the box shared out between them. */
    private fun OcrTextBlock.evenLines(): List<OcrLineGeometry> {
        val longest = lines.maxOf { it.length }.coerceAtLeast(1)
        val step = (if (vertical) xmax - xmin else ymax - ymin) / lines.size
        return lines.mapIndexed { i, line ->
            if (vertical) {
                OcrLineGeometry(xmax - step * (i + 1), ymin, xmax - step * i, ymin + (ymax - ymin) * line.length / longest)
            } else {
                OcrLineGeometry(xmin, ymin + step * i, xmax, ymin + step * (i + 1))
            }
        }
    }
}
