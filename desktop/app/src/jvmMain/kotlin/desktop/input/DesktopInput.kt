package desktop.input

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.tooling.ComposeToolingApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.io.Closeable
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

/**
 * True when the user's most recent navigation input was keyboard-driven (Tab, Arrows, PageUp/Down,
 * Home/End) rather than a mouse press. Used to emulate CSS `:focus-visible` on Desktop/Skiko so
 * mouse clicks never leave noisy focus rings.
 */
val LocalKeyboardNavigationActive = compositionLocalOf { false }

/**
 * Wraps the theme's [IndicationNodeFactory] (e.g. Material3 ripple) so every `clickable`,
 * `selectable`, `toggleable`, `Button`, `Card`, and `ListItem` across the app automatically
 * displays a crisp focus ring when focused via keyboard navigation.
 */
class DesktopFocusIndication(
    private val delegate: IndicationNodeFactory,
    private val focusRingColor: Color,
    private val isKeyboardNavActive: () -> Boolean,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        DesktopFocusIndicationNode(
            delegateNode = delegate.create(interactionSource),
            interactionSource = interactionSource,
            focusRingColor = focusRingColor,
            isKeyboardNavActive = isKeyboardNavActive,
        )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DesktopFocusIndication) return false
        return delegate == other.delegate &&
            focusRingColor == other.focusRingColor &&
            isKeyboardNavActive === other.isKeyboardNavActive
    }

    override fun hashCode(): Int {
        var result = delegate.hashCode()
        result = 31 * result + focusRingColor.hashCode()
        result = 31 * result + System.identityHashCode(isKeyboardNavActive)
        return result
    }
}

private class DesktopFocusIndicationNode(
    delegateNode: DelegatableNode,
    private val interactionSource: InteractionSource,
    private val focusRingColor: Color,
    private val isKeyboardNavActive: () -> Boolean,
) : DelegatingNode(), DrawModifierNode {
    private var isFocused = false

    init {
        delegate(delegateNode)
    }

    override fun onAttach() {
        coroutineScope.launch {
            var focusCount = 0
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> focusCount++
                    is FocusInteraction.Unfocus -> focusCount = (focusCount - 1).coerceAtLeast(0)
                }
                val nowFocused = focusCount > 0
                if (isFocused != nowFocused) {
                    isFocused = nowFocused
                    invalidateDraw()
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (isFocused && isKeyboardNavActive()) {
            val strokePx = 2.dp.toPx()
            val inset = strokePx / 2f
            val radius = 8.dp.toPx().coerceAtMost(minOf(size.width, size.height) / 4f)
            drawRoundRect(
                color = focusRingColor.copy(alpha = 0.85f),
                topLeft = Offset(inset, inset),
                size = Size(
                    width = (size.width - strokePx).coerceAtLeast(0f),
                    height = (size.height - strokePx).coerceAtLeast(0f),
                ),
                cornerRadius = CornerRadius(radius, radius),
                style = Stroke(width = strokePx),
            )
        }
    }
}

/**
 * Root desktop input modifier:
 * - Tracks keyboard vs. pointer modality for `:focus-visible` focus rings.
 * - Handles unconsumed arrow/Tab keys when no node is focused yet so keyboard navigation works
 *   immediately on freshly opened screens without needing an initial mouse click.
 */
fun Modifier.desktopRootInput(
    keyboardNavActive: MutableState<Boolean>,
    focusManager: FocusManager,
): Modifier = this
    .pointerInput(keyboardNavActive) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press && keyboardNavActive.value) {
                    keyboardNavActive.value = false
                }
            }
        }
    }
    .onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && isNavigationKey(event.key)) {
            if (!keyboardNavActive.value) {
                keyboardNavActive.value = true
            }
        }
        false
    }
    .onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
        when (event.key) {
            Key.DirectionDown, Key.DirectionRight, Key.Tab -> {
                keyboardNavActive.value = true
                focusManager.moveFocus(FocusDirection.Next)
            }
            Key.DirectionUp, Key.DirectionLeft -> {
                keyboardNavActive.value = true
                focusManager.moveFocus(FocusDirection.Previous)
            }
            else -> false
        }
    }

private fun isNavigationKey(key: Key): Boolean = when (key) {
    Key.Tab,
    Key.DirectionUp,
    Key.DirectionDown,
    Key.DirectionLeft,
    Key.DirectionRight,
    Key.PageUp,
    Key.PageDown,
    Key.MoveHome,
    Key.MoveEnd,
    -> true
    else -> false
}

/**
 * Translates unmodified vertical mouse-wheel events into Shift+Wheel (horizontal scroll) when the
 * pointer is over a Compose horizontal scrollable that can still scroll in the wheel direction.
 *
 * Uses only public AWT [EventQueue] and [ComposeWindow.semanticsOwners] APIs (zero classpath
 * shadowing, zero reflection). When the hovered horizontal container hits its start/end edge or a
 * deeper vertical scrollable sits under the pointer, the original event passes through untouched so
 * parent vertical lists scroll naturally.
 */
object DesktopHorizontalWheelBridge {
    private val windows = CopyOnWriteArraySet<ComposeWindow>()
    private val queueInstalled = AtomicBoolean(false)

    fun install(window: ComposeWindow): Closeable {
        windows.add(window)
        if (queueInstalled.compareAndSet(false, true)) {
            Toolkit.getDefaultToolkit().systemEventQueue.push(HorizontalWheelEventQueue())
        }
        return Closeable { windows.remove(window) }
    }

    private class HorizontalWheelEventQueue : EventQueue() {
        override fun dispatchEvent(event: AWTEvent) {
            if (event is MouseWheelEvent &&
                event.id == MouseEvent.MOUSE_WHEEL &&
                event.preciseWheelRotation != 0.0 &&
                !event.isShiftDown &&
                !event.isControlDown &&
                !event.isAltDown &&
                !event.isMetaDown &&
                !event.isAltGraphDown
            ) {
                val comp = event.component
                val win = (comp as? ComposeWindow)
                    ?: (comp?.let { SwingUtilities.getWindowAncestor(it) } as? ComposeWindow)
                if (comp != null && win != null && win in windows &&
                    shouldRemapToHorizontal(win, comp, event)
                ) {
                    val shifted = MouseWheelEvent(
                        comp,
                        event.id,
                        event.`when`,
                        event.modifiersEx or InputEvent.SHIFT_DOWN_MASK,
                        event.x,
                        event.y,
                        event.xOnScreen,
                        event.yOnScreen,
                        event.clickCount,
                        event.isPopupTrigger,
                        event.scrollType,
                        event.scrollAmount,
                        event.wheelRotation,
                        event.preciseWheelRotation,
                    )
                    super.dispatchEvent(shifted)
                    return
                }
            }
            super.dispatchEvent(event)
        }
    }

    @OptIn(ComposeToolingApi::class)
    private fun shouldRemapToHorizontal(
        window: ComposeWindow,
        comp: java.awt.Component,
        event: MouseWheelEvent,
    ): Boolean = runCatching {
        val contentPane = window.contentPane ?: return false
        val pt = SwingUtilities.convertPoint(comp, event.x, event.y, contentPane)
        val tx = window.graphicsConfiguration?.defaultTransform
        val px = pt.x * (tx?.scaleX ?: 1.0).toFloat()
        val py = pt.y * (tx?.scaleY ?: 1.0).toFloat()

        // Inspect topmost semantics layer (popups/sheets/dialogs) before the main window.
        val owners = window.semanticsOwners.toList().asReversed()
        for (owner in owners) {
            val hit = findDeepestScrollable(owner.unmergedRootSemanticsNode, px, py)
            if (hit != null) {
                val horiz = hit.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)
                val vert = hit.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                if (horiz == null || vert != null) return false
                val current = horiz.value()
                val max = horiz.maxValue()
                if (max <= 0f) return false
                val forward = if (horiz.reverseScrolling) {
                    event.preciseWheelRotation < 0.0
                } else {
                    event.preciseWheelRotation > 0.0
                }
                return if (forward) current < max - 0.5f else current > 0.5f
            }
        }
        false
    }.getOrDefault(false)

    private fun findDeepestScrollable(root: SemanticsNode, px: Float, py: Float): SemanticsNode? {
        var bestNode: SemanticsNode? = null
        var bestDepth = -1

        fun visit(node: SemanticsNode, depth: Int) {
            val bounds = node.boundsInRoot
            if (px < bounds.left || px > bounds.right || py < bounds.top || py > bounds.bottom) {
                return
            }
            val cfg = node.config
            val hasScroll = cfg.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null ||
                cfg.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null
            if (hasScroll && depth >= bestDepth) {
                bestNode = node
                bestDepth = depth
            }
            for (child in node.children) {
                visit(child, depth + 1)
            }
        }

        visit(root, 0)
        return bestNode
    }
}
