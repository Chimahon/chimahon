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

class NativeScrollPageView(
    context: Context,
    private val bitmap: Bitmap,
    val pageIndex: Int,
    private val onTap: (page: Int, x: Float, y: Float) -> Unit,
    private val onLongPress: (page: Int, x: Float, y: Float) -> Unit,
    private val selectionCallbacks: SelectionCallbacks? = null,
) : View(context) {
    interface SelectionCallbacks {
        /** Returns true only when a word was actually found under the point. */
        fun onSelectStart(page: Int, x: Float, y: Float): Boolean
        fun onSelectExtend(page: Int, x: Float, y: Float)
        fun onSelectEnd(page: Int)
        fun onSelectHandle(page: Int, handle: Int, x: Float, y: Float)
        fun onSelectCleared(page: Int)
    }

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var highlightRects: List<RectF> = emptyList()
    private var selectionRects: List<RectF> = emptyList()
    private var handles: Pair<PointF, PointF>? = null
    private val highlightPaint = Paint().apply { color = 0x66FFC107; style = Paint.Style.FILL }
    private val selectionPaint = Paint().apply { color = 0x553F7DFF; style = Paint.Style.FILL }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8B5E3C.toInt() }
    private val handleInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val handleRadius = resources.displayMetrics.density * 7f
    private val handleTouchRadius = resources.displayMetrics.density * 24f
    private val dragSlop = resources.displayMetrics.density * 3f
    private var lastDragX = 0f
    private var lastDragY = 0f
    private var selecting = false
    private var draggingHandle = -1
    private var downX = 0f
    private var downY = 0f
    private val swipeThreshold = resources.displayMetrics.density * 56f
    private var longPressFired = false

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val point = mapPoint(e.x, e.y) ?: return false
            onTap(pageIndex, point.first, point.second)
            performClick()
            return true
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

    fun setHighlights(rects: List<RectF>) {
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
        for (rect in highlightRects) canvas.drawRect(rect, highlightPaint)
        for (rect in selectionRects) canvas.drawRect(rect, selectionPaint)
        handles?.let { (start, end) ->
            drawHandle(canvas, start, isStart = true)
            drawHandle(canvas, end, isStart = false)
        }
        canvas.restore()
    }

    private fun isVerticalText(): Boolean {
        val pair = handles ?: return false
        return kotlin.math.abs(pair.second.y - pair.first.y) > kotlin.math.abs(pair.second.x - pair.first.x)
    }

    /** Centre of the visible handle body; mirrors [drawHandle]. */
    private fun handleBodyCentre(point: PointF, isStart: Boolean): Pair<Float, Float> =
        if (isVerticalText()) {
            val side = if (isStart) -1f else 1f
            (point.x + side * handleRadius) to point.y
        } else {
            point.x to (point.y + handleRadius)
        }

    private fun drawHandle(canvas: Canvas, point: PointF, isStart: Boolean) {
        // Teardrop behind the caret along the reading axis (see the paged
        // view for rationale); drawn in content coordinates under a uniform
        // scale, so the same offsets apply on both axes.
        val (cx, cy) = handleBodyCentre(point, isStart)
        canvas.drawCircle(cx, cy, handleRadius, handlePaint)
        canvas.drawCircle(cx, cy, handleRadius * 0.45f, handleInnerPaint)
        val path = android.graphics.Path().apply {
            if (isVerticalText()) {
                val side = if (isStart) -1f else 1f
                moveTo(cx + side * handleRadius * 0.55f, point.y - handleRadius * 0.7f)
                lineTo(cx + side * handleRadius * 0.55f, point.y + handleRadius * 0.7f)
            } else {
                moveTo(point.x - handleRadius * 0.7f, cy - handleRadius * 0.55f)
                lineTo(point.x + handleRadius * 0.7f, cy - handleRadius * 0.55f)
            }
            lineTo(point.x, point.y)
            close()
        }
        canvas.drawPath(path, handlePaint)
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
                if (selectionCallbacks != null && point != null) {
                    val handle = handleAt(point.first, point.second)
                    if (handle >= 0) {
                        draggingHandle = handle
                        lastDragX = event.x
                        lastDragY = event.y
                        parent?.requestDisallowInterceptTouchEvent(true)
                        // Not firing on DOWN: the finger still covers the
                        // handle, and caretAt there would jump the selection
                        // before the drag starts.
                        return true
                    }
                    if (selectionRects.isNotEmpty()) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        selectionCallbacks.onSelectCleared(pageIndex)
                        return true
                    }
                }
                longPressGate.onDown(event)
            }
            MotionEvent.ACTION_MOVE -> {
                longPressGate.onMove(event)
                val moved = Math.hypot(
                    (event.x - lastDragX).toDouble(),
                    (event.y - lastDragY).toDouble(),
                ) >= dragSlop
                if (draggingHandle >= 0 && point != null && selectionCallbacks != null) {
                    if (!moved) return true
                    lastDragX = event.x
                    lastDragY = event.y
                    selectionCallbacks.onSelectHandle(
                        pageIndex, draggingHandle, point.first, point.second,
                    )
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
                if (event.eventTime - event.downTime >
                    ViewConfiguration.getLongPressTimeout()
                ) {
                    longPressFired = false
                    return true
                }
                if (longPressFired) {
                    longPressFired = false
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                longPressGate.onCancel()
                longPressFired = false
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
