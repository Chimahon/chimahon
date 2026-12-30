package desktop.view

import android.view.MotionEvent
import android.view.View
import android.view.ViewParent
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import org.jetbrains.skia.Image

/**
 * Hosts an Android view hierarchy on the JVM desktop: measure/layout at the
 * Compose container size and render into a Skia raster image that Compose
 * draws on its own canvas. Shared by the real-app viewer host and the
 * AndroidView interop shim.
 */
class DesktopViewHost(val root: View) {
    private var lastWidth = -1
    private var lastHeight = -1
    private var layoutDirty = true
    private var downTime = 0L

    @Volatile
    var disallowIntercept: Boolean = false
        internal set

    init {
        root.setHostParent(
            ViewParent { disallow ->
                disallowIntercept = disallow
            },
        )
    }

    fun markLayout() {
        layoutDirty = true
    }

    fun layout(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        lastWidth = width
        lastHeight = height
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, width, height)
    }

    fun relayout() {
        if (lastWidth > 0 && lastHeight > 0) layout(lastWidth, lastHeight)
    }

    /**
     * Routes desktop scroll wheel deltas to the deepest visible view via standard
     * Android `ACTION_SCROLL` (`onGenericMotionEvent`), falling back to
     * `ScrollView` / `HorizontalScrollView` scrolling if unhandled.
     */
    fun scrollWheel(deltaY: Float, deltaX: Float = 0f, x: Float = 0f, y: Float = 0f): Boolean {
        if (deltaY == 0f && deltaX == 0f) return false
        val scrollEvent = MotionEvent.obtainScroll(
            System.currentTimeMillis(),
            x,
            y,
            -deltaY,
            deltaX,
        )
        if (dispatchGenericMotionRecursive(root, scrollEvent)) return true
        val step = (deltaY * 120f).toInt().let {
            if (it == 0 && deltaY != 0f) (if (deltaY > 0f) 120 else -120) else it
        }
        if (step == 0) return false
        return dispatchWheelRecursive(root, step)
    }

    private fun dispatchGenericMotionRecursive(view: View, event: MotionEvent): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (view is android.view.ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                if (dispatchGenericMotionRecursive(view.getChildAt(i), event)) return true
            }
        }
        return view.onGenericMotionEvent(event)
    }

    private fun dispatchWheelRecursive(view: View, step: Int): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (view is android.widget.ScrollView && view.canScrollVertically(step)) {
            view.scrollBy(0, step)
            return true
        }
        if (view is android.widget.HorizontalScrollView && view.canScrollHorizontally(-step)) {
            view.scrollBy(-step, 0)
            return true
        }
        if (view is android.view.ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                if (dispatchWheelRecursive(view.getChildAt(i), step)) return true
            }
        }
        return false
    }

    fun render(width: Int, height: Int): Image {
        if (layoutDirty || root.width != width || root.height != height) {
            layout(width, height)
            layoutDirty = false
        }
        return desktopand.ViewHooks.render(root, width, height)
    }

    fun render(skiaCanvas: org.jetbrains.skia.Canvas, width: Int, height: Int) {
        if (layoutDirty || root.width != width || root.height != height) {
            layout(width, height)
            layoutDirty = false
        }
        desktopand.ViewHooks.render(root, skiaCanvas, width, height)
    }

    fun touch(x: Float, y: Float, action: Int): Boolean {
        if (action == MotionEvent.ACTION_DOWN) downTime = System.currentTimeMillis()
        return root.dispatchTouchEvent(
            MotionEvent.obtain(downTime, System.currentTimeMillis(), action, x, y, 0),
        )
    }

    companion object {
        private val activeHosts = java.util.concurrent.CopyOnWriteArrayList<DesktopViewHost>()

        internal fun registerActive(host: DesktopViewHost) {
            activeHosts.remove(host)
            activeHosts.add(host)
        }

        internal fun unregisterActive(host: DesktopViewHost) {
            activeHosts.remove(host)
        }

        /** Dispatches a scroll delta (positive = forward) to the most recently mounted visible host. */
        fun scrollActive(deltaY: Float): Boolean {
            for (i in activeHosts.size - 1 downTo 0) {
                val host = activeHosts.getOrNull(i) ?: continue
                if (host.scrollWheel(deltaY)) return true
            }
            return false
        }
    }
}

/**
 * Translates Compose pointer events to Android MotionEvents for a hosted
 * view hierarchy. Textual/gesture-specific handling stays in the caller.
 */
fun Modifier.desktopTouchInput(
    host: DesktopViewHost,
    onEvent: () -> Unit,
    onScroll: (Float) -> Boolean = { false },
    onScrollXY: ((deltaY: Float, deltaX: Float, x: Float, y: Float) -> Boolean)? = null,
    consumeTouch: Boolean = true,
): Modifier = pointerInput(host, consumeTouch) {
    awaitPointerEventScope {
        var activeTouch = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val change = event.changes.firstOrNull() ?: continue
            when (event.type) {
                PointerEventType.Press -> {
                    host.disallowIntercept = false
                    activeTouch = true
                    if (host.touch(change.position.x, change.position.y, MotionEvent.ACTION_DOWN)) {
                        onEvent()
                        if (consumeTouch || host.disallowIntercept) {
                            change.consume()
                        }
                    }
                }
                PointerEventType.Move -> if (activeTouch && event.changes.any { it.pressed } && change.position != change.previousPosition) {
                    if (!consumeTouch && change.isConsumed) {
                        host.touch(change.position.x, change.position.y, MotionEvent.ACTION_CANCEL)
                        activeTouch = false
                        onEvent()
                    } else {
                        if (host.touch(change.position.x, change.position.y, MotionEvent.ACTION_MOVE)) {
                            onEvent()
                            if (consumeTouch || host.disallowIntercept) {
                                change.consume()
                            }
                        }
                        if (!consumeTouch && !host.disallowIntercept) {
                            val finalEvent = awaitPointerEvent(PointerEventPass.Final)
                            val finalChange = finalEvent.changes.firstOrNull()
                            if (finalChange != null && finalChange.isConsumed) {
                                host.touch(finalChange.position.x, finalChange.position.y, MotionEvent.ACTION_CANCEL)
                                activeTouch = false
                                onEvent()
                            }
                        }
                    }
                }
                PointerEventType.Release -> {
                    if (activeTouch) {
                        val handled = host.touch(change.position.x, change.position.y, MotionEvent.ACTION_UP)
                        activeTouch = false
                        host.disallowIntercept = false
                        if (handled) {
                            onEvent()
                            if (consumeTouch) {
                                change.consume()
                            }
                        }
                    }
                }
                PointerEventType.Scroll -> {
                    val handled = onScrollXY?.invoke(
                        change.scrollDelta.y,
                        change.scrollDelta.x,
                        change.position.x,
                        change.position.y,
                    ) ?: onScroll(change.scrollDelta.y)
                    if (handled) {
                        change.consume()
                    }
                }
            }
        }
    }
}
