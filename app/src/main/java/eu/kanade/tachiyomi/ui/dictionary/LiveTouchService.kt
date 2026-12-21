package eu.kanade.tachiyomi.ui.dictionary

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent
import kotlin.math.hypot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Does not request node access, key events or touch exploration. Idle outside a live session. */
class LiveTouchService : AccessibilityService() {
    internal companion object {
        var connected: LiveTouchService? = null
            private set
    }

    internal var session: LiveReadingSession? = null
        set(value) {
            field = value
            val info = serviceInfo ?: return
            info.eventTypes = if (value == null) {
                0
            } else {
                AccessibilityEvent.TYPE_VIEW_SCROLLED or AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            }
            serviceInfo = info
        }

    override fun onServiceConnected() {
        session = null
        connected = this
    }

    internal var externalWindow = -1
        private set
    internal var externalPackage: String? = null
        private set

    override fun onDestroy() {
        if (connected === this) connected = null
        session?.stop()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString()
        if (pkg == packageName || session == null) return
        externalWindow = event.windowId
        externalPackage = pkg
        session?.screenChanged()
    }

    override fun onInterrupt() {
        session?.stop()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (connected === this) connected = null
        session?.stop()
        return super.onUnbind(intent)
    }

    internal suspend fun replay(path: Path, duration: Long) {
        val result = CompletableDeferred<Unit>()
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription) {
                result.complete(Unit)
            }

            override fun onCancelled(gestureDescription: GestureDescription) {
                result.complete(Unit)
            }
        }
        if (dispatchGesture(gesture, callback, null)) withTimeoutOrNull(duration + 1500) { result.await() }
    }
}

/** Only the text rectangles own input. A gesture cannot change windows after DOWN. */
internal class LiveTargets(private val service: LiveTouchService) {
    private val wm = service.getSystemService(WindowManager::class.java)!!
    private val windows = mutableListOf<View>()
    private val slop = ViewConfiguration.get(service).scaledTouchSlop
    private val dp = service.resources.displayMetrics.density

    fun clear() {
        windows.forEach { runCatching { wm.removeViewImmediate(it) } }
        windows.clear()
    }

    fun install(lines: List<Rect>, width: Int, height: Int, onGesture: (Rect, Float, Float, Path?, Long) -> Unit) {
        clear()
        val edge = (16 * dp).toInt()
        val bar = (32 * dp).toInt()
        val safe = Rect(edge, bar, width - edge, height - bar)
        for (line in lines.take(32)) {
            val bounds = Rect(line)
            if (!bounds.intersect(safe)) continue
            val params = LayoutParams(
                bounds.width(),
                bounds.height(),
                LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = bounds.left
                y = bounds.top
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    setFitInsetsTypes(0)
                }
            }
            val view = View(service)
            var downX = 0f
            var downY = 0f
            var moved = false
            var tracking = false
            val path = Path()
            view.setOnTouchListener { _, event ->
                val x = event.rawX.coerceIn(0f, width - 1f)
                val y = event.rawY.coerceIn(0f, height - 1f)
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        tracking = true
                        downX = x
                        downY = y
                        moved = false
                        path.reset()
                        path.moveTo(x, y)
                    }
                    MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tracking = false
                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> if (tracking) {
                        moved = moved || hypot(x - downX, y - downY) > slop
                        path.lineTo(x, y)
                        if (event.actionMasked == MotionEvent.ACTION_UP) {
                            tracking = false
                            val duration = (event.eventTime - event.downTime).coerceIn(1, 5000)
                            val forward = moved || duration >= ViewConfiguration.getLongPressTimeout()
                            onGesture(line, downX, downY, if (forward) Path(path) else null, duration)
                        }
                    }
                }
                true
            }
            // Drop OEM-adjusted windows instead of intercepting unrelated coordinates.
            view.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    view.viewTreeObserver.removeOnPreDrawListener(this)
                    val origin = IntArray(2)
                    view.getLocationOnScreen(origin)
                    if (origin[0] != bounds.left || origin[1] != bounds.top) {
                        view.post {
                            if (windows.remove(view)) runCatching { wm.removeViewImmediate(view) }
                        }
                    }
                    return true
                }
            })
            wm.addView(view, params)
            windows += view
        }
    }
}
