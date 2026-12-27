package chimahon.ocr

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint

/** Shared line renderer used by manga and novel OCR SSIV overlays. */
object OcrTextOverlayPainter {
    fun drawLine(
        canvas: Canvas,
        text: String,
        rect: RectF,
        rotation: Float,
        vertical: Boolean,
        density: Float,
        scaleCompensation: Float,
        minimumTextSize: Float = 8f * density,
        textPaint: TextPaint,
        backgroundPaint: Paint,
        borderPaint: Paint? = null,
        highlightPaint: Paint? = null,
        highlightRange: IntRange? = null,
        charSpans: List<Float>? = null,
        drawVerticalCharacter: ((Canvas, Char, Float, Float, Float, Paint) -> Unit)? = null,
        verticalCenter: ((Float, Int, Float, Char) -> Float)? = null,
    ) {
        if (text.isBlank() || rect.width() <= 0f || rect.height() <= 0f) return
        canvas.save()
        canvas.rotate(rotation, rect.centerX(), rect.centerY())
        canvas.drawRect(rect, backgroundPaint)
        borderPaint?.let { canvas.drawRect(rect, it) }

        if (vertical) {
            drawVertical(canvas, text, rect, density, scaleCompensation, minimumTextSize, textPaint, highlightPaint, highlightRange, charSpans, drawVerticalCharacter, verticalCenter)
        } else {
            drawHorizontal(canvas, text, rect, density, scaleCompensation, minimumTextSize, textPaint, highlightPaint, highlightRange, charSpans)
        }
        canvas.restore()
    }

    private fun drawHorizontal(
        canvas: Canvas,
        text: String,
        rect: RectF,
        density: Float,
        scaleCompensation: Float,
        minimumTextSize: Float,
        textPaint: TextPaint,
        highlightPaint: Paint?,
        highlightRange: IntRange?,
        charSpans: List<Float>?,
    ) {
        var low = minimumTextSize
        var high = rect.height() * 2f * scaleCompensation
        var best = low
        repeat(10) {
            val size = (low + high) / 2f
            textPaint.textSize = size
            val fontHeight = textPaint.fontMetrics.descent - textPaint.fontMetrics.ascent
            if (textPaint.measureText(text) <= rect.width() * 1.05f && fontHeight <= rect.height() * 1.05f) {
                best = size
                low = size + 0.1f
            } else {
                high = size - 0.1f
            }
        }
        textPaint.textSize = best
        textPaint.textAlign = Paint.Align.CENTER
        val baseline = -(textPaint.fontMetrics.ascent + textPaint.fontMetrics.descent) / 2f
        val lineW = rect.width()
        val strokeOnlyHighlight = highlightPaint != null && highlightPaint.style == Paint.Style.STROKE
        if (strokeOnlyHighlight && highlightRange != null) {
            val start = highlightRange.first.coerceIn(0, text.length)
            val end = (highlightRange.last + 1).coerceIn(0, text.length)
            if (end > start) {
                val (sFrac, eFrac) = OcrHitTester.rangeSpan(text, start, end, vertical = false, charSpans = charSpans)
                val halfStroke = highlightPaint!!.strokeWidth * 0.5f
                canvas.drawRect(
                    rect.left + lineW * sFrac + halfStroke,
                    rect.top + halfStroke,
                    rect.left + lineW * eFrac - halfStroke,
                    rect.bottom - halfStroke,
                    highlightPaint,
                )
            }
        }
        text.forEachIndexed { index, char ->
            val (sFrac, eFrac) = OcrHitTester.charSpan(text, index, vertical = false, charSpans = charSpans)
            val charLeft = rect.left + lineW * sFrac
            val charRight = rect.left + lineW * eFrac
            if (!strokeOnlyHighlight && highlightRange?.contains(index) == true) {
                highlightPaint?.let { canvas.drawRect(charLeft, rect.top, charRight, rect.bottom, it) }
            }
            if (textPaint.alpha > 0) {
                canvas.drawText(char.toString(), (charLeft + charRight) * 0.5f, rect.centerY() + baseline, textPaint)
            }
        }
    }

    private fun drawVertical(
        canvas: Canvas,
        text: String,
        rect: RectF,
        density: Float,
        scaleCompensation: Float,
        minimumTextSize: Float,
        textPaint: TextPaint,
        highlightPaint: Paint?,
        highlightRange: IntRange?,
        charSpans: List<Float>?,
        drawVerticalCharacter: ((Canvas, Char, Float, Float, Float, Paint) -> Unit)?,
        verticalCenter: ((Float, Int, Float, Char) -> Float)?,
    ) {
        val lineH = rect.height()
        val hasExactSpans = charSpans != null && charSpans.size == text.length * 2
        val step = lineH / text.length.coerceAtLeast(1)
        var low = minimumTextSize
        var high = minOf(rect.width(), step) * 2f * scaleCompensation
        var best = low
        repeat(10) {
            val size = (low + high) / 2f
            textPaint.textSize = size
            val fontHeight = textPaint.fontMetrics.descent - textPaint.fontMetrics.ascent
            if (textPaint.measureText(text.take(1)) <= rect.width() * 1.05f && fontHeight <= step * 1.05f) {
                best = size
                low = size + 0.1f
            } else {
                high = size - 0.1f
            }
        }
        textPaint.textSize = best
        textPaint.textAlign = Paint.Align.CENTER
        val baseline = -(textPaint.fontMetrics.ascent + textPaint.fontMetrics.descent) / 2f
        val strokeOnlyHighlight = highlightPaint != null && highlightPaint.style == Paint.Style.STROKE
        if (strokeOnlyHighlight && highlightRange != null) {
            val start = highlightRange.first.coerceIn(0, text.length)
            val end = (highlightRange.last + 1).coerceIn(0, text.length)
            if (end > start) {
                val (sFrac, eFrac) = OcrHitTester.rangeSpan(text, start, end, vertical = true, charSpans = charSpans)
                val halfStroke = highlightPaint!!.strokeWidth * 0.5f
                canvas.drawRect(
                    rect.left + halfStroke,
                    rect.top + lineH * sFrac + halfStroke,
                    rect.right - halfStroke,
                    rect.top + lineH * eFrac - halfStroke,
                    highlightPaint,
                )
            }
        }
        text.forEachIndexed { index, char ->
            val (sFrac, eFrac) = OcrHitTester.charSpan(text, index, vertical = true, charSpans = charSpans)
            val charTop = rect.top + lineH * sFrac
            val charBottom = rect.top + lineH * eFrac
            if (!strokeOnlyHighlight && highlightRange?.contains(index) == true) {
                highlightPaint?.let { canvas.drawRect(rect.left, charTop, rect.right, charBottom, it) }
            }
            if (textPaint.alpha > 0) {
                val y = if (hasExactSpans) {
                    (charTop + charBottom) * 0.5f
                } else {
                    verticalCenter?.invoke(rect.top, index, step, char) ?: rect.top + step * (index + 0.5f)
                }
                if (drawVerticalCharacter != null) {
                    drawVerticalCharacter(canvas, char, rect.centerX(), y, baseline, textPaint)
                } else {
                    canvas.drawText(char.toString(), rect.centerX(), y + baseline, textPaint)
                }
            }
        }
    }
}
