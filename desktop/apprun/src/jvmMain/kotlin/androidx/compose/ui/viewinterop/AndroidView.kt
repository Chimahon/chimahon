package androidx.compose.ui.viewinterop

import android.content.Context
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import desktop.view.DesktopViewHost
import desktop.view.desktopTouchInput

/**
 * Desktop AndroidView host: creates the Android view, lays it out through the
 * shared DesktopViewHost (same Skia-backed path as reader viewers), repaints on
 * view invalidate/layout hooks, and dispatches pointer + wheel events.
 */
@Composable
fun <T : View> AndroidView(
    factory: (Context) -> T,
    modifier: Modifier = Modifier,
    update: (T) -> Unit = NoOpUpdate,
) {
    val context = LocalContext.current
    val view = remember {
        runCatching { factory(context) }
            .onFailure { System.err.println("[AndroidView] factory failed: $it") }
            .getOrNull()
    }
    if (view == null) {
        Box(modifier)
        return
    }

    val currentUpdate by rememberUpdatedState(update)
    val host = remember(view) { DesktopViewHost(view) }
    var tick by remember { mutableIntStateOf(0) }

    DisposableEffect(host) {
        val onInvalidate = Runnable { tick++ }
        val onLayout = Runnable {
            host.markLayout()
            tick++
        }
        desktopand.ViewHooks.addInvalidateListener(onInvalidate)
        desktopand.ViewHooks.addLayoutListener(onLayout)
        onDispose {
            desktopand.ViewHooks.removeInvalidateListener(onInvalidate)
            desktopand.ViewHooks.removeLayoutListener(onLayout)
        }
    }

    SideEffect {
        runCatching { currentUpdate(view) }
    }

    Box(
        modifier
            .onSizeChanged { size ->
                host.layout(size.width, size.height)
                tick++
            }
            .desktopTouchInput(
                host = host,
                onEvent = { tick++ },
                onScroll = { deltaY ->
                    if (host.scrollWheel(deltaY)) {
                        tick++
                    }
                },
            ),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            tick // redraw on layout/input/invalidate
            val w = size.width.toInt()
            val h = size.height.toInt()
            if (w > 0 && h > 0) {
                drawIntoCanvas { canvas ->
                    host.render(canvas.nativeCanvas, w, h)
                }
            }
        }
    }
}

private val NoOpUpdate: (View) -> Unit = {}
