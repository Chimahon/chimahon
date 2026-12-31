package desktop.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.tooling.ComposeToolingApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import java.awt.AWTEvent
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

private const val HOVER_DELAY_MS = 500L

private class Tooltip(val text: String, val anchor: Rect, val videoBelow: Boolean)

/** Shows the content description of the icon button below the mouse, in dialogs too. */
@Composable
fun HoverTooltips(window: ComposeWindow) {
    val mouse = remember { MutableStateFlow<Offset?>(null) }
    var tooltip by remember { mutableStateOf<Tooltip?>(null) }

    DisposableEffect(window) {
        val listener = AWTEventListener { event ->
            if (event !is MouseEvent || SwingUtilities.getWindowAncestor(event.component) != window) {
                return@AWTEventListener
            }
            mouse.value = if (event.id == MouseEvent.MOUSE_MOVED) {
                val point = SwingUtilities.convertPoint(event.component, event.point, window.contentPane)
                Offset(point.x * window.scale, point.y * window.scale)
            } else {
                null
            }
        }
        Toolkit.getDefaultToolkit().addAWTEventListener(
            listener,
            AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK or AWTEvent.MOUSE_WHEEL_EVENT_MASK,
        )
        onDispose { Toolkit.getDefaultToolkit().removeAWTEventListener(listener) }
    }

    LaunchedEffect(window) {
        mouse.collectLatest { position ->
            if (position != null && tooltip?.anchor?.contains(position) == true) return@collectLatest
            tooltip = null
            if (position == null) return@collectLatest
            delay(HOVER_DELAY_MS)
            tooltip = window.tooltipAt(position)
        }
    }

    tooltip?.let {
        Popup(popupPositionProvider = remember(it) { TooltipPosition(it) }) {
            Surface(
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shape = MaterialTheme.shapes.extraSmall,
            ) {
                Text(
                    text = it.text,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@OptIn(ComposeToolingApi::class)
private fun ComposeWindow.tooltipAt(position: Offset): Tooltip? {
    val node = semanticsOwners.reversed().firstNotNullOfOrNull { it.rootSemanticsNode.clickableAt(position) }
        ?: return null
    // Nodes with a text show their name already.
    if (SemanticsProperties.Text in node.config) return null
    // TooltipBox, a parent with only a long click, has its own tooltip.
    val parent = node.parent?.config
    if (parent != null && SemanticsActions.OnLongClick in parent && SemanticsActions.OnClick !in parent) return null
    val text = node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull { it.isNotBlank() }
    val anchor = node.boundsInWindow
    // The video is a component of its own, which covers what Compose draws below it.
    val videoBelow = componentAt(anchor.bottomCenter.copy(y = anchor.bottom + anchor.height / 2)) != componentAt(position)
    return text?.let { Tooltip(it, anchor, videoBelow) }
}

private val ComposeWindow.scale get() = graphicsConfiguration.defaultTransform.scaleX.toFloat()

private fun ComposeWindow.componentAt(position: Offset) = SwingUtilities.getDeepestComponentAt(
    contentPane,
    (position.x / scale).roundToInt(),
    (position.y / scale).roundToInt(),
)

private fun SemanticsNode.clickableAt(position: Offset): SemanticsNode? =
    children.asReversed().firstNotNullOfOrNull { it.clickableAt(position) }
        ?: takeIf { SemanticsActions.OnClick in config && position in boundsInWindow }

private class TooltipPosition(private val tooltip: Tooltip) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val anchor = tooltip.anchor
        val (width, height) = popupContentSize
        val centered = (anchor.center.x - width / 2f).coerceIn(0f, (windowSize.width - width).coerceAtLeast(0).toFloat())
        val offset = when {
            anchor.top >= height -> Offset(centered, anchor.top - height)
            !tooltip.videoBelow -> Offset(centered, anchor.bottom)
            anchor.left >= width -> Offset(anchor.left - width, anchor.center.y - height / 2f)
            else -> Offset(anchor.right, anchor.center.y - height / 2f)
        }
        return offset.round()
    }
}
