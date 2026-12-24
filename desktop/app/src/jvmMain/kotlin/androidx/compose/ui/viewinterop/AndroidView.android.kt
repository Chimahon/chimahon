package androidx.compose.ui.viewinterop

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.fragment.app.DesktopFragmentManager
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import desktop.view.DesktopViewHost
import desktop.view.desktopTouchInput
import desktop.view.webViewInput

/**
 * Desktop AndroidView host: creates the Android view, measures it with the
 * Compose constraints like Android's AndroidView does (so wrap-content views
 * such as NativeGlossaryView keep their intrinsic height inside LazyColumn),
 * lays it out through the shared DesktopViewHost (same Skia-backed path as
 * reader viewers), repaints on view invalidate/layout hooks, and dispatches
 * pointer + wheel events.
 */
@Composable
fun <T : View> AndroidView(
    factory: (Context) -> T,
    modifier: Modifier = Modifier,
    update: (T) -> Unit = NoOpUpdate,
) = AndroidView(factory, modifier, onReset = null, update = update)

@Composable
fun <T : View> AndroidView(
    factory: (Context) -> T,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") onReset: ((T) -> Unit)? = null,
    onRelease: (T) -> Unit = NoOpUpdate,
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
    val currentOnRelease by rememberUpdatedState(onRelease)
    DisposableEffect(view) {
        onDispose { currentOnRelease(view) }
    }
    val host = remember(view) { DesktopViewHost(view) }
    var drawTick by remember { mutableIntStateOf(0) }
    var layoutTick by remember { mutableIntStateOf(0) }
    var composeView by remember(view) { mutableStateOf(view.hostedComposeView()) }

    DisposableEffect(host) {
        val onInvalidate = Runnable { drawTick++ }
        val onLayout = Runnable {
            host.markLayout()
            layoutTick++
            drawTick++
            composeView = view.hostedComposeView()
        }
        desktopand.ViewHooks.addInvalidateListener(onInvalidate)
        desktopand.ViewHooks.addLayoutListener(onLayout)
        onDispose {
            desktopand.ViewHooks.removeInvalidateListener(onInvalidate)
            desktopand.ViewHooks.removeLayoutListener(onLayout)
        }
    }

    if (view is FragmentContainerView) {
        DisposableEffect(view) {
            val fragmentManager = (context as? FragmentActivity)?.supportFragmentManager as? DesktopFragmentManager
            fragmentManager?.attachContainer(view)
            onDispose { fragmentManager?.detachContainer(view) }
        }
    }

    SideEffect {
        runCatching { currentUpdate(view) }
            .onFailure { System.err.println("[AndroidView] update failed: ${it.stackTraceToString()}") }
    }

    composeView?.let {
        Box(modifier) { it.Content() }
        return
    }

    val webView = remember(view) { view.hostedWebView() }
    Layout(
        modifier = if (webView != null) modifier.webViewInput(webView) else modifier.desktopTouchInput(
            host = host,
            onEvent = { drawTick++ },
            onScroll = { deltaY ->
                val handled = host.scrollWheel(deltaY)
                if (handled) drawTick++
                handled
            },
            consumeTouch = false,
        ),
        content = {
            Canvas(Modifier.fillMaxSize()) {
                drawTick
                val w = size.width.toInt()
                val h = size.height.toInt()
                if (w > 0 && h > 0) {
                    drawIntoCanvas { canvas ->
                        host.render(canvas.nativeCanvas, w, h)
                    }
                }
            }
        },
    ) { measurables, constraints ->
        // Reading this state re-runs measurement when the hosted view calls
        // requestLayout() (e.g. NativeGlossaryView.bind changes document height).
        @Suppress("UNUSED_EXPRESSION") layoutTick
        val params = view.layoutParams
        view.measure(
            constraints.toAndroidMeasureSpec(isWidth = true, params?.width),
            constraints.toAndroidMeasureSpec(isWidth = false, params?.height),
        )
        val maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight else Int.MAX_VALUE
        val measuredWidth = view.measuredWidth.coerceIn(constraints.minWidth, maxWidth)
        val measuredHeight = view.measuredHeight.coerceIn(constraints.minHeight, maxHeight)
        host.layout(measuredWidth, measuredHeight)
        val placeable = measurables.firstOrNull()?.measure(Constraints.fixed(measuredWidth, measuredHeight))
        layout(measuredWidth, measuredHeight) {
            placeable?.place(0, 0)
        }
    }
}

/** Compose content hosted by the view itself or as a container's only child (e.g. a fragment's view). */
private fun View.hostedComposeView(): AbstractComposeView? =
    this as? AbstractComposeView
        ?: (this as? ViewGroup)?.takeIf { it.childCount == 1 }?.getChildAt(0) as? AbstractComposeView

private fun View.hostedWebView(): WebView? =
    this as? WebView ?: (this as? ViewGroup)?.takeIf { it.childCount == 1 }?.getChildAt(0)?.hostedWebView()

private fun Constraints.toAndroidMeasureSpec(isWidth: Boolean, preferred: Int?): Int {
    val min = if (isWidth) minWidth else minHeight
    val max = if (isWidth) maxWidth else maxHeight
    val bounded = if (isWidth) hasBoundedWidth else hasBoundedHeight
    return when {
        preferred != null && preferred >= 0 ->
            View.MeasureSpec.makeMeasureSpec(preferred.coerceIn(min, max), View.MeasureSpec.EXACTLY)
        bounded && (min == max || preferred == ViewGroup.LayoutParams.MATCH_PARENT) ->
            View.MeasureSpec.makeMeasureSpec(max, View.MeasureSpec.EXACTLY)
        bounded -> View.MeasureSpec.makeMeasureSpec(max, View.MeasureSpec.AT_MOST)
        else -> View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    }
}

private val NoOpUpdate: (View) -> Unit = {}
