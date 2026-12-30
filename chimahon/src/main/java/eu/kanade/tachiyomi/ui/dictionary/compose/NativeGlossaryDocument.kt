package eu.kanade.tachiyomi.ui.dictionary.compose

import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/** Finished positions only. No source-tree, CSS, measurement or recording work during drawing. */
public sealed interface NativeGlossaryItem {
    val x: Int
    val y: Int
    val width: Int
    val height: Int
    fun moved(dx: Int, dy: Int): NativeGlossaryItem
    fun draw(canvas: Canvas, paint: Paint)
}

public data class NativeGlossaryImage(
    override val x: Int,
    override val y: Int,
    override val width: Int,
    override val height: Int,
    val source: StructuredNode.Element,
) : NativeGlossaryItem {
    override fun moved(dx: Int, dy: Int) = copy(x = x + dx, y = y + dy)
    override fun draw(canvas: Canvas, paint: Paint) = Unit
}

public data class NativeGlossaryDisclosure(
    override val x: Int,
    override val y: Int,
    override val width: Int,
    override val height: Int,
    val source: StructuredNode.Element,
) : NativeGlossaryItem {
    override fun moved(dx: Int, dy: Int) = copy(x = x + dx, y = y + dy)
    override fun draw(canvas: Canvas, paint: Paint) = Unit
}

/** A clickable &lt;summary&gt; control. [index] is the document-order index of its &lt;details&gt;. */
public data class NativeGlossaryDetails(
    override val x: Int,
    override val y: Int,
    override val width: Int,
    override val height: Int,
    val index: Int,
    val open: Boolean,
    /** Card piece that owns this control; -1 for a standalone glossary document. */
    val pieceIndex: Int = -1,
) : NativeGlossaryItem {
    override fun moved(dx: Int, dy: Int) = copy(x = x + dx, y = y + dy)
    override fun draw(canvas: Canvas, paint: Paint) = Unit
}

/**
 * Lightweight native-drawn dictionary header (chevron + title text) replacing Lexbor DOM +
 * Coil Base64 SVG `AsyncImage` when custom CSS does not restyle `.dictionary-header`.
 */
public data class NativeCardHeaderItem(
    override val x: Int,
    override val y: Int,
    override val width: Int,
    override val height: Int,
    val title: String,
    val expanded: Boolean,
    val textSizePx: Float,
    val textColor: Int,
    val chevronColor: Int,
    val typeface: android.graphics.Typeface?,
    val padVerticalPx: Int,
    val chevronGapPx: Int,
) : NativeGlossaryItem {
    override fun moved(dx: Int, dy: Int) = copy(x = x + dx, y = y + dy)

    override fun draw(canvas: Canvas, paint: Paint) {
        val savedColor = paint.color
        val savedStyle = paint.style
        val savedSize = paint.textSize
        val savedTypeface = paint.typeface
        val savedStroke = paint.strokeWidth
        val savedCap = paint.strokeCap
        val savedJoin = paint.strokeJoin

        val chevronSize = textSizePx * 1.05f
        val textStartX = x + chevronSize + chevronGapPx
        val availableTextW = (width - (chevronSize + chevronGapPx)).toInt().coerceAtLeast(1)

        // Draw crisp Material chevron matching base.css / NativeTermCard.chevronImage
        val scale = chevronSize / 24f
        val cx = x.toFloat()
        val cy = y + (height - chevronSize) * 0.5f
        val path = android.graphics.Path()
        if (expanded) {
            // Down chevron: M16.59 8.59L12 13.17 7.41 8.59 6 10l6 6 6-6z
            path.moveTo(cx + 16.59f * scale, cy + 8.59f * scale)
            path.lineTo(cx + 12f * scale, cy + 13.17f * scale)
            path.lineTo(cx + 7.41f * scale, cy + 8.59f * scale)
            path.lineTo(cx + 6f * scale, cy + 10f * scale)
            path.lineTo(cx + 12f * scale, cy + 16f * scale)
            path.lineTo(cx + 18f * scale, cy + 10f * scale)
            path.close()
        } else {
            // Right chevron: M10 6L8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z
            path.moveTo(cx + 10f * scale, cy + 6f * scale)
            path.lineTo(cx + 8.59f * scale, cy + 7.41f * scale)
            path.lineTo(cx + 13.17f * scale, cy + 12f * scale)
            path.lineTo(cx + 8.59f * scale, cy + 16.59f * scale)
            path.lineTo(cx + 10f * scale, cy + 18f * scale)
            path.lineTo(cx + 16f * scale, cy + 12f * scale)
            path.close()
        }
        paint.style = Paint.Style.FILL
        paint.color = chevronColor
        canvas.drawPath(path, paint)

        // Draw title text (fast single-line drawText when it fits; StaticLayout wrap for long titles)
        val tp = android.text.TextPaint(paint)
        tp.color = textColor
        tp.textSize = textSizePx
        tp.typeface = typeface
        val singleWidth = tp.measureText(title)
        if (singleWidth <= availableTextW) {
            val fm = tp.fontMetrics
            val baseline = y + (height - (fm.descent - fm.ascent)) * 0.5f - fm.ascent
            canvas.drawText(title, textStartX, baseline, tp)
        } else {
            val layout = android.text.StaticLayout.Builder
                .obtain(title, 0, title.length, tp, availableTextW)
                .setIncludePad(false)
                .build()
            canvas.save()
            canvas.translate(textStartX, y + padVerticalPx.toFloat())
            layout.draw(canvas)
            canvas.restore()
        }

        paint.color = savedColor
        paint.style = savedStyle
        paint.textSize = savedSize
        paint.typeface = savedTypeface
        paint.strokeWidth = savedStroke
        paint.strokeCap = savedCap
        paint.strokeJoin = savedJoin
    }
}

public data class NativeGlossaryHit(val lookup: String? = null, val disclosure: StructuredNode.Element? = null,
    val details: NativeGlossaryDetails? = null,
    val kanji: Boolean = false, val sentence: String? = null, val sentenceOffset: Int? = null,
    val tapX: Float? = null, val tapY: Float? = null, val href: String? = null) {
    internal var surface: NativeCommandSurface? = null
    internal var textOffset: Int = 0
    internal var pressBounds: android.graphics.RectF? = null
}

public class NativeGlossaryDocument(
    val nodes: List<StructuredNode>,
    val css: ParsedCss,
    val style: TextStyle,
    val ancestors: List<CssAncestor>,
    val density: Density,
    val direction: LayoutDirection,
    val resolver: FontFamily.Resolver,
    val secondary: Color,
    val border: Color,
    val width: Int,
    val height: Int,
    val items: List<NativeGlossaryItem>,
    val profilingId: Long,
    val profilingPlanId: Long = 0L,
) {
    val images = items.filterIsInstance<NativeGlossaryImage>()
    val disclosures = items.filterIsInstance<NativeGlossaryDisclosure>()
    val details = items.filterIsInstance<NativeGlossaryDetails>()
    val commandSurfaces: List<NativeGlossaryItem> = items.filterIsInstance<NativeCommandSurface>()
    val hasStaleFonts: Boolean get() = items.any { it is NativeCommandSurface && it.hasStaleFonts }
    val text: String by lazy {
        items.mapNotNull { item -> when (item) {
            is NativeCommandSurface -> item.text
            is NativeCardHeaderItem -> item.title
            else -> null
        } }.joinToString("\n")
    }
    fun hit(x: Float, y: Float): NativeGlossaryHit? {
        for (item in items.asReversed()) {
            if (x < item.x || y < item.y || x >= item.x + item.width || y >= item.y + item.height) continue
            if (item is NativeGlossaryDetails) return NativeGlossaryHit(details = item).also {
                it.pressBounds = android.graphics.RectF(item.x.toFloat(), item.y.toFloat(), (item.x + item.width).toFloat(), (item.y + item.height).toFloat())
            }
            if (item is NativeGlossaryDisclosure) return NativeGlossaryHit(disclosure = item.source).also {
                it.pressBounds = android.graphics.RectF(item.x.toFloat(), item.y.toFloat(), (item.x + item.width).toFloat(), (item.y + item.height).toFloat())
            }
            if (item is NativeCommandSurface) item.hitAt(x, y)?.let { return it }
        }
        return null
    }

    internal fun surfaceAt(x: Float, y: Float): NativeCommandSurface? {
        for (item in items.asReversed()) {
            if (item is NativeCommandSurface &&
                x >= item.x && y >= item.y &&
                x < item.x + item.width && y < item.y + item.height
            ) {
                return item
            }
        }
        return null
    }

    public fun preRasterize(maxHeightPx: Int): Int {
        var remaining = maxHeightPx
        var rendered = 0
        for (item in items) {
            if (remaining <= 0) break
            if (item is NativeCommandSurface) {
                val h = item.preRasterize(remaining)
                rendered += h
                remaining -= h
            }
        }
        return rendered
    }

    fun matches(nodes: List<StructuredNode>, css: ParsedCss, style: TextStyle, ancestors: List<CssAncestor>,
        density: Density, direction: LayoutDirection, resolver: FontFamily.Resolver, secondary: Color,
        border: Color, width: Int): Boolean =
        this.nodes === nodes && this.css === css && this.style == style && this.ancestors == ancestors &&
            this.density == density && this.direction == direction && this.resolver === resolver &&
            this.secondary == secondary && this.border == border && this.width == width && !hasStaleFonts
}
