package eu.kanade.tachiyomi.ui.reader.viewer

import android.graphics.Matrix
import android.graphics.PointF
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.core.view.children
import androidx.recyclerview.widget.RecyclerView
import chimahon.ocr.OcrHitTester
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import eu.kanade.tachiyomi.ui.controller.CursorGlyph
import eu.kanade.tachiyomi.ui.controller.LookupCursor
import eu.kanade.tachiyomi.ui.controller.TextCursorTarget
import eu.kanade.tachiyomi.ui.controller.boundsInWindow
import eu.kanade.tachiyomi.ui.controller.distanceTo
import eu.kanade.tachiyomi.ui.controller.isUnspaced
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerViewer
import eu.kanade.tachiyomi.ui.reader.viewer.pager.R2LPagerViewer
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonViewer

/** The OCR text of the pages that [viewer] shows. Its characters are placed in the window. */
sealed class OcrCursorTarget(val viewer: Viewer) : TextCursorTarget {
    /** The pages to read, in order. */
    protected abstract val views: List<ReaderPageImageView>

    /** What decides where the characters are. */
    private var places = emptyList<Any?>()

    /** Whether the text is different or somewhere else since the last call. */
    fun hasMoved(): Boolean {
        val old = places
        places = listOf(page) + views.flatMap { view ->
            val image = view.pageView as? SubsamplingScaleImageView
            listOf(
                view.ocrBlocks,
                view.boundsInWindow(),
                view.scaleInWindow(),
                image?.sourceToViewCoord(0f, 0f),
                image?.sourceToViewCoord(image.sWidth.toFloat(), image.sHeight.toFloat()),
            )
        }
        return places != old
    }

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
        view.postOnAnimation {
            view.post {
                view.activeOcrBlock = block
                view.activeOcrMatchedCount = 0
                view.pageView?.invalidate()
                view.lookUpOcr(block, offset)
            }
        }
    }

    /** How far to scroll to show [rect] with some room around it, or zero if it is already in view. */
    protected fun distanceTo(rect: Rect): Offset {
        val shown = viewport
        return if (shown.intersect(rect) == rect) Offset.Zero else shown.deflate(shown.minDimension * ROOM).distanceTo(rect)
    }

    private fun glyphs(view: ReaderPageImageView, block: OcrTextBlock, index: Int): List<CursorGlyph> {
        val image = view.pageView as? OcrSubsamplingImageView ?: return emptyList()
        val at = image.boundsInWindow().topLeft
        val scale = image.scaleInWindow()
        val scaleX = view.ocrBoxScaleX
        val scaleY = view.ocrBoxScaleY
        val geometries = block.lineGeometries?.takeIf { it.size == block.lines.size } ?: block.evenLines()
        val starts = block.lines.runningFold(0) { start, line -> start + line.length }
        return buildList {
            for (line in block.orderedLineIndices()) {
                val text = block.lines[line]
                val geometry = geometries[line]
                val bounds = image.getLineRect(geometry, scaleX, scaleY) ?: return emptyList()
                val vertical = block.vertical ||
                    (
                        text.length > 1 &&
                            OcrHitTester.isLineVertical(false, bounds.left, bounds.top, bounds.right, bounds.bottom)
                        )
                val placement = Matrix().apply {
                    setRotate(geometry.rotation, bounds.centerX(), bounds.centerY())
                    postScale(scale, scale)
                    postTranslate(at.x, at.y)
                }
                // Words written with spaces do not go on in the next line.
                var startsRun = isEmpty() || (text.isNotEmpty() && !isUnspaced(text.codePointAt(0)))
                var i = 0
                while (i < text.length) {
                    val codePoint = text.codePointAt(i)
                    val end = i + Character.charCount(codePoint)
                    if (Character.isWhitespace(codePoint)) {
                        startsRun = true
                    } else {
                        val rect = image.getLineSubstringRect(text, geometry, i, end, scaleX, scaleY, block.vertical)
                            ?: return emptyList()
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
                val bottom = ymin + (ymax - ymin) * line.length / longest
                OcrLineGeometry(xmax - step * (i + 1), ymin, xmax - step * i, bottom)
            } else {
                OcrLineGeometry(xmin, ymin + step * i, xmax, ymin + step * (i + 1))
            }
        }
    }

    private fun View.scaleInWindow() = generateSequence(this) { it.parent as? View }.fold(1f) { all, it -> all * it.scaleX }

    companion object {
        fun of(viewer: Viewer, cursor: LookupCursor): OcrCursorTarget? = when (viewer) {
            is PagerViewer -> PagerCursorTarget(viewer)
            is WebtoonViewer -> WebtoonCursorTarget(viewer, cursor)
            else -> null
        }
    }
}

private class PagerCursorTarget(private val pages: PagerViewer) : OcrCursorTarget(pages) {
    private val holder get() = (pages.currentPage as? ReaderPage)?.let(pages::getPageHolder)

    override val page get() = pages.currentPage

    override val views get() = listOfNotNull(holder)

    override val viewport get() = holder?.boundsInWindow() ?: Rect.Zero

    override fun reveal(rect: Rect) {
        val image = holder?.pageView as? SubsamplingScaleImageView ?: return
        val distance = distanceTo(rect) / image.scale
        val center = image.center ?: return
        if (distance != Offset.Zero) {
            image.setScaleAndCenter(image.scale, PointF(center.x + distance.x, center.y + distance.y))
        }
    }

    override fun turnPage(forward: Boolean) {
        val pager = pages.pager
        val position = pager.currentItem + if (forward == (pages is R2LPagerViewer)) -1 else 1
        if (position !in 0 until (pager.adapter?.count ?: 0)) return
        holder?.dismissActiveOcrBlock()
        // Not animated: a lookup that follows needs the text to be in its place.
        pager.setCurrentItem(position, false)
    }
}

private class WebtoonCursorTarget(private val strip: WebtoonViewer, cursor: LookupCursor) : OcrCursorTarget(strip) {
    init {
        strip.recycler.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    // Or the page would jump back to the cursor later.
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING) cursor.hide()
                }
            },
        )
    }

    override val page get() = strip.currentPage

    override val views get() = strip.recycler.children.filterIsInstance<ReaderPageImageView>().toList()

    override val viewport get() = strip.getView().boundsInWindow()

    override fun reveal(rect: Rect) = strip.recycler.run { scrollBy(0, (distanceTo(rect).y / scaleY).toInt()) }

    override fun turnPage(forward: Boolean) =
        strip.recycler.scrollBy(0, if (forward) strip.scrollDistance else -strip.scrollDistance)
}

/** Around the cursor after scrolling to it, as a part of the screen. */
private const val ROOM = 0.25f
