package chimahon.novel.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import chimahon.nativeepub.LongPressGate
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/** A stored-highlight rect with its paint color (ARGB, alpha pre-applied). */
data class HighlightRect(val rect: RectF, val color: Int)

/**
 * True continuous scrolling surface for the native EPUB reader.
 *
 * Uses a single unbroken document coordinate space (matching C++ `tile_delta(0)`)
 * for scrolling, flinging, tapping, long-press selection, handle dragging,
 * highlights, and edge auto-scrolling, while rasterizing only the visible ±2
 * viewport-sized tiles into a sparse bitmap cache so memory stays bounded on
 * arbitrarily long chapters.
 *
 * Supports horizontal (vertical scroll), vertical-RTL (horizontal right-to-left
 * scroll), and vertical-LTR (horizontal left-to-right scroll) via one unified
 * 1D [readOffset] in `[0f, maxScroll]`.
 */
class NativeContinuousView(context: Context) : View(context) {

    interface Callbacks {
        fun onReadOffsetChanged(readOffset: Float, fromUser: Boolean)
        fun onScrollSettled()
        fun onTap(viewX: Float, viewY: Float, stripX: Float, stripY: Float)
        fun onEdgeSwipeForward()
        fun onEdgeSwipeBackward()
        /** Returns true only when a character/word was hit at the strip point. */
        fun onSelectionStart(stripX: Float, stripY: Float): Boolean
        fun onSelectionExtend(stripX: Float, stripY: Float)
        fun onSelectionHandle(handle: Int, stripX: Float, stripY: Float): Int
        fun onSelectionEnd()
        fun onSelectionCleared()
    }

    var callbacks: Callbacks? = null

    var verticalWriting: Boolean = false
        private set
    var verticalRtl: Boolean = false
        private set
    var contentWidth: Int = 1
        private set
    var contentHeight: Int = 1
        private set
    var marginX: Int = 0
        private set
    var marginY: Int = 0
        private set
    var pageCount: Int = 0
        private set
    var totalExtent: Float = 0f
        private set
    var maxScroll: Float = 0f
        private set
    var readOffset: Float = 0f
        private set
    var swipeThresholdPx: Int = 96

    private var bgColor: Int = 0xFFFFFFFF.toInt()
    private val tileBitmaps = HashMap<Int, Bitmap>()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var highlightRects: List<HighlightRect> = emptyList()
    private var selectionRects: List<RectF> = emptyList()
    private var handles: Pair<PointF, PointF>? = null

    private val highlightPaint = Paint().apply { color = 0x66FFC107; style = Paint.Style.FILL }
    private val selectionPaint = Paint().apply { color = 0x553F7DFF; style = Paint.Style.FILL }
    private val eInkSelectionBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF000000.toInt()
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density * 1.25f
    }
    private var eInkSelectionMode: Boolean = false
    private val defaultHandleColor: Int = runCatching {
        val ta = context.obtainStyledAttributes(intArrayOf(androidx.appcompat.R.attr.colorPrimary))
        val c = ta.getColor(0, 0xFF3F7DFF.toInt())
        ta.recycle()
        c
    }.getOrDefault(0xFF3F7DFF.toInt())
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = defaultHandleColor
    }
    private val handleShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40000000 }

    private val density = resources.displayMetrics.density
    private val handleRadius = density * 10f
    private val handleTouchRadius = density * 24f
    private val dragSlop = density * 3f
    private val edgeAutoScrollZone = density * 72f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val scroller = OverScroller(context)
    private var animatingScroll = false
    private var scrollMovedDuringTouch = false
    private var stoppedFlingOnDown = false

    // Gesture / selection state
    private var downX = 0f
    private var downY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var lastDragX = 0f
    private var lastDragY = 0f
    private var selecting = false
    private var draggingHandle = -1
    private var handleOffsetX = 0f
    private var handleOffsetY = 0f
    private var longPressFired = false
    private var atStartOnDown = false
    private var atEndOnDown = false
    private var autoScrolling = false

    private val autoScrollRunnable = object : Runnable {
        override fun run() {
            if (!autoScrolling || (!selecting && draggingHandle < 0)) {
                autoScrolling = false
                return
            }
            val delta = computeEdgeAutoScrollStep()
            if (delta != 0f) {
                val next = (readOffset + delta).coerceIn(0f, maxScroll)
                if (next != readOffset) {
                    applyReadOffset(next, fromUser = true)
                    dispatchActiveDragAt(lastTouchX, lastTouchY)
                }
            }
            if (autoScrolling) {
                postOnAnimation(this)
            }
        }
    }

    private val scrollAnimRunnable = object : Runnable {
        override fun run() {
            if (!animatingScroll) return
            if (scroller.computeScrollOffset()) {
                val next = scroller.currY.toFloat().coerceIn(0f, maxScroll)
                if (next != readOffset) {
                    applyReadOffset(next, fromUser = true)
                }
                postOnAnimation(this)
            } else {
                animatingScroll = false
                callbacks?.onScrollSettled()
            }
        }
    }

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (stoppedFlingOnDown) {
                stoppedFlingOnDown = false
                return true
            }
            if (handles != null) {
                callbacks?.onSelectionCleared()
                return true
            }
            val sx = viewToStripX(e.x)
            val sy = viewToStripY(e.y)
            callbacks?.onTap(e.x, e.y, sx, sy)
            performClick()
            return true
        }

        override fun onScroll(
            e1: MotionEvent?,
            e2: MotionEvent,
            distanceX: Float,
            distanceY: Float,
        ): Boolean {
            if (selecting || draggingHandle >= 0 || pageCount <= 0) return false
            val delta = when {
                !verticalWriting -> distanceY
                verticalRtl -> -distanceX
                else -> distanceX
            }
            if (abs(delta) > 0f) {
                scrollMovedDuringTouch = true
                val next = (readOffset + delta).coerceIn(0f, maxScroll)
                if (next != readOffset) {
                    applyReadOffset(next, fromUser = true)
                }
            }
            return true
        }

        override fun onFling(
            e1: MotionEvent?,
            e2: MotionEvent,
            velocityX: Float,
            velocityY: Float,
        ): Boolean {
            if (eInkSelectionMode || selecting || draggingHandle >= 0 || pageCount <= 0 || maxScroll <= 0f) return false
            val axisVel = when {
                !verticalWriting -> -velocityY
                verticalRtl -> velocityX
                else -> -velocityX
            }
            val crossVel = if (verticalWriting) velocityY else velocityX
            if (abs(axisVel) < abs(crossVel) * 0.6f) return false
            // Don't start an OverScroller fling if already pinned against the boundary
            // in the fling direction so edge chapter swipes take over cleanly.
            if ((axisVel < 0f && readOffset <= 0.5f) || (axisVel > 0f && readOffset >= maxScroll - 0.5f)) {
                return false
            }
            scrollMovedDuringTouch = true
            scroller.abortAnimation()
            scroller.fling(
                0,
                readOffset.toInt(),
                0,
                axisVel.toInt(),
                0,
                0,
                0,
                maxScroll.toInt(),
            )
            startScrollAnimation()
            return true
        }
    })

    private val longPressGate = LongPressGate(this) { x, y ->
        if (pageCount <= 0) return@LongPressGate false
        stopScrollAnimation(notifySettled = false)
        val sx = viewToStripX(x)
        val sy = viewToStripY(y)
        longPressFired = true
        val started = callbacks?.onSelectionStart(sx, sy) == true
        if (started) {
            selecting = true
            lastTouchX = x
            lastTouchY = y
            lastDragX = x
            lastDragY = y
            parent?.requestDisallowInterceptTouchEvent(true)
            performHapticFeedback(
                android.view.HapticFeedbackConstants.LONG_PRESS,
                android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING,
            )
            startEdgeAutoScroll()
        }
        started
    }

    init {
        detector.setIsLongpressEnabled(false)
    }

    fun configure(
        vertical: Boolean,
        verticalRtl: Boolean,
        contentWidth: Int,
        contentHeight: Int,
        marginX: Int,
        marginY: Int,
        pageCount: Int,
        totalExtent: Float,
        backgroundColor: Int,
        initialReadOffset: Float,
    ) {
        stopScrollAnimation(notifySettled = false)
        stopEdgeAutoScroll()
        this.verticalWriting = vertical
        this.verticalRtl = verticalRtl
        this.contentWidth = contentWidth.coerceAtLeast(1)
        this.contentHeight = contentHeight.coerceAtLeast(1)
        this.marginX = marginX
        this.marginY = marginY
        this.pageCount = pageCount.coerceAtLeast(0)
        val pageSize = if (vertical) this.contentWidth.toFloat() else this.contentHeight.toFloat()
        val fallbackExtent = this.pageCount * pageSize
        this.totalExtent = if (totalExtent > 0f) totalExtent else fallbackExtent
        this.maxScroll = (this.totalExtent - pageSize).coerceAtLeast(0f)
        this.bgColor = backgroundColor
        this.readOffset = initialReadOffset.coerceIn(0f, this.maxScroll)
        invalidate()
    }

    fun setReadOffsetImmediate(offset: Float, notify: Boolean = false) {
        stopScrollAnimation(notifySettled = false)
        val clamped = offset.coerceIn(0f, maxScroll)
        if (notify) {
            applyReadOffset(clamped, fromUser = false)
        } else {
            readOffset = clamped
            invalidate()
        }
    }

    fun smoothScrollToOffset(target: Float, durationMs: Int = 260) {
        stopScrollAnimation(notifySettled = false)
        val clamped = target.coerceIn(0f, maxScroll)
        val dy = (clamped - readOffset).toInt()
        if (dy == 0 || eInkSelectionMode) {
            applyReadOffset(clamped, fromUser = false)
            callbacks?.onScrollSettled()
            return
        }
        scroller.startScroll(0, readOffset.toInt(), 0, dy, durationMs)
        startScrollAnimation()
    }

    fun hasTileBitmap(tile: Int): Boolean {
        val bmp = tileBitmaps[tile]
        return bmp != null && !bmp.isRecycled
    }

    fun setTileBitmap(tile: Int, bitmap: Bitmap): Bitmap? {
        val old = tileBitmaps.put(tile, bitmap)
        invalidate()
        return if (old !== bitmap) old else null
    }

    fun detachTileBitmap(tile: Int): Bitmap? {
        val old = tileBitmaps.remove(tile)
        if (old != null) invalidate()
        return old
    }

    fun loadedTileKeys(): List<Int> = tileBitmaps.keys.toList()

    fun clearAllTiles(onDetach: (Bitmap) -> Unit) {
        stopScrollAnimation(notifySettled = false)
        stopEdgeAutoScroll()
        val copy = tileBitmaps.values.toList()
        tileBitmaps.clear()
        for (bmp in copy) onDetach(bmp)
        highlightRects = emptyList()
        selectionRects = emptyList()
        handles = null
        pageCount = 0
        totalExtent = 0f
        maxScroll = 0f
        readOffset = 0f
        invalidate()
    }

    fun setHighlights(rects: List<HighlightRect>) {
        highlightRects = rects
        invalidate()
    }

    fun setSelectionStyle(eInkMode: Boolean, inkColor: Int) {
        val opaqueInk = inkColor or 0xFF000000.toInt()
        if (eInkSelectionMode == eInkMode && eInkSelectionBorderPaint.color == opaqueInk) return
        eInkSelectionMode = eInkMode
        eInkSelectionBorderPaint.color = opaqueInk
        handlePaint.color = if (eInkMode) opaqueInk else defaultHandleColor
        if (selectionRects.isNotEmpty() || highlightRects.isNotEmpty() || handles != null) invalidate()
    }

    fun setSelection(rects: List<RectF>, handlePoints: Pair<PointF, PointF>?) {
        selectionRects = rects
        handles = handlePoints
        invalidate()
    }

    fun clearSelectionVisuals() {
        selectionRects = emptyList()
        handles = null
        selecting = false
        draggingHandle = -1
        stopEdgeAutoScroll()
        invalidate()
    }

    fun isActivelyDraggingSelection(): Boolean = selecting || draggingHandle >= 0

    // ── Coordinate transforms (1:1 with C++ tile_delta(0)) ────────────────

    fun stripToViewX(sx: Float): Float = when {
        !verticalWriting -> marginX + sx
        verticalRtl -> marginX + sx + readOffset
        else -> marginX + sx - readOffset
    }

    fun stripToViewY(sy: Float): Float = if (!verticalWriting) {
        marginY + sy - readOffset
    } else {
        marginY + sy
    }

    fun viewToStripX(vx: Float): Float = when {
        !verticalWriting -> vx - marginX
        verticalRtl -> vx - marginX - readOffset
        else -> vx - marginX + readOffset
    }

    fun viewToStripY(vy: Float): Float = if (!verticalWriting) {
        vy - marginY + readOffset
    } else {
        vy - marginY
    }

    private fun tileViewX(tile: Int): Float = when {
        !verticalWriting -> marginX.toFloat()
        verticalRtl -> marginX - tile * contentWidth + readOffset
        else -> marginX + tile * contentWidth - readOffset
    }

    private fun tileViewY(tile: Int): Float = if (!verticalWriting) {
        marginY + tile * contentHeight - readOffset
    } else {
        marginY.toFloat()
    }

    /** Inclusive range of tiles whose bounds intersect the current viewport. */
    fun visibleTileRange(): IntRange {
        if (pageCount <= 0) return IntRange.EMPTY
        val vw = width.coerceAtLeast(contentWidth)
        val vh = height.coerceAtLeast(contentHeight)
        val (first, last) = when {
            !verticalWriting -> {
                val f = floor(((readOffset - marginY) / contentHeight).toDouble()).toInt()
                val l = ceil(((readOffset + vh - marginY) / contentHeight).toDouble()).toInt() - 1
                f to l
            }
            verticalRtl -> {
                val f = floor(((marginX + readOffset - vw) / contentWidth).toDouble()).toInt() + 1
                val l = ceil(((marginX + readOffset) / contentWidth).toDouble()).toInt()
                f to l
            }
            else -> {
                val f = floor(((readOffset - marginX) / contentWidth).toDouble()).toInt()
                val l = ceil(((readOffset + vw - marginX) / contentWidth).toDouble()).toInt() - 1
                f to l
            }
        }
        val clampedFirst = first.coerceIn(0, pageCount - 1)
        val clampedLast = last.coerceIn(clampedFirst, pageCount - 1)
        return clampedFirst..clampedLast
    }

    /** Center page index corresponding to the middle of the viewport. */
    fun centerPageIndex(): Int {
        if (pageCount <= 0) return 0
        val pageSize = if (verticalWriting) contentWidth else contentHeight
        if (pageSize <= 0) return 0
        return ((readOffset + pageSize * 0.5f) / pageSize).toInt().coerceIn(0, pageCount - 1)
    }

    // ── Rendering ─────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(bgColor)
        if (pageCount <= 0) return

        val visible = visibleTileRange()
        for (t in visible) {
            val bmp = tileBitmaps[t] ?: continue
            if (bmp.isRecycled) continue
            canvas.drawBitmap(bmp, tileViewX(t), tileViewY(t), bitmapPaint)
        }

        val ox = stripToViewX(0f)
        val oy = stripToViewY(0f)
        val visStripLeft = -ox - density * 32f
        val visStripRight = width - ox + density * 32f
        val visStripTop = -oy - density * 32f
        val visStripBottom = height - oy + density * 32f

        canvas.save()
        canvas.translate(ox, oy)
        for (hr in highlightRects) {
            val r = hr.rect
            if (r.right < visStripLeft || r.left > visStripRight ||
                r.bottom < visStripTop || r.top > visStripBottom
            ) {
                continue
            }
            if (eInkSelectionMode) {
                val offset = density * 1.5f
                if (verticalWriting) {
                    canvas.drawLine(r.right + offset, r.top, r.right + offset, r.bottom, eInkSelectionBorderPaint)
                } else {
                    canvas.drawLine(r.left, r.bottom + offset, r.right, r.bottom + offset, eInkSelectionBorderPaint)
                }
            } else {
                highlightPaint.color = hr.color
                canvas.drawRect(r, highlightPaint)
            }
        }
        for (r in selectionRects) {
            if (r.right < visStripLeft || r.left > visStripRight ||
                r.bottom < visStripTop || r.top > visStripBottom
            ) {
                continue
            }
            drawLookupSelectionRect(
                canvas = canvas,
                rect = r,
                eInkMode = eInkSelectionMode,
                density = density,
                fillPaint = selectionPaint,
                strokePaint = eInkSelectionBorderPaint,
            )
        }
        handles?.let { (start, end) ->
            drawHandle(canvas, start, isStart = true)
            drawHandle(canvas, end, isStart = false)
        }
        canvas.restore()
    }

    private fun handleBodyCentre(point: PointF, isStart: Boolean): Pair<Float, Float> =
        if (verticalWriting) {
            val side = if (isStart) -1f else 1f
            (point.x + side * handleRadius * 1.35f) to point.y
        } else {
            point.x to (point.y + handleRadius * 1.35f)
        }

    private fun drawHandle(canvas: Canvas, point: PointF, isStart: Boolean) {
        val (cx, cy) = handleBodyCentre(point, isStart)
        val r = handleRadius
        val dx = point.x - cx
        val dy = point.y - cy
        val len = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(0.01f)
        val axisDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        val halfWedge = Math.toDegrees(acos((r / len).coerceIn(0f, 1f).toDouble())).toFloat()
        fun teardrop(ox: Float, oy: Float): Path {
            val rect = RectF(cx + ox - r, cy + oy - r, cx + ox + r, cy + oy + r)
            return Path().apply {
                arcTo(rect, axisDeg + halfWedge, 360f - 2f * halfWedge)
                lineTo(point.x + ox, point.y + oy)
                close()
            }
        }
        if (!eInkSelectionMode) {
            canvas.drawPath(teardrop(r * 0.12f, r * 0.18f), handleShadowPaint)
        }
        canvas.drawPath(teardrop(0f, 0f), handlePaint)
    }

    private fun handleAt(stripX: Float, stripY: Float): Int {
        val pair = handles ?: return -1
        fun distTo(point: PointF, isStart: Boolean): Double {
            val (cx, cy) = handleBodyCentre(point, isStart)
            val tip = hypot((stripX - point.x).toDouble(), (stripY - point.y).toDouble())
            val body = hypot((stripX - cx).toDouble(), (stripY - cy).toDouble())
            return minOf(tip, body)
        }
        val start = distTo(pair.first, isStart = true)
        val end = distTo(pair.second, isStart = false)
        val startIn = start <= handleTouchRadius
        val endIn = end <= handleTouchRadius
        if (!startIn && !endIn) return -1
        if (startIn && endIn) {
            val (sx, sy) = handleBodyCentre(pair.first, isStart = true)
            val (ex, ey) = handleBodyCentre(pair.second, isStart = false)
            val midX = (sx + ex) * 0.5f
            val midY = (sy + ey) * 0.5f
            return if ((stripX - midX) * (ex - sx) + (stripY - midY) * (ey - sy) < 0f) 0 else 1
        }
        return if (startIn) 0 else 1
    }

    // ── Touch & Wheel Input ───────────────────────────────────────────────

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            longPressGate.cancel()
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastTouchX = event.x
                lastTouchY = event.y
                longPressFired = false
                scrollMovedDuringTouch = false
                stoppedFlingOnDown = animatingScroll && !scroller.isFinished
                if (animatingScroll) stopScrollAnimation(notifySettled = false)
                atStartOnDown = readOffset <= 1f
                atEndOnDown = readOffset >= maxScroll - 1f

                val sx = viewToStripX(event.x)
                val sy = viewToStripY(event.y)
                val handle = handleAt(sx, sy)
                if (handle >= 0) {
                    draggingHandle = handle
                    lastDragX = event.x
                    lastDragY = event.y
                    val tip = if (handle == 0) handles?.first else handles?.second
                    handleOffsetX = if (tip != null) tip.x - sx else 0f
                    handleOffsetY = if (tip != null) tip.y - sy else 0f
                    parent?.requestDisallowInterceptTouchEvent(true)
                    startEdgeAutoScroll()
                    return true
                }
                longPressGate.onDown(event)
            }
            MotionEvent.ACTION_MOVE -> {
                lastTouchX = event.x
                lastTouchY = event.y
                longPressGate.onMove(event)
                if (draggingHandle >= 0 || selecting) {
                    val activeSlop = if (eInkSelectionMode) density * 8f else dragSlop
                    val moved = hypot((event.x - lastDragX).toDouble(), (event.y - lastDragY).toDouble()) >= activeSlop
                    if (!moved) return true
                    lastDragX = event.x
                    lastDragY = event.y
                    dispatchActiveDragAt(event.x, event.y)
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                longPressGate.onUp()
                stopEdgeAutoScroll()
                if (draggingHandle >= 0) {
                    draggingHandle = -1
                    parent?.requestDisallowInterceptTouchEvent(false)
                    callbacks?.onSelectionEnd()
                    return true
                }
                if (selecting) {
                    selecting = false
                    longPressFired = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    callbacks?.onSelectionEnd()
                    return true
                }
                if (longPressFired) {
                    longPressFired = false
                    return true
                }
                val handledEdge = checkEdgeChapterSwipe(event.x, event.y)
                if (handledEdge) return true
                val consumed = detector.onTouchEvent(event)
                if (scrollMovedDuringTouch && !animatingScroll) {
                    callbacks?.onScrollSettled()
                }
                return consumed || true
            }
            MotionEvent.ACTION_CANCEL -> {
                longPressGate.onCancel()
                stopEdgeAutoScroll()
                longPressFired = false
                if (selecting || draggingHandle >= 0) {
                    selecting = false
                    draggingHandle = -1
                    callbacks?.onSelectionEnd()
                }
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        detector.onTouchEvent(event)
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_SCROLL && pageCount > 0 && maxScroll > 0f) {
            val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            val hScroll = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
            val stepPx = density * 64f
            val delta = when {
                !verticalWriting -> -vScroll * stepPx
                verticalRtl -> (if (hScroll != 0f) -hScroll else -vScroll) * stepPx
                else -> (if (hScroll != 0f) hScroll else -vScroll) * stepPx
            }
            if (delta != 0f) {
                stopScrollAnimation(notifySettled = false)
                val next = (readOffset + delta).coerceIn(0f, maxScroll)
                if (next != readOffset) {
                    applyReadOffset(next, fromUser = true)
                    callbacks?.onScrollSettled()
                }
                return true
            }
        }
        return super.onGenericMotionEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        longPressGate.cancel()
        stopScrollAnimation(notifySettled = false)
        stopEdgeAutoScroll()
        super.onDetachedFromWindow()
    }

    // ── Internals ─────────────────────────────────────────────────────────

    private fun dispatchActiveDragAt(vx: Float, vy: Float) {
        val sx = viewToStripX(vx)
        val sy = viewToStripY(vy)
        if (draggingHandle >= 0) {
            val newHandle = callbacks?.onSelectionHandle(
                draggingHandle,
                sx + handleOffsetX,
                sy + handleOffsetY,
            ) ?: draggingHandle
            if (newHandle != draggingHandle) {
                draggingHandle = newHandle
                val tip = if (newHandle == 0) handles?.first else handles?.second
                if (tip != null) {
                    handleOffsetX = tip.x - sx
                    handleOffsetY = tip.y - sy
                }
            }
        } else if (selecting) {
            callbacks?.onSelectionExtend(sx, sy)
        }
    }

    private fun computeEdgeAutoScrollStep(): Float {
        if (maxScroll <= 0f) return 0f
        val zone = edgeAutoScrollZone
        val minStep = density * 4f
        val maxStep = density * 18f
        fun ramp(distIntoZone: Float): Float {
            val t = (distIntoZone / zone).coerceIn(0f, 1f)
            return minStep + (maxStep - minStep) * t * t
        }
        return if (!verticalWriting) {
            when {
                lastTouchY < zone && readOffset > 0f -> -ramp(zone - lastTouchY)
                lastTouchY > height - zone && readOffset < maxScroll -> ramp(lastTouchY - (height - zone))
                else -> 0f
            }
        } else if (verticalRtl) {
            // Vertical-RTL: forward reading is to the LEFT; backward is to the RIGHT.
            when {
                lastTouchX < zone && readOffset < maxScroll -> ramp(zone - lastTouchX)
                lastTouchX > width - zone && readOffset > 0f -> -ramp(lastTouchX - (width - zone))
                else -> 0f
            }
        } else {
            when {
                lastTouchX < zone && readOffset > 0f -> -ramp(zone - lastTouchX)
                lastTouchX > width - zone && readOffset < maxScroll -> ramp(lastTouchX - (width - zone))
                else -> 0f
            }
        }
    }

    private fun checkEdgeChapterSwipe(upX: Float, upY: Float): Boolean {
        if (pageCount <= 0) return false
        val threshold = swipeThresholdPx.toFloat().coerceAtLeast(touchSlop * 2f)
        val dx = upX - downX
        val dy = upY - downY
        if (verticalWriting) {
            if (abs(dx) > threshold && abs(dx) > abs(dy) * 1.2f) {
                val forward = if (verticalRtl) dx > threshold else dx < -threshold
                val backward = if (verticalRtl) dx < -threshold else dx > threshold
                if (forward && atEndOnDown && readOffset >= maxScroll - 1f) {
                    callbacks?.onEdgeSwipeForward()
                    return true
                }
                if (backward && atStartOnDown && readOffset <= 1f) {
                    callbacks?.onEdgeSwipeBackward()
                    return true
                }
            }
        } else {
            if (abs(dy) > threshold && abs(dy) > abs(dx) * 1.2f) {
                if (dy < -threshold && atEndOnDown && readOffset >= maxScroll - 1f) {
                    callbacks?.onEdgeSwipeForward()
                    return true
                }
                if (dy > threshold && atStartOnDown && readOffset <= 1f) {
                    callbacks?.onEdgeSwipeBackward()
                    return true
                }
            }
        }
        return false
    }

    private fun applyReadOffset(next: Float, fromUser: Boolean) {
        readOffset = next
        invalidate()
        callbacks?.onReadOffsetChanged(next, fromUser)
    }

    private fun startScrollAnimation() {
        if (!animatingScroll) {
            animatingScroll = true
            postOnAnimation(scrollAnimRunnable)
        }
    }

    private fun stopScrollAnimation(notifySettled: Boolean) {
        val wasAnimating = animatingScroll
        animatingScroll = false
        removeCallbacks(scrollAnimRunnable)
        if (!scroller.isFinished) scroller.abortAnimation()
        if (wasAnimating && notifySettled) {
            callbacks?.onScrollSettled()
        }
    }

    private fun startEdgeAutoScroll() {
        if (!autoScrolling) {
            autoScrolling = true
            postOnAnimation(autoScrollRunnable)
        }
    }

    private fun stopEdgeAutoScroll() {
        autoScrolling = false
        removeCallbacks(autoScrollRunnable)
    }
}

/**
 * Shared selection rect painter for paginated and continuous novel views.
 * In E-Ink mode draws a crisp hollow monochrome stroke border (no fill) so the highlight
 * never dithers or shifts greyscale tone across E-Ink refreshes.
 */
internal fun drawLookupSelectionRect(
    canvas: Canvas,
    rect: RectF,
    eInkMode: Boolean,
    density: Float,
    fillPaint: Paint,
    strokePaint: Paint,
) {
    if (eInkMode) {
        val outset = strokePaint.strokeWidth * 0.5f + density * 1f
        canvas.drawRect(
            rect.left - outset,
            rect.top - outset,
            rect.right + outset,
            rect.bottom + outset,
            strokePaint,
        )
    } else {
        val corner = (minOf(rect.width(), rect.height()) * 0.22f).coerceAtMost(density * 6f)
        canvas.drawRoundRect(rect, corner, corner, fillPaint)
    }
}
