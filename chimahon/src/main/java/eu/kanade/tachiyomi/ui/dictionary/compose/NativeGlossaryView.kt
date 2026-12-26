package eu.kanade.tachiyomi.ui.dictionary.compose

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.view.ActionMode
import android.view.HapticFeedbackConstants
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.toArgb
import chimahon.diagnostics.LookupProfiler
import java.net.URLDecoder
import kotlin.math.abs
import kotlin.math.hypot

public val LocalNativeGlossaryDocuments = compositionLocalOf<Map<List<StructuredNode>, NativeGlossaryDocument>> { emptyMap() }
public val LocalLookupProfilingId = compositionLocalOf { 0L }

public data class NativeSelectionController(
    val text: String,
    val onCopy: () -> Unit,
    val onSelectAll: () -> Unit,
    val onLookup: (() -> Unit)?,
    val onClear: () -> Unit,
    val onShare: (() -> Unit)? = null,
    val processTextActions: List<ExternalTextAction> = emptyList(),
    val onProcessText: ((ExternalTextAction) -> Unit)? = null,
)

public fun createNativeGlossaryView(context: Context, document: NativeGlossaryDocument): NativeGlossaryView =
    NativeRenderDiagnostics.section(document.profilingId, document.profilingPlanId, "document.view.create",
        "document=${System.identityHashCode(document)}") { NativeGlossaryView(context) }

/** Native text surface: measurement reads dimensions; drawing never walks the glossary source. */
public class NativeGlossaryView(context: Context) : View(context) {
    private var document: NativeGlossaryDocument? = null
    private var drawn: NativeGlossaryDocument? = null
    private var measured: NativeGlossaryDocument? = null
    private var laidOut: NativeGlossaryDocument? = null
    private var dictionary = ""
    private var lookup: ((String) -> Unit)? = null
    private var toggle: ((StructuredNode.Element) -> Unit)? = null
    private var detailsAction: ((NativeGlossaryDetails) -> Unit)? = null
    private var longAction: ((StructuredNode.Element) -> Unit)? = null
    private var textSelectionChanged: ((String?) -> Unit)? = null
    private var selectionControllerChanged: ((NativeSelectionController?) -> Unit)? = null
    private var kanjiLookup: ((String) -> Unit)? = null
    private var recursiveLookup: ((NativeGlossaryHit) -> Unit)? = null
    private var recursiveSelection: NativeRecursiveSelection? = null
    private var selectionRects: List<RectF> = emptyList()
    private var pressedRects: List<RectF> = emptyList()
    private var pressedIsDisclosure = false
    private var pressedAccentStripe = false
    private var textSelectionSurface: NativeCommandSurface? = null
    private var textSelectionStart = -1
    private var textSelectionEnd = -1
    private var textSelectionRects: List<RectF> = emptyList()
    private var textSelectionString = ""
    private var activeDragHandle = 0
    private var actionMode: ActionMode? = null
    private var activeProcessTextActions: List<ExternalTextAction> = emptyList()
    private val handlePath = Path()
    private var longPressed = false
    private val longPress = Runnable {
        val hit = document?.hit(downX, downY)
        val disclosure = hit?.disclosure
        if (disclosure != null && longAction != null) {
            longPressed = true
            clearPressed()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            longAction?.invoke(disclosure)
            return@Runnable
        }
        val surface = hit?.surface ?: document?.surfaceAt(downX, downY) ?: return@Runnable
        val wordStart = hit?.takeIf { !it.lookup.isNullOrBlank() && it.textOffset >= 0 }?.textOffset ?: -1
        val wordEnd = if (wordStart >= 0) wordStart + (hit?.lookup?.length ?: 0) else -1
        val started = if (wordStart in 0 until wordEnd) {
            setTextSelection(surface, wordStart, wordEnd, showToolbar = true)
        } else {
            false
        }
        val resolved = if (started) {
            true
        } else {
            val charRange = surface.nearestCharRange(downX, downY)
            if (charRange != null && charRange.size == 2 && charRange[1] > charRange[0]) {
                setTextSelection(surface, charRange[0], charRange[1], showToolbar = true)
            } else {
                false
            }
        }
        if (resolved) {
            longPressed = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }
    private val chromePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val viewport = Rect()
    private val visibleRasterBounds = Rect()
    private val drawnRasterBounds = Rect()
    private val composeVisibleBounds = Rect()
    private var hasComposeVisibleBounds = false
    private val viewportListener = android.view.ViewTreeObserver.OnPreDrawListener {
        if (!hasComposeVisibleBounds && getLocalVisibleRect(visibleRasterBounds) &&
            !drawnRasterBounds.contains(visibleRasterBounds)
        ) {
            invalidate()
        }
        true
    }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragged = false

    init {
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    private val clearPressedFlash = Runnable { clearPressed() }

    private fun mark(value: NativeGlossaryDocument, phase: String, detail: String = "") {
        NativeRenderDiagnostics.mark(value.profilingId, value.profilingPlanId, phase,
            "document=${System.identityHashCode(value)} view=${System.identityHashCode(this)} $detail")
    }

    fun bind(value: NativeGlossaryDocument, name: String, onLookup: ((String) -> Unit)?, onToggle: (StructuredNode.Element) -> Unit,
        onLongAction: ((StructuredNode.Element) -> Unit)? = null, onKanjiLookup: ((String) -> Unit)? = null,
        onRecursiveLookup: ((NativeGlossaryHit) -> Unit)? = null, selection: NativeRecursiveSelection? = null,
        onDetails: ((NativeGlossaryDetails) -> Unit)? = null, onTextSelectionChanged: ((String?) -> Unit)? = null,
        onSelectionControllerChanged: ((NativeSelectionController?) -> Unit)? = null) {
        lookup = onLookup
        toggle = onToggle
        detailsAction = onDetails
        longAction = onLongAction
        textSelectionChanged = onTextSelectionChanged
        selectionControllerChanged = onSelectionControllerChanged
        kanjiLookup = onKanjiLookup
        recursiveLookup = onRecursiveLookup
        recursiveSelection = selection
        dictionary = name
        if (document !== value) {
            clearPressed()
            clearRecursiveSelection()
            clearTextSelection()
            val resized = document?.width != value.width || document?.height != value.height
            document = value
            drawnRasterBounds.setEmpty()
            if (resized) {
                hasComposeVisibleBounds = false
                requestLayout()
            }
            mark(value, "document.bind", "$name width=${value.width} height=${value.height} items=${value.items.size} resized=$resized attached=$isAttachedToWindow")
            invalidate()
        }
    }

    /** Called from Compose's `onGloballyPositioned` on every LazyColumn scroll frame. */
    fun updateVisibleBounds(left: Int, top: Int, right: Int, bottom: Int) {
        val maxW = document?.width ?: width
        val maxH = document?.height ?: height
        hasComposeVisibleBounds = true
        if (maxW <= 0 || maxH <= 0 || right <= left || bottom <= top) {
            composeVisibleBounds.setEmpty()
            return
        }
        composeVisibleBounds.set(
            left.coerceIn(0, maxW),
            top.coerceIn(0, maxH),
            right.coerceIn(0, maxW),
            bottom.coerceIn(0, maxH),
        )
        if (!composeVisibleBounds.isEmpty && !drawnRasterBounds.contains(composeVisibleBounds)) {
            invalidate()
        }
    }

    private fun resolveDrawBounds(doc: NativeGlossaryDocument): Boolean {
        val ok = if (hasComposeVisibleBounds) {
            visibleRasterBounds.set(composeVisibleBounds)
            !visibleRasterBounds.isEmpty
        } else {
            getLocalVisibleRect(visibleRasterBounds)
        }
        if (!ok) return false
        val overscan = (128f * resources.displayMetrics.density).toInt()
        visibleRasterBounds.set(
            (visibleRasterBounds.left - overscan).coerceAtLeast(0),
            (visibleRasterBounds.top - overscan).coerceAtLeast(0),
            (visibleRasterBounds.right + overscan).coerceAtMost(doc.width),
            (visibleRasterBounds.bottom + overscan).coerceAtMost(doc.height),
        )
        return !visibleRasterBounds.isEmpty
    }

    private fun clearPressed() {
        removeCallbacks(clearPressedFlash)
        if (pressedRects.isNotEmpty() || pressedIsDisclosure || pressedAccentStripe) {
            pressedRects = emptyList()
            pressedIsDisclosure = false
            pressedAccentStripe = false
            invalidate()
        }
    }

    private fun updatePressedHighlight(x: Float, y: Float) {
        val hit = document?.hit(x, y) ?: return
        when {
            hit.details != null -> {
                pressedRects = listOfNotNull(hit.pressBounds)
                pressedIsDisclosure = true
                pressedAccentStripe = false
            }
            hit.disclosure != null -> {
                pressedRects = listOfNotNull(hit.pressBounds)
                pressedIsDisclosure = true
                pressedAccentStripe = hit.disclosure.attributes.properties["cardAction"].orEmpty().startsWith("group:")
            }
            hit.href != null || !hit.lookup.isNullOrBlank() -> {
                val surface = hit.surface ?: document?.surfaceAt(x, y) ?: return
                val range = surface.nearestCharRange(x, y) ?: return
                if (range.size < 2 || range[1] <= range[0]) return
                pressedRects = surface.rangeRects(range[0], range[1])
                pressedIsDisclosure = false
                pressedAccentStripe = false
            }
            else -> return
        }
        if (pressedRects.isNotEmpty()) invalidate()
    }

    internal fun clearRecursiveSelection() {
        if (selectionRects.isNotEmpty()) {
            selectionRects = emptyList()
            invalidate()
        }
    }

    internal fun showRecursiveSelection(hit: NativeGlossaryHit, codePoints: Int): android.graphics.RectF? {
        val surface = hit.surface ?: return null
        if (!isAttachedToWindow || document?.items?.any { it === surface } != true) return null
        selectionRects = surface.selectionRects(hit.textOffset, codePoints)
        if (selectionRects.isEmpty()) return null
        invalidate()
        val bounds = android.graphics.RectF(selectionRects.first())
        selectionRects.drop(1).forEach(bounds::union)
        val position = IntArray(2)
        getLocationOnScreen(position)
        bounds.offset(position[0].toFloat(), position[1].toFloat())
        return bounds
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val value = document
        LookupProfiler.section(value?.profilingId ?: 0L, "native.view.measure") {
            setMeasuredDimension(resolveSize(value?.width ?: 0, widthMeasureSpec), resolveSize(value?.height ?: 0, heightMeasureSpec))
        }
        if (value != null && measured !== value) {
            measured = value
            mark(value, "document.first_measure", "width=$measuredWidth height=$measuredHeight")
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val value = document ?: return
        if (laidOut !== value) {
            laidOut = value
            mark(value, "document.first_layout", "changed=$changed width=${right - left} height=${bottom - top}")
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(viewportListener)
        document?.let { mark(it, "document.attached") }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val value = document ?: return
        if (drawn !== value) mark(value, "document.first_draw.begin")
        val checkpoint = canvas.save()
        if (isAttachedToWindow) {
            if (!resolveDrawBounds(value)) {
                drawnRasterBounds.setEmpty()
                canvas.restoreToCount(checkpoint)
                return
            }
            drawnRasterBounds.set(visibleRasterBounds)
            canvas.clipRect(visibleRasterBounds)
        }
        canvas.getClipBounds(viewport)
        val paintSink = if (drawn !== value && value.profilingId != 0L) LookupProfiler.sink?.takeIf { it.enabled } else null
        val paintStart = paintSink?.now() ?: 0L
        val paintCpu = paintSink?.cpu() ?: 0L
        LookupProfiler.section(value.profilingId, "native.document.paint") {
            for (item in value.items) {
                if (item.y >= viewport.bottom || item.y + item.height <= viewport.top || item.x >= viewport.right || item.x + item.width <= viewport.left) continue
                item.draw(canvas, chromePaint)
            }
            if (pressedRects.isNotEmpty()) {
                val previousColor = chromePaint.color
                val previousStyle = chromePaint.style
                val density = resources.displayMetrics.density
                val baseColor = recursiveSelection?.color ?: value.secondary.toArgb()
                val corner = (if (pressedIsDisclosure) 4f else 2f) * density
                chromePaint.color = (baseColor and 0x00FFFFFF) or (if (pressedIsDisclosure) 0x30000000 else 0x28000000)
                chromePaint.style = Paint.Style.FILL
                for (rect in pressedRects) {
                    canvas.drawRoundRect(rect, corner, corner, chromePaint)
                }
                if (pressedAccentStripe) {
                    val stripeW = 4f * density
                    chromePaint.color = (baseColor and 0x00FFFFFF) or 0x99000000.toInt()
                    for (rect in pressedRects) {
                        canvas.drawRect(rect.left, rect.top, minOf(rect.right, rect.left + stripeW), rect.bottom, chromePaint)
                    }
                }
                chromePaint.color = previousColor
                chromePaint.style = previousStyle
            }
            if (textSelectionRects.isNotEmpty()) {
                val previousColor = chromePaint.color
                val previousStyle = chromePaint.style
                val handleColor = recursiveSelection?.color ?: value.secondary.toArgb()
                val highlightColor = (handleColor and 0x00FFFFFF) or 0x55000000
                val cornerRadius = 2f * resources.displayMetrics.density
                chromePaint.color = highlightColor
                chromePaint.style = Paint.Style.FILL
                for (rect in textSelectionRects) {
                    canvas.drawRoundRect(rect, cornerRadius, cornerRadius, chromePaint)
                }
                chromePaint.color = handleColor
                drawSelectionHandle(canvas, textSelectionRects.first(), isStart = true, chromePaint)
                drawSelectionHandle(canvas, textSelectionRects.last(), isStart = false, chromePaint)
                chromePaint.color = previousColor
                chromePaint.style = previousStyle
            }
            if (selectionRects.isNotEmpty()) {
                val previousColor = chromePaint.color
                val previousStyle = chromePaint.style
                chromePaint.color = recursiveSelection?.color ?: value.secondary.toArgb()
                chromePaint.style = Paint.Style.FILL
                for (rect in selectionRects) canvas.drawRect(rect.left, rect.bottom - 2 * resources.displayMetrics.density,
                    rect.right, rect.bottom, chromePaint)
                chromePaint.color = previousColor
                chromePaint.style = previousStyle
            }
        }
        canvas.restoreToCount(checkpoint)
        paintSink?.event(value.profilingId, "document.first_paint", paintStart, paintSink.now(), paintSink.cpu() - paintCpu,
            "plan=${value.profilingPlanId} document=${System.identityHashCode(value)} view=${System.identityHashCode(this)} inclusive")
        if (drawn !== value) {
            drawn = value
            mark(value, "document.first_draw", dictionary)
            if (value.profilingId != 0L && android.os.Build.VERSION.SDK_INT >= 29 && isHardwareAccelerated && viewTreeObserver.isAlive) {
                viewTreeObserver.registerFrameCommitCallback {
                    mark(value, "document.frame_commit", "render-thread commit;not display presentation")
                    // First vsync after the commit is the closest app-side estimate of presentation.
                    android.view.Choreographer.getInstance().postFrameCallback {
                        mark(value, "document.frame_presented", "next vsync after commit")
                    }
                }
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(clearPressedFlash)
                downX = event.x; downY = event.y; dragged = false; longPressed = false
                val dragHandle = hitSelectionHandle(event.x, event.y)
                if (dragHandle != 0) {
                    activeDragHandle = dragHandle
                    parent?.requestDisallowInterceptTouchEvent(true)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        actionMode?.hide(3000L)
                    }
                    return true
                }
                if (textSelectionSurface == null) {
                    updatePressedHighlight(event.x, event.y)
                }
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (activeDragHandle != 0) {
                    updateHandleDrag(event.x, event.y)
                    return true
                }
                if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) {
                    dragged = true
                    removeCallbacks(longPress)
                    clearPressed()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                removeCallbacks(clearPressedFlash)
                if (activeDragHandle != 0) {
                    clearPressed()
                    activeDragHandle = 0
                    parent?.requestDisallowInterceptTouchEvent(false)
                    showSelectionActionMode()
                    return true
                }
                if (!dragged && !longPressed) {
                    if (pressedRects.isNotEmpty()) {
                        postDelayed(clearPressedFlash, 110L)
                    }
                    if (textSelectionSurface != null) {
                        clearPressed()
                        clearTextSelection()
                        performClick()
                        return true
                    }
                    val hit = document?.hit(event.x, event.y)
                    hit?.details?.let { detailsAction?.invoke(it) } ?: hit?.disclosure?.let { toggle?.invoke(it) } ?: hit?.href?.let { href ->
                        recursiveSelection?.clear()
                        val (tapX, tapY) = windowTapDp(event.x, event.y)
                        openStructuredLink(href, tapX, tapY)
                    } ?: hit?.lookup?.let {
                        if (recursiveLookup != null) {
                            val (tapX, tapY) = windowTapDp(event.x, event.y)
                            val tapped = hit.copy(tapX = tapX, tapY = tapY)
                            tapped.surface = hit.surface
                            tapped.textOffset = hit.textOffset
                            recursiveSelection?.select(this, tapped)
                            recursiveLookup?.invoke(tapped)
                        } else if (hit.kanji && kanjiLookup != null) kanjiLookup?.invoke(it) else lookup?.invoke(it)
                    }
                    performClick()
                } else {
                    clearPressed()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                removeCallbacks(clearPressedFlash)
                clearPressed()
                if (activeDragHandle != 0) {
                    activeDragHandle = 0
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                dragged = true
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    public val selectedText: String? get() = textSelectionString.ifEmpty { null }

    /** Selects part of a text, given like in [NativeGlossaryCharacter], without showing the toolbar. */
    public fun select(surface: Int, start: Int, end: Int) {
        val text = document?.items?.getOrNull(surface) as? NativeCommandSurface ?: return
        setTextSelection(text, start, end, showToolbar = false)
    }

    private fun setTextSelection(
        surface: NativeCommandSurface,
        startOffset: Int,
        endOffset: Int,
        showToolbar: Boolean,
    ): Boolean {
        if (endOffset <= startOffset) return false
        val rects = surface.rangeRects(startOffset, endOffset)
        val text = surface.rangeText(startOffset, endOffset)
        if (rects.isEmpty() || text.isEmpty()) return false
        textSelectionSurface = surface
        textSelectionStart = startOffset
        textSelectionEnd = endOffset
        textSelectionRects = rects
        textSelectionString = text
        invalidate()
        textSelectionChanged?.invoke(text)
        if (showToolbar) {
            post { showSelectionActionMode() }
        }
        return true
    }

    public fun clearTextSelection(finishActionMode: Boolean = true) {
        val hadSelection = textSelectionSurface != null || textSelectionRects.isNotEmpty()
        textSelectionSurface = null
        textSelectionStart = -1
        textSelectionEnd = -1
        textSelectionRects = emptyList()
        textSelectionString = ""
        activeDragHandle = 0
        if (finishActionMode) {
            val existing = actionMode
            actionMode = null
            existing?.finish()
        }
        if (hadSelection) {
            invalidate()
            textSelectionChanged?.invoke(null)
        }
        selectionControllerChanged?.invoke(null)
    }

    private fun handleRadiusPx(): Float = 8f * resources.displayMetrics.density

    private fun handleCenter(rect: RectF, isStart: Boolean): Pair<Float, Float> {
        val r = handleRadiusPx()
        val rawX = if (isStart) rect.left - r else rect.right + r
        val rawY = rect.bottom + r
        val maxX = maxOf(r, width.toFloat() - r)
        val maxY = maxOf(r, height.toFloat() - r)
        return rawX.coerceIn(r, maxX) to rawY.coerceIn(r, maxY)
    }

    private fun drawSelectionHandle(canvas: Canvas, rect: RectF, isStart: Boolean, paint: Paint) {
        val r = handleRadiusPx()
        val (cx, cy) = handleCenter(rect, isStart)
        val tipX = (if (isStart) rect.left else rect.right).coerceIn(0f, maxOf(1f, width.toFloat()))
        val tipY = rect.bottom.coerceIn(0f, maxOf(1f, height.toFloat()))
        canvas.drawCircle(cx, cy, r, paint)
        handlePath.reset()
        handlePath.moveTo(cx, cy)
        if (isStart) {
            handlePath.lineTo(cx, cy - r)
            handlePath.lineTo(tipX, tipY)
            handlePath.lineTo(cx + r, cy)
        } else {
            handlePath.lineTo(cx - r, cy)
            handlePath.lineTo(tipX, tipY)
            handlePath.lineTo(cx, cy - r)
        }
        handlePath.close()
        canvas.drawPath(handlePath, paint)
    }

    private fun hitSelectionHandle(x: Float, y: Float): Int {
        if (textSelectionRects.isEmpty()) return 0
        val hitRadius = 28f * resources.displayMetrics.density
        val (sx, sy) = handleCenter(textSelectionRects.first(), isStart = true)
        val (ex, ey) = handleCenter(textSelectionRects.last(), isStart = false)
        val sd = hypot(x - sx, y - sy)
        val ed = hypot(x - ex, y - ey)
        return when {
            sd <= hitRadius && ed <= hitRadius -> if (sd <= ed) 1 else 2
            sd <= hitRadius -> 1
            ed <= hitRadius -> 2
            else -> 0
        }
    }

    private fun updateHandleDrag(x: Float, y: Float) {
        val surface = textSelectionSurface ?: return
        val yOffset = handleRadiusPx() * 1.8f
        val range = surface.nearestCharRange(x, y - yOffset) ?: return
        if (range.size < 2) return
        val sampledStart = range[0]
        val sampledEnd = range[1]
        var newStart = textSelectionStart
        var newEnd = textSelectionEnd
        if (activeDragHandle == 1) {
            if (sampledStart < textSelectionEnd) {
                newStart = sampledStart
            } else if (sampledEnd > textSelectionEnd) {
                newStart = textSelectionEnd
                newEnd = sampledEnd
                activeDragHandle = 2
            }
        } else if (activeDragHandle == 2) {
            if (sampledEnd > textSelectionStart) {
                newEnd = sampledEnd
            } else if (sampledStart < textSelectionStart) {
                newEnd = textSelectionStart
                newStart = sampledStart
                activeDragHandle = 1
            }
        }
        if (newStart != textSelectionStart || newEnd != textSelectionEnd) {
            setTextSelection(surface, newStart, newEnd, showToolbar = false)
        }
    }

    private fun showSelectionActionMode() {
        if (textSelectionRects.isEmpty() || !isAttachedToWindow) return
        if (!hasFocus()) requestFocus()
        val existing = actionMode
        if (existing != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                existing.hide(0L)
                existing.invalidateContentRect()
            } else {
                existing.invalidate()
            }
            return
        }
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val callback = object : ActionMode.Callback2() {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                    populateSelectionMenu(menu, useShowAsAction = true)
                    return true
                }

                override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

                override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                    return handleSelectionAction(item.itemId, mode)
                }

                override fun onDestroyActionMode(mode: ActionMode) {
                    if (mode === actionMode) {
                        actionMode = null
                        activeProcessTextActions = emptyList()
                        clearTextSelection(finishActionMode = false)
                    }
                }

                override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
                    computeSelectionBounds(outRect)
                }
            }
            runCatching { startActionMode(callback, ActionMode.TYPE_FLOATING) }.getOrNull()
        } else {
            val callback = object : ActionMode.Callback {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                    populateSelectionMenu(menu, useShowAsAction = false)
                    return true
                }

                override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

                override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                    return handleSelectionAction(item.itemId, mode)
                }

                override fun onDestroyActionMode(mode: ActionMode) {
                    if (mode === actionMode) {
                        actionMode = null
                        activeProcessTextActions = emptyList()
                        clearTextSelection(finishActionMode = false)
                    }
                }
            }
            runCatching { startActionMode(callback) }.getOrNull()
        }
        actionMode = mode
        if (mode == null) {
            publishSelectionController()
        } else {
            selectionControllerChanged?.invoke(null)
        }
    }

    private fun populateSelectionMenu(menu: Menu, useShowAsAction: Boolean) {
        val copyItem = menu.add(Menu.NONE, MENU_COPY, 0, android.R.string.copy)
        val lookupItem = if (recursiveLookup != null || lookup != null) {
            menu.add(Menu.NONE, MENU_LOOKUP, 1, "Lookup")
        } else {
            null
        }
        val shareItem = menu.add(Menu.NONE, MENU_SHARE, 2, "Share")
        val selectAllItem = menu.add(Menu.NONE, MENU_SELECT_ALL, 3, android.R.string.selectAll)
        if (useShowAsAction) {
            copyItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            lookupItem?.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            shareItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            selectAllItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        val actions = queryProcessTextActions(context)
        activeProcessTextActions = actions
        actions.forEachIndexed { index, action ->
            val item = menu.add(
                Menu.NONE,
                MENU_PROCESS_TEXT_BASE + index,
                Menu.CATEGORY_SECONDARY + index,
                action.label,
            )
            action.icon?.let { item.icon = it }
            if (useShowAsAction) {
                item.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }
        }
    }

    private fun publishSelectionController() {
        val currentText = textSelectionString
        if (currentText.isEmpty() || textSelectionRects.isEmpty()) {
            selectionControllerChanged?.invoke(null)
            return
        }
        val canLookup = recursiveLookup != null || lookup != null
        val processTextActions = queryProcessTextActions(context)
        selectionControllerChanged?.invoke(
            NativeSelectionController(
                text = currentText,
                onCopy = { performSelectionCopy() },
                onSelectAll = { performSelectionSelectAll(mode = null) },
                onLookup = if (canLookup) ({ performSelectionLookup() }) else null,
                onClear = { clearTextSelection() },
                onShare = { performSelectionShare() },
                processTextActions = processTextActions,
                onProcessText = { action -> performSelectionProcessText(action) },
            ),
        )
    }

    private fun computeSelectionBounds(outRect: Rect) {
        if (textSelectionRects.isEmpty()) {
            outRect.setEmpty()
            return
        }
        val bounds = RectF(textSelectionRects.first())
        for (i in 1 until textSelectionRects.size) {
            bounds.union(textSelectionRects[i])
        }
        val handlePad = (handleRadiusPx() * 2.5f).toInt()
        outRect.set(
            bounds.left.toInt().coerceAtLeast(0),
            bounds.top.toInt().coerceAtLeast(0),
            bounds.right.toInt().coerceAtMost(width),
            (bounds.bottom.toInt() + handlePad).coerceAtMost(height),
        )
    }

    private fun performSelectionCopy() {
        val chosen = textSelectionString
        if (chosen.isNotEmpty()) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("Chimahon", chosen))
            Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
        }
        clearTextSelection()
    }

    private fun performSelectionSelectAll(mode: ActionMode?): Boolean {
        val surface = textSelectionSurface ?: return false
        val bounds = surface.sourceBounds() ?: return false
        if (bounds.size == 2 && bounds[1] > bounds[0]) {
            setTextSelection(surface, bounds[0], bounds[1], showToolbar = false)
            if (mode != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    mode.invalidateContentRect()
                }
            } else {
                publishSelectionController()
            }
            return true
        }
        return false
    }

    private fun performSelectionLookup() {
        val chosen = textSelectionString.trim()
        val rect = Rect()
        computeSelectionBounds(rect)
        val (tapX, tapY) = windowTapDp(rect.exactCenterX(), rect.exactCenterY())
        clearTextSelection()
        if (chosen.isNotEmpty()) {
            if (recursiveLookup != null) {
                recursiveLookup?.invoke(NativeGlossaryHit(lookup = chosen, tapX = tapX, tapY = tapY))
            } else {
                lookup?.invoke(chosen)
            }
        }
    }

    private fun performSelectionShare() {
        val chosen = textSelectionString.trim()
        clearTextSelection()
        if (chosen.isNotEmpty()) {
            launchShareText(context, chosen)
        }
    }

    private fun performSelectionProcessText(action: ExternalTextAction) {
        val chosen = textSelectionString.trim()
        clearTextSelection()
        if (chosen.isNotEmpty()) {
            launchProcessTextAction(context, action, chosen)
        }
    }

    private fun handleSelectionAction(itemId: Int, mode: ActionMode): Boolean {
        when (itemId) {
            MENU_COPY -> {
                performSelectionCopy()
                return true
            }
            MENU_SELECT_ALL -> return performSelectionSelectAll(mode)
            MENU_LOOKUP -> {
                performSelectionLookup()
                return true
            }
            MENU_SHARE -> {
                performSelectionShare()
                return true
            }
        }
        if (itemId >= MENU_PROCESS_TEXT_BASE) {
            val action = activeProcessTextActions.getOrNull(itemId - MENU_PROCESS_TEXT_BASE) ?: return false
            performSelectionProcessText(action)
            return true
        }
        return false
    }

    private fun windowTapDp(x: Float, y: Float): Pair<Float, Float> {
        val position = IntArray(2)
        getLocationInWindow(position)
        val density = resources.displayMetrics.density
        return (position[0] + x) / density to (position[1] + y) / density
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPress)
        clearPressed()
        clearTextSelection()
        if (viewTreeObserver.isAlive) viewTreeObserver.removeOnPreDrawListener(viewportListener)
        document?.items?.filterIsInstance<NativeCommandSurface>()?.forEach { it.clearRaster() }
        drawnRasterBounds.setEmpty()
        composeVisibleBounds.setEmpty()
        hasComposeVisibleBounds = false
        super.onDetachedFromWindow()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.TextView"
        info.text = document?.text
        document?.disclosures?.forEachIndexed { index, item ->
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(DISCLOSURE_ACTION + index,
                item.source.children.filterIsInstance<StructuredNode.Text>().joinToString("") { it.text }.ifBlank { "Details" }))
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
        val index = action - DISCLOSURE_ACTION
        document?.disclosures?.getOrNull(index)?.let { toggle?.invoke(it.source); return true }
        return super.performAccessibilityAction(action, arguments)
    }

    private fun openStructuredLink(href: String, tapX: Float, tapY: Float) {
        val clean = href.trim()
        if (clean.isEmpty() || clean.startsWith("javascript:", ignoreCase = true)) return
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
                if (generateSequence(context) { (it as? ContextWrapper)?.baseContext }.none { it is Activity }) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            runCatching { context.startActivity(intent) }
            return
        }
        val query = parseInternalLookupQuery(clean) ?: return
        if (recursiveLookup != null) recursiveLookup?.invoke(NativeGlossaryHit(lookup = query, tapX = tapX, tapY = tapY))
        else lookup?.invoke(query)
    }

    companion object {
        private const val DISCLOSURE_ACTION = 0x01020000
        private const val MENU_COPY = 1
        private const val MENU_SELECT_ALL = 2
        private const val MENU_LOOKUP = 3
        private const val MENU_SHARE = 4
        private const val MENU_PROCESS_TEXT_BASE = 100
    }
}

internal fun parseInternalLookupQuery(href: String): String? {
    val clean = href.trim()
    if (clean.isEmpty() || clean.startsWith("javascript:", ignoreCase = true) ||
        clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)
    ) return null
    val queryString = clean.substringAfter('?', "").substringBefore('#')
    if (queryString.isEmpty()) return null
    var q: String? = null
    var term: String? = null
    for (pair in queryString.split('&')) {
        val sep = pair.indexOf('=')
        if (sep <= 0) continue
        val key = runCatching { URLDecoder.decode(pair.substring(0, sep), "UTF-8") }.getOrDefault(pair.substring(0, sep))
        val value = runCatching { URLDecoder.decode(pair.substring(sep + 1), "UTF-8") }.getOrDefault(pair.substring(sep + 1))
        if (value.isBlank()) continue
        when (key) {
            "query" -> return value
            "q" -> if (q == null) q = value
            "term" -> if (term == null) term = value
        }
    }
    return q ?: term
}
