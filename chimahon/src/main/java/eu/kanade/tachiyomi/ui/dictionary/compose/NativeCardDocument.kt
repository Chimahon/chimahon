package eu.kanade.tachiyomi.ui.dictionary.compose

import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.viewinterop.AndroidView
import chimahon.renderer.DictionaryCore
import chimahon.diagnostics.LookupProfiler
import coil3.compose.AsyncImage
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Already shaped fragments; retaining their scopes prevents dictionary styles leaking into chrome. */
public class NativeCardFragment(val document: NativeGlossaryDocument, val dictionary: String = "",
    val left: Int = 0, val before: Int = 0, val after: Int = 0,
    val action: StructuredNode.Element? = null, val headword: String? = null,
    val background: Int = 0, val stripe: Int = 0, val tint: Int? = null,
    val pieceIndex: Int = -1)

/** Where a piece of a card is: the [top] of the space before it, and its [items] in the document. */
public class NativeCardPlacement(val pieceIndex: Int, val top: Int, val items: IntRange)

private data class CardFill(override val x: Int, override val y: Int,
    override val width: Int, override val height: Int, val color: Int) : NativeGlossaryItem {
    override fun moved(dx: Int, dy: Int) = copy(x = x + dx, y = y + dy)
    override fun draw(canvas: Canvas, paint: Paint) {
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawRect(x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + height).toFloat(), paint)
    }
}

/** One native placement pass; toggles reuse glyphs, CSS and measured glossary content. */
public fun placeNativeCard(fragments: List<NativeCardFragment>, visible: BooleanArray,
    width: Int, profilingId: Long, separator: Int = 0,
    separatorHeightPx: Int = 0, separatorMarginTopPx: Int = 0): NativeGlossaryDocument {
    require(fragments.isNotEmpty() && fragments.size == visible.size)
    val geometry = FloatArray(fragments.size * 6)
    fragments.forEachIndexed { i, fragment ->
        val at = i * 6
        geometry[at] = fragment.document.height.toFloat()
        geometry[at + 1] = fragment.document.width.toFloat()
        geometry[at + 2] = fragment.left.toFloat()
        geometry[at + 3] = fragment.before.toFloat()
        geometry[at + 4] = fragment.after.toFloat()
        geometry[at + 5] = if (visible[i] && fragment.document.height > 0) 1f else 0f
    }
    val placed = LookupProfiler.section(profilingId, "native.card.place") { DictionaryCore.placeCard(geometry) }
    val items = ArrayList<NativeGlossaryItem>()
    val placements = ArrayList<NativeCardPlacement>()
    if (separator ushr 24 != 0) {
        val thickness = if (separatorHeightPx > 0) separatorHeightPx
        else (2 * fragments.first().document.density.density).roundToInt().coerceAtLeast(1)
        items.add(CardFill(0, separatorMarginTopPx.coerceAtLeast(0), width, thickness, separator))
    }
    fragments.forEachIndexed { i, fragment ->
        if (!visible[i] || fragment.document.height <= 0) return@forEachIndexed
        val x = placed[i * 4].roundToInt()
        val y = placed[i * 4 + 1].roundToInt()
        val firstItem = items.size
        if (fragment.background ushr 24 != 0) items.add(CardFill(x, y, fragment.document.width,
            fragment.document.height, fragment.background))
        if (fragment.stripe ushr 24 != 0) items.add(CardFill(x, y,
            (4 * fragment.document.density.density).roundToInt(), fragment.document.height, fragment.stripe))
        fragment.document.items.forEach { item ->
            val source = when {
                item is NativeGlossaryDetails -> item.copy(pieceIndex = fragment.pieceIndex)
                item is NativeCommandSurface && fragment.tint != null -> item.tinted(fragment.tint)
                else -> item
            }
            val moved = (if (source is NativeCommandSurface && fragment.headword != null)
                source.asHeadword(fragment.headword) else source).moved(x, y)
            items.add(if (moved is NativeGlossaryImage) moved.copy(source = moved.source.copy(
                attributes = moved.source.attributes.copy(properties = moved.source.attributes.properties +
                    ("cardDictionary" to fragment.dictionary)))) else moved)
        }
        fragment.action?.let { items.add(NativeGlossaryDisclosure(x, y, fragment.document.width,
            fragment.document.height, it)) }
        placements.add(NativeCardPlacement(fragment.pieceIndex, y - fragment.before, firstItem until items.size))
    }
    val first = fragments.first().document
    return NativeGlossaryDocument(first.nodes, first.css, first.style, first.ancestors,
        first.density, first.direction, first.resolver, first.secondary, first.border, width,
        ceil(placed.last()).toInt().coerceAtLeast(1), items, profilingId, first.profilingPlanId, placements)
}

/** CSS #RRGGBBAA (the card theme's own serialisation) to a Compose colour. */
private fun nativeInheritedColor(value: String?): Color? {
    if (value == null || value.length != 9 || value[0] != '#') return null
    val hex = value.substring(1).toLongOrNull(16) ?: return null
    return Color(
        red = ((hex shr 24) and 0xFF).toInt(),
        green = ((hex shr 16) and 0xFF).toInt(),
        blue = ((hex shr 8) and 0xFF).toInt(),
        alpha = (hex and 0xFF).toInt(),
    )
}

/** A single drawing view per card; only images and real action controls remain Compose children. */
@Composable
public fun NativeDocumentContent(document: NativeGlossaryDocument, dictionary: String,
    onLookup: ((String) -> Unit)?, onAction: (StructuredNode.Element) -> Unit,
    modifier: Modifier = Modifier, onLongAction: ((StructuredNode.Element) -> Unit)? = null,
    onKanjiLookup: ((String) -> Unit)? = null, onRecursiveLookup: ((NativeGlossaryHit) -> Unit)? = null,
    onDetails: ((NativeGlossaryDetails) -> Unit)? = null, onTextSelectionChanged: ((String?) -> Unit)? = null,
    onSelectionControllerChanged: ((NativeSelectionController?) -> Unit)? = null,
    onView: ((NativeGlossaryView) -> Unit)? = null) {
    val selection = LocalNativeRecursiveSelection.current
    val viewRef = remember { arrayOfNulls<NativeGlossaryView>(1) }
    val visibilityModifier = Modifier.onGloballyPositioned { coords ->
        val view = viewRef[0] ?: return@onGloballyPositioned
        val pos = coords.positionInWindow()
        val visible = coords.boundsInWindow()
        view.updateVisibleBounds(
            left = floor(visible.left - pos.x).toInt(),
            top = floor(visible.top - pos.y).toInt(),
            right = ceil(visible.right - pos.x).toInt(),
            bottom = ceil(visible.bottom - pos.y).toInt(),
        )
    }
    if (document.images.isEmpty()) {
        AndroidView(
            modifier = modifier.then(visibilityModifier),
            factory = { createNativeGlossaryView(it, document).also { v -> viewRef[0] = v } },
            update = {
                viewRef[0] = it
                it.bind(document, dictionary, onLookup, onAction, onLongAction, onKanjiLookup, onRecursiveLookup, selection, onDetails, onTextSelectionChanged, onSelectionControllerChanged)
                onView?.invoke(it)
            },
        )
        return
    }
    val media = LocalMediaDataUris.current
    Layout(modifier = modifier.then(visibilityModifier), content = {
        AndroidView(
            factory = { createNativeGlossaryView(it, document).also { v -> viewRef[0] = v } },
            update = {
                viewRef[0] = it
                it.bind(document, dictionary, onLookup, onAction, onLongAction, onKanjiLookup, onRecursiveLookup, selection, onDetails, onTextSelectionChanged, onSelectionControllerChanged)
                onView?.invoke(it)
            },
        )
        document.images.forEach { image ->
            val props = image.source.attributes.properties
            val cssFilter = props["dc-css-filter"]
            val monochromeTint = if (props["appearance"] == "monochrome") {
                ColorFilter.tint(
                    nativeInheritedColor(props["dc-current-color"]) ?: document.style.color,
                    BlendMode.SrcIn,
                )
            } else {
                null
            }
            val useRenderEffect = !cssFilter.isNullOrBlank() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
            val imageModifier = if (useRenderEffect) {
                CssFilterSupport.applyToModifier(Modifier, cssFilter)
            } else {
                Modifier
            }
            val effectiveColorFilter = when {
                monochromeTint != null -> monochromeTint
                !cssFilter.isNullOrBlank() && !useRenderEffect -> CssFilterSupport.colorFilterForApiBelow31(cssFilter)
                else -> null
            }
            AsyncImage(
                model = resolveMediaUri2(props["cardDictionary"] ?: dictionary, props["path"].orEmpty(), media),
                contentDescription = props["title"],
                modifier = imageModifier,
                colorFilter = effectiveColorFilter,
            )
        }
    }) { children, bounds ->
        val body = children.first().measure(Constraints.fixed(document.width, document.height))
        val images = document.images.mapIndexed { index, image ->
            children[index + 1].measure(Constraints.fixed(image.width, image.height))
        }
        layout(bounds.constrainWidth(document.width), bounds.constrainHeight(document.height)) {
            body.place(0, 0)
            images.forEachIndexed { index, image -> image.place(document.images[index].x, document.images[index].y) }
        }
    }
}
