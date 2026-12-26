package chimahon.novel.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import chimahon.nativeepub.LongPressGate

/** Use Android's double-tap timing and distance. All other taps remain immediate. */
internal abstract class ReaderTapListener(private val view: View) : GestureDetector.SimpleOnGestureListener() {
    private var pending: (() -> Unit)? = null

    abstract fun wordAction(x: Float, y: Float): (() -> Unit)?
    abstract fun singleTap(x: Float, y: Float)

    override fun onDown(e: MotionEvent) = true

    override fun onSingleTapUp(e: MotionEvent): Boolean {
        pending = wordAction(e.x, e.y)
        if (pending == null) singleTap(e.x, e.y)
        view.performClick()
        return true
    }

    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
        if (pending != null && view.isAttachedToWindow) singleTap(e.x, e.y)
        pending = null
        return true
    }

    override fun onDoubleTapEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            pending?.invoke()
            pending = null
        }
        return true
    }
}

/** A stored-highlight rect with its paint color (ARGB, alpha pre-applied). */
data class HighlightRect(val rect: RectF, val color: Int)

class NativeScrollPageView(
    context: Context,
    private val bitmap: Bitmap,
    val pageIndex: Int,
    private val verticalWriting: Boolean,
    private val onTap: (page: Int, x: Float, y: Float) -> Unit,
    private val wordAction: (Int, Float, Float) -> (() -> Unit)?,
    private val onLongPress: (page: Int, x: Float, y: Float) -> Unit,
    private val selectionCallbacks: SelectionCallbacks? = null,
) : View(context) {
    interface SelectionCallbacks {
        /** Returns true only when a word was actually found under the point. */
        fun onSelectStart(page: Int, x: Float, y: Float): Boolean
        fun onSelectExtend(page: Int, x: Float, y: Float)
        fun onSelectEnd(page: Int)
        fun onSelectHandle(page: Int, handle: Int, x: Float, y: Float): Int
        fun onSelectCleared(page: Int)
    }

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var highlightRects: List<HighlightRect> = emptyList()
    private var selectionRects: List<RectF> = emptyList()
    private var handles: Pair<PointF, PointF>? = null
    private val highlightPaint = Paint().apply { color = 0x66FFC107; style = Paint.Style.FILL }
    private val selectionPaint = Paint().apply { color = 0x553F7DFF; style = Paint.Style.FILL }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = runCatching {
            val ta = context.obtainStyledAttributes(intArrayOf(androidx.appcompat.R.attr.colorPrimary))
            val c = ta.getColor(0, 0xFF3F7DFF.toInt())
            ta.recycle()
            c
        }.getOrDefault(0xFF3F7DFF.toInt())
    }
    private val handleShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40000000 }
    private val handleRadius = resources.displayMetrics.density * 10f
    private val handleTouchRadius = resources.displayMetrics.density * 24f
    private val dragSlop = resources.displayMetrics.density * 3f
    private var lastDragX = 0f
    private var lastDragY = 0f
    private var selecting = false
    private var draggingHandle = -1
    private var handleOffsetX = 0f
    private var handleOffsetY = 0f
    private var swallowingTap = false
    private var downX = 0f
    private var downY = 0f
    private val swipeThreshold = resources.displayMetrics.density * 56f
    private var longPressFired = false

    private val detector = GestureDetector(context, object : ReaderTapListener(this) {
        override fun wordAction(x: Float, y: Float) = mapPoint(x, y)?.let {
            this@NativeScrollPageView.wordAction(pageIndex, it.first, it.second)
        }

        override fun singleTap(x: Float, y: Float) {
            val point = mapPoint(x, y) ?: return
            onTap(pageIndex, point.first, point.second)
        }
    })

    private val longPressGate = LongPressGate(this) { x, y ->
        val point = mapPoint(x, y) ?: return@LongPressGate false
        longPressFired = true
        val started = if (selectionCallbacks != null) {
            selectionCallbacks.onSelectStart(pageIndex, point.first, point.second)
        } else {
            onLongPress(pageIndex, point.first, point.second)
            true
        }
        if (started) {
            selecting = true
            lastDragX = x
            lastDragY = y
            // Selection has won the gesture now: stop the scroll view from
            // stealing the first extending drag (it intercepts before this
            // view sees the move, so waiting for ACTION_MOVE is too late).
            parent?.requestDisallowInterceptTouchEvent(true)
            performHapticFeedback(
                android.view.HapticFeedbackConstants.LONG_PRESS,
                android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING,
            )
        }
        started
    }

    init {
        // The custom gate owns selection timing; the framework long press is
        // both too early and unable to tell a word from the blank margin.
        detector.setIsLongpressEnabled(false)
    }

    fun setHighlights(rects: List<HighlightRect>) {
        highlightRects = rects
        invalidate()
    }

    fun setSelection(rects: List<RectF>, handlePoints: Pair<PointF, PointF>?) {
        selectionRects = rects
        handles = handlePoints
        invalidate()
    }

    fun clearSelectionVisuals() {
        selectionRects = emptyList()
        handles = null
        invalidate()
    }

    fun setSelectionColors(highlight: Int, selection: Int) {
        highlightPaint.color = highlight
        selectionPaint.color = selection
        invalidate()
    }

    private fun mapPoint(x: Float, y: Float): Pair<Float, Float>? {
        if (width <= 0) return null
        val scale = width.toFloat() / bitmap.width
        return (x / scale) to (y / scale)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = if (width > 0) (width.toLong() * bitmap.height / bitmap.width).toInt() else 1
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val destination = RectF(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(bitmap, null, destination, paint)
        val scale = if (bitmap.width > 0) width.toFloat() / bitmap.width else 1f
        canvas.save()
        canvas.scale(scale, scale)
        for (hr in highlightRects) {
            highlightPaint.color = hr.color
            canvas.drawRect(hr.rect, highlightPaint)
        }
        for (rect in selectionRects) {
            val corner = (minOf(rect.width(), rect.height()) * 0.22f).coerceAtMost(resources.displayMetrics.density * 6f)
            canvas.drawRoundRect(rect, corner, corner, selectionPaint)
        }
        handles?.let { (start, end) ->
            drawHandle(canvas, start, isStart = true)
            drawHandle(canvas, end, isStart = false)
        }
        canvas.restore()
    }

    /** Centre of the visible handle body; mirrors [drawHandle]. */
    private fun handleBodyCentre(point: PointF, isStart: Boolean): Pair<Float, Float> =
        if (verticalWriting) {
            val side = if (isStart) -1f else 1f
            (point.x + side * handleRadius * 1.35f) to point.y
        } else {
            point.x to (point.y + handleRadius * 1.35f)
        }

    private fun drawHandle(canvas: Canvas, point: PointF, isStart: Boolean) {
        // Material-style teardrop (see the paged view for rationale); drawn
        // in content coordinates under a uniform scale.
        val (cx, cy) = handleBodyCentre(point, isStart)
        val r = handleRadius
        val dx = point.x - cx
        val dy = point.y - cy
        val len = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(0.01f)
        val axisDeg = Math.toDegrees(Math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
        val halfWedge = Math.toDegrees(Math.acos((r / len).coerceIn(0f, 1f).toDouble())).toFloat()
        fun teardrop(ox: Float, oy: Float): android.graphics.Path {
            val rect = RectF(cx + ox - r, cy + oy - r, cx + ox + r, cy + oy + r)
            return android.graphics.Path().apply {
                arcTo(rect, axisDeg + halfWedge, 360f - 2f * halfWedge)
                lineTo(point.x + ox, point.y + oy)
                close()
            }
        }
        canvas.drawPath(teardrop(r * 0.12f, r * 0.18f), handleShadowPaint)
        canvas.drawPath(teardrop(0f, 0f), handlePaint)
    }

    private fun handleAt(contentX: Float, contentY: Float): Int {
        val pair = handles ?: return -1
        // Test the visible body centre (and the tip both must work).
        fun distTo(point: PointF, isStart: Boolean): Double {
            val (cx, cy) = handleBodyCentre(point, isStart)
            val tip = Math.hypot((contentX - point.x).toDouble(), (contentY - point.y).toDouble())
            val body = Math.hypot((contentX - cx).toDouble(), (contentY - cy).toDouble())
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
            return if ((contentX - midX) * (ex - sx) + (contentY - midY) * (ey - sy) < 0f) 0 else 1
        }
        return if (startIn) 0 else 1
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val point = mapPoint(event.x, event.y)
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            longPressGate.cancel()
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                longPressFired = false
                swallowingTap = false
                if (selectionCallbacks != null && point != null) {
                    val handle = handleAt(point.first, point.second)
                    if (handle >= 0) {
                        draggingHandle = handle
                        lastDragX = event.x
                        lastDragY = event.y
                        val tip = if (handle == 0) handles?.first else handles?.second
                        handleOffsetX = if (tip != null) tip.x - point.first else 0f
                        handleOffsetY = if (tip != null) tip.y - point.second else 0f
                        parent?.requestDisallowInterceptTouchEvent(true)
                        // Not firing on DOWN: the finger still covers the
                        // handle, and caretAt there would jump the selection
                        // before the drag starts.
                        return true
                    }
                    if (handles != null) {
                        swallowingTap = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        selectionCallbacks.onSelectCleared(pageIndex)
                        return true
                    }
                }
                longPressGate.onDown(event)
            }
            MotionEvent.ACTION_MOVE -> {
                if (swallowingTap) return true
                longPressGate.onMove(event)
                val moved = Math.hypot(
                    (event.x - lastDragX).toDouble(),
                    (event.y - lastDragY).toDouble(),
                ) >= dragSlop
                if (draggingHandle >= 0 && point != null && selectionCallbacks != null) {
                    if (!moved) return true
                    lastDragX = event.x
                    lastDragY = event.y
                    val newHandle = selectionCallbacks.onSelectHandle(
                        pageIndex,
                        draggingHandle,
                        point.first + handleOffsetX,
                        point.second + handleOffsetY,
                    )
                    if (newHandle != draggingHandle) {
                        draggingHandle = newHandle
                        val tip = if (newHandle == 0) handles?.first else handles?.second
                        if (tip != null) {
                            handleOffsetX = tip.x - point.first
                            handleOffsetY = tip.y - point.second
                        }
                    }
                    return true
                }
                if (selecting && point != null && selectionCallbacks != null) {
                    if (!moved) return true
                    lastDragX = event.x
                    lastDragY = event.y
                    parent?.requestDisallowInterceptTouchEvent(true)
                    selectionCallbacks.onSelectExtend(pageIndex, point.first, point.second)
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                longPressGate.onUp()
                if (swallowingTap) {
                    swallowingTap = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                if (draggingHandle >= 0 && selectionCallbacks != null) {
                    selectionCallbacks.onSelectEnd(pageIndex)
                    draggingHandle = -1
                    // (scroll view already disallows intercept for this gesture)
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                if (selecting && selectionCallbacks != null) {
                    selecting = false
                    longPressFired = false
                    selectionCallbacks.onSelectEnd(pageIndex)
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                val dx = event.x - downX
                val dy = event.y - downY
                if (kotlin.math.abs(dx) > swipeThreshold &&
                    kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.2f
                ) {
                    // Horizontal swipes stay with the scroll view.
                }
                if (longPressFired) {
                    longPressFired = false
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                longPressGate.onCancel()
                longPressFired = false
                swallowingTap = false
                if (selecting && selectionCallbacks != null) {
                    selecting = false
                    selectionCallbacks.onSelectEnd(pageIndex)
                }
                draggingHandle = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        detector.onTouchEvent(event)
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        longPressGate.cancel()
        super.onDetachedFromWindow()
    }

    fun release() {
        longPressGate.cancel()
        if (!bitmap.isRecycled) bitmap.recycle()
    }
}
