package androidx.compose.ui.viewinterop

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.tooling.ComposeToolingApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.unit.Constraints
import androidx.fragment.app.DesktopFragmentManager
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import desktop.player.DesktopNativeWindow
import desktop.view.DesktopViewHost
import desktop.view.desktopTouchInput
import kotlinx.coroutines.delay
import org.jetbrains.skiko.SkiaLayer
import java.awt.Rectangle
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Area
import java.awt.geom.Rectangle2D
import javax.swing.JPanel
import javax.swing.SwingUtilities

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
    onReset: ((T) -> Unit)? = null,
    onRelease: (T) -> Unit = NoOpUpdate,
    update: (T) -> Unit = NoOpUpdate,
) {
    val currentOnRelease by rememberUpdatedState(onRelease)
    var createdView by remember { mutableStateOf<T?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            createdView?.let { v ->
                runCatching { currentOnRelease(v) }
            }
        }
    }
    AndroidView(
        factory = { ctx -> factory(ctx).also { createdView = it } },
        modifier = modifier,
        update = update,
    )
}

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
        DesktopViewHost.registerActive(host)
        onDispose {
            DesktopViewHost.unregisterActive(host)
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

    if (view is WebView) {
        NativeWebViewHost(view = view, modifier = modifier)
        return
    }

    composeView?.let {
        Box(modifier) { it.Content() }
        return
    }

    Layout(
        modifier = modifier.desktopTouchInput(
            host = host,
            onEvent = { drawTick++ },
            onScrollXY = { deltaY, deltaX, x, y ->
                val handled = host.scrollWheel(deltaY, deltaX, x, y)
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
        view.measure(constraints.toAndroidMeasureSpec(isWidth = true), constraints.toAndroidMeasureSpec(isWidth = false))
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

private fun Constraints.toAndroidMeasureSpec(isWidth: Boolean): Int {
    val min = if (isWidth) minWidth else minHeight
    val max = if (isWidth) maxWidth else maxHeight
    val bounded = if (isWidth) hasBoundedWidth else hasBoundedHeight
    return when {
        bounded && min == max -> View.MeasureSpec.makeMeasureSpec(max, View.MeasureSpec.EXACTLY)
        bounded -> View.MeasureSpec.makeMeasureSpec(max, View.MeasureSpec.AT_MOST)
        else -> View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    }
}

private val NoOpUpdate: (View) -> Unit = {}

/** False while something covers the page: its native window is always above Compose content. */
val LocalWebViewVisible = compositionLocalOf { true }

/** Also of dialogs, but not of tooltips, which have nothing to click. */
@OptIn(ComposeToolingApi::class)
private fun ComposeWindow.menuBounds(): Rectangle? {
    val scale = graphicsConfiguration.defaultTransform.scaleX
    return semanticsOwners.drop(1)
        .map { it.rootSemanticsNode }
        .filter { it.isClickable() }
        .map { root ->
            // The nodes around a menu fill the window.
            val nodes = generateSequence(root) { it.children.singleOrNull() }
            (nodes.firstOrNull { it.size != root.size } ?: root).boundsInWindow
        }
        .map { Rectangle2D.Double(it.left / scale, it.top / scale, it.width / scale, it.height / scale).bounds }
        .reduceOrNull(Rectangle::union)
}

private fun SemanticsNode.isClickable(): Boolean =
    SemanticsActions.OnClick in config || children.any { it.isClickable() }

/**
 * Hosts a desktop native WebView (WebView2 on Windows / WebKitGTK on Linux)
 * inside an AWT heavyweight Canvas HWND, reusing the same native window handle
 * path proven by MpvHostCanvas.
 */
@Composable
private fun NativeWebViewHost(
    view: WebView,
    modifier: Modifier = Modifier,
) {
    val window = remember { java.awt.Window.getWindows().firstNotNullOf { it as? ComposeWindow } }
    val menuBounds by produceState<Rectangle?>(null, window) {
        while (true) {
            value = window.menuBounds()
            delay(50)
        }
    }
    if (!LocalWebViewVisible.current) return
    SwingPanel(
        background = Color.Transparent,
        modifier = modifier.fillMaxSize(),
        factory = {
            WebPagePanel(window, WebPageCanvas(view))
        },
        update = { it.showThrough(menuBounds) },
    )
}

/** Lets menus of the app show through the page, whose native window is always above them. */
private class WebPagePanel(private val window: ComposeWindow, private val page: WebPageCanvas) : JPanel(null) {
    private val hole = JPanel()
    private val content get() = SwingUtilities.getDeepestComponentAt(window.contentPane, 0, 0)

    init {
        add(hole)
        add(page)
        // A click on the disabled page ends up here and closes the menu.
        addMouseListener(
            object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) = forward(e)
                override fun mouseReleased(e: MouseEvent) = forward(e)
            },
        )
    }

    override fun doLayout() {
        page.setBounds(0, 0, width, height)
    }

    fun showThrough(menu: Rectangle?) {
        hole.bounds = menu?.let { SwingUtilities.convertRectangle(window.contentPane, it, this) } ?: Rectangle()
        page.isEnabled = menu == null
        // Compose doesn't draw below the page otherwise.
        if (menu != null) (content.parent as SkiaLayer).clipComponents.clear()
        // In window coordinates, and a pixel wider because an empty shape means something else.
        parent?.setMixingCutoutShape(
            menu?.let {
                Area(SwingUtilities.convertRectangle(this, Rectangle(-1, 0, width + 1, height), window)).apply {
                    subtract(Area(SwingUtilities.convertRectangle(window.contentPane, it, window)))
                }
            },
        )
    }

    private fun forward(e: MouseEvent) {
        content.dispatchEvent(SwingUtilities.convertMouseEvent(this, e, content))
    }
}

private class WebPageCanvas(private val view: WebView) : java.awt.Canvas() {
    init {
        isFocusable = true
        addComponentListener(
            object : ComponentAdapter() {
                override fun componentResized(e: ComponentEvent) = dispatchSize()
                override fun componentShown(e: ComponentEvent) = dispatchSize()
            },
        )
    }

    override fun addNotify() {
        super.addNotify()
        val hwnd = DesktopNativeWindow.getWindowHandle(this)
        if (hwnd != 0L) {
            val (pxW, pxH) = currentPixelSize()
            view.attachNativeWindow(hwnd, pxW, pxH)
        }
    }

    override fun removeNotify() {
        view.detachNativeWindow()
        super.removeNotify()
    }

    private fun currentPixelSize(): Pair<Int, Int> {
        val tx = graphicsConfiguration?.defaultTransform
        val sx = tx?.scaleX ?: 1.0
        val sy = tx?.scaleY ?: 1.0
        return (width * sx).toInt().coerceAtLeast(1) to (height * sy).toInt().coerceAtLeast(1)
    }

    private fun dispatchSize() {
        if (!isDisplayable) return
        val (pxW, pxH) = currentPixelSize()
        view.resizeNativeWindow(pxW, pxH)
    }
}
