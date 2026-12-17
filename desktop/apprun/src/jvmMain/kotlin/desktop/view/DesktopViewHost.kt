package desktop.view

import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.Modifier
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
}

/**
 * Translates Compose pointer events to Android MotionEvents for a hosted
 * view hierarchy. Textual/gesture-specific handling stays in the caller.
 */
fun Modifier.desktopTouchInput(
    host: DesktopViewHost,
    onEvent: () -> Unit,
    onScroll: (Float) -> Unit = {},
): Modifier = pointerInput(host) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull() ?: continue
            when (event.type) {
                PointerEventType.Press -> {
                    if (host.touch(change.position.x, change.position.y, MotionEvent.ACTION_DOWN)) {
                        onEvent()
                    }
                    change.consume()
                }
                PointerEventType.Move -> if (event.changes.any { it.pressed } && change.position != change.previousPosition) {
                    if (host.touch(change.position.x, change.position.y, MotionEvent.ACTION_MOVE)) {
                        onEvent()
                    }
                    change.consume()
                }
                PointerEventType.Release -> {
                    if (host.touch(change.position.x, change.position.y, MotionEvent.ACTION_UP)) {
                        onEvent()
                    }
                    change.consume()
                }
                PointerEventType.Scroll -> {
                    onScroll(change.scrollDelta.y)
                    change.consume()
                }
            }
        }
    }
}
