package chimahon.nativeepub

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

/**
 * Standard Android long press detector for text selection.
 *
 * Uses the system long-press timeout (`ViewConfiguration.getLongPressTimeout()`,
 * 400 ms by default and user-adjustable in Accessibility settings) and standard
 * touch slop (`scaledTouchSlop`), firing immediately when the hold completes
 * without extra delay multipliers so long-pressing feels identical to normal
 * Android apps (TextView / WebView / Chrome).
 */
class LongPressGate(
    private val view: View,
    private val delayMs: Long = SYSTEM_DEFAULT,
    private val onLongPress: (x: Float, y: Float) -> Boolean,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val config = ViewConfiguration.get(view.context)
    private val slop = config.scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var effectiveDelayMs = 0L
    private var pointerId = -1
    private var armed = false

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
        effectiveDelayMs = if (delayMs >= 0L) delayMs else ViewConfiguration.getLongPressTimeout().toLong()
        pointerId = event.getPointerId(0)
        armed = true
        handler.postDelayed(fire, effectiveDelayMs)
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
        val dx = event.getX(index) - downX
        val dy = event.getY(index) - downY
        if (hypot(dx, dy) > slop) cancel()
    }

    fun onUp() = cancel()

    fun onCancel() = cancel()

    fun cancel() {
        armed = false
        pointerId = -1
        handler.removeCallbacks(fire)
    }

    private companion object {
        const val SYSTEM_DEFAULT = -1L
    }
}
