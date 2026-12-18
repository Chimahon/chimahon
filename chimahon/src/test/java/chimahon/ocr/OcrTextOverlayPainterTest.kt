package chimahon.ocr

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import io.mockk.every
import io.mockk.mockk
import io.mockk.verifyOrder
import org.junit.jupiter.api.Test

class OcrTextOverlayPainterTest {
    @Test
    fun clipsHorizontalTextToItsRotatedBackground() {
        verifyClipping(vertical = false)
    }

    @Test
    fun clipsVerticalTextToItsRotatedBackground() {
        verifyClipping(vertical = true)
    }

    private fun verifyClipping(vertical: Boolean) {
        val canvas = mockk<Canvas>(relaxed = true)
        val rect = mockk<RectF>(relaxed = true)
        every { rect.width() } returns 5f
        every { rect.height() } returns 5f
        val text = mockk<TextPaint>(relaxed = true)
        every { text.alpha } returns 255
        val background = mockk<Paint>()
        val highlight = mockk<Paint>()

        OcrTextOverlayPainter.drawLine(
            canvas = canvas,
            text = "字",
            rect = rect,
            rotation = 12f,
            vertical = vertical,
            density = 2f,
            scaleCompensation = 1f,
            textPaint = text,
            backgroundPaint = background,
            highlightPaint = highlight,
            highlightRange = 0..0,
        )

        verifyOrder {
            canvas.save()
            canvas.rotate(12f, any(), any())
            canvas.drawRect(rect, background)
            canvas.clipRect(rect)
            canvas.drawRect(any<Float>(), any(), any(), any(), highlight)
            canvas.drawText("字", any(), any(), text)
            canvas.restore()
        }
    }
}
