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

public data class NativeGlossaryHit(val lookup: String? = null, val disclosure: StructuredNode.Element? = null,
    val details: NativeGlossaryDetails? = null,
    val kanji: Boolean = false, val sentence: String? = null, val sentenceOffset: Int? = null,
    val tapX: Float? = null, val tapY: Float? = null, val href: String? = null) {
    internal var surface: NativeCommandSurface? = null
    internal var textOffset: Int = 0
    internal var pressBounds: android.graphics.RectF? = null
}

/**
 * One character of a document.
 *
 * @param surface tells apart texts that cannot be selected together
 * @param offset its place in that text, in UTF-16 units
 * @param run changes where the text does not go on, such as in the next list item
 */
public class NativeGlossaryCharacter(val surface: Int, val offset: Int, val codePoint: Int, val run: Int,
    val bounds: android.graphics.RectF) {
    /** Where the next character starts. */
    val end: Int get() = offset + Character.charCount(codePoint)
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
    /** Where each definition starts, for a whole card. */
    val definitionTops: List<Int> = emptyList(),
    /** What each definition was made from, for a whole card. By [NativeGlossaryCharacter.surface]. */
    val definitions: Map<Int, List<StructuredNode>> = emptyMap(),
) {
    val images = items.filterIsInstance<NativeGlossaryImage>()
    val disclosures = items.filterIsInstance<NativeGlossaryDisclosure>()
    val details = items.filterIsInstance<NativeGlossaryDetails>()
    val commandSurfaces: List<NativeGlossaryItem> = items.filterIsInstance<NativeCommandSurface>()
    val hasStaleFonts: Boolean get() = items.any { it is NativeCommandSurface && it.hasStaleFonts }
    val text: String by lazy {
        items.mapNotNull { item -> when (item) {
            is NativeCommandSurface -> item.text
            else -> null
        } }.joinToString("\n")
    }
    /** Every character that can be looked up or selected, in reading order. */
    val characters: List<NativeGlossaryCharacter> by lazy {
        items.flatMapIndexed { index, item -> (item as? NativeCommandSurface)?.characters(index).orEmpty() }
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
