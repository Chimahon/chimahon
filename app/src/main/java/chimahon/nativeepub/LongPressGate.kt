package chimahon.nativeepub

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

/**
 * A deliberately firm long press for text selection.
 *
 * This mirrors how Android itself resolves the same gesture in
 * `View.checkForLongClick` / `GestureDetector` / the TextView editor:
 * a press becomes a long press only after the system long-press timeout
 * (400 ms by default, user-adjustable) *without* the finger leaving the
 * touch slop, and gestures the input classifier marks ambiguous get both
 * thresholds multiplied (2x timeout, 2x slop). GestureDetector exposes none
 * of that per-view, so the timing lives here; the callback then decides
 * whether there is actually a word under the down point (a strict glyph hit,
 * not the nearest glyph). Readers that select text in a scroll view
 * (KOReader's 500 ms hold, WebView's selection) use the same ingredients:
 * hold still, then drag.
 */
class LongPressGate(
    private val view: View,
    private val delayMs: Long = DEFAULT_DELAY_MS,
    private val onLongPress: (x: Float, y: Float) -> Boolean,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val config = ViewConfiguration.get(view.context)
    private val slop = config.scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var effectiveDelayMs = delayMs
    private var pointerId = -1
    private var armed = false
    private var ambiguousExtended = false

    private val fire = object : Runnable {
        override fun run() {
            if (!armed) return
            // postDelayed can be late; never fire early if the main thread was
            // busy and the callback ran ahead of the requested hold.
            val elapsed = SystemClock.uptimeMillis() - downAt
            if (elapsed < effectiveDelayMs) {
                handler.postDelayed(this, effectiveDelayMs - elapsed)
                return
            }
            armed = false
            pointerId = -1
            onLongPress(downX, downY)
        }
    }

    fun onDown(event: MotionEvent) {
        cancel()
        downX = event.x
        downY = event.y
        downAt = event.downTime
        effectiveDelayMs = delayMs
        ambiguousExtended = false
        pointerId = event.getPointerId(0)
        armed = true
        handler.postDelayed(fire, delayMs)
    }

    fun onMove(event: MotionEvent) {
        if (!armed) return
        if (event.pointerCount > 1) {
            cancel()
            return
        }
        val index = event.findPointerIndex(pointerId)
        if (index < 0) {
            cancel()
            return
        }
        // The input classifier flags gestures it cannot yet tell apart from a
        // scroll. Android responds by doubling both thresholds; do the same
        // once per press instead of guessing.
        if (!ambiguousExtended && Build.VERSION.SDK_INT >= 29 &&
            event.classification == MotionEvent.CLASSIFICATION_AMBIGUOUS_GESTURE
        ) {
            ambiguousExtended = true
            @Suppress("DEPRECATION")
            val multiplier = ViewConfiguration.getAmbiguousGestureMultiplier()
                .coerceIn(1f, 3f)
            effectiveDelayMs = (delayMs * multiplier).toLong()
            val remaining = downAt + effectiveDelayMs - SystemClock.uptimeMillis()
            handler.removeCallbacks(fire)
            handler.postDelayed(fire, remaining.coerceAtLeast(0L))
        }
        val limit = slop * if (ambiguousExtended) 2f else 1f
        val dx = event.getX(index) - downX
        val dy = event.getY(index) - downY
        if (hypot(dx, dy) > limit) cancel()
    }

    fun onUp() = cancel()

    fun onCancel() = cancel()

    fun cancel() {
        armed = false
        pointerId = -1
        handler.removeCallbacks(fire)
    }

    private companion object {
        // 400 ms is the system default; 650 ms is still a comfortable hold but
        // much harder to trigger while reading.
        const val DEFAULT_DELAY_MS = 650L
    }
}
