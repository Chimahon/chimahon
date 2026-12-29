package desktop.input

import androidx.compose.runtime.tooling.ComposeToolingApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.KeyEvent as AwtKeyEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

/**
 * Root desktop input modifier: handles unconsumed arrow/Tab keys when no node is
 * focused yet so keyboard navigation works immediately on freshly opened screens.
 */
fun Modifier.desktopRootInput(
    focusManager: FocusManager,
): Modifier = this
    .onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
        when (event.key) {
            Key.DirectionDown, Key.DirectionRight, Key.Tab -> {
                focusManager.moveFocus(FocusDirection.Next)
            }
            Key.DirectionUp, Key.DirectionLeft -> {
                focusManager.moveFocus(FocusDirection.Previous)
            }
            else -> false
        }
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
    private val backHandlers = ConcurrentHashMap<ComposeWindow, () -> Boolean>()
    private val forwardHandlers = ConcurrentHashMap<ComposeWindow, () -> Boolean>()
    private val queueInstalled = AtomicBoolean(false)

    fun install(window: ComposeWindow): Closeable {
        windows.add(window)
        if (queueInstalled.compareAndSet(false, true)) {
            Toolkit.getDefaultToolkit().systemEventQueue.push(HorizontalWheelEventQueue())
        }
        return Closeable {
            windows.remove(window)
            backHandlers.remove(window)
            forwardHandlers.remove(window)
        }
    }

    fun setBackHandler(window: ComposeWindow, handler: (() -> Boolean)?) {
        if (handler == null) {
            backHandlers.remove(window)
        } else {
            backHandlers[window] = handler
        }
    }

    fun setForwardHandler(window: ComposeWindow, handler: (() -> Boolean)?) {
        if (handler == null) {
            forwardHandlers.remove(window)
        } else {
            forwardHandlers[window] = handler
        }
    }

    private class HorizontalWheelEventQueue : EventQueue() {
        override fun dispatchEvent(event: AWTEvent) {
            if (event is MouseEvent && event !is MouseWheelEvent && (event.button == 4 || event.button == 5)) {
                val comp = event.component
                val win = (comp as? ComposeWindow)
                    ?: (comp?.let { SwingUtilities.getWindowAncestor(it) } as? ComposeWindow)
                if (win != null && win in windows) {
                    if (event.id == MouseEvent.MOUSE_PRESSED) {
                        if (event.button == 4) {
                            handleMouseBack(win, comp, event.`when`)
                        } else {
                            forwardHandlers[win]?.invoke()
                        }
                    }
                    // Consume press/release/click for XBUTTON1/XBUTTON2 so they never leak into content.
                    return
                }
            }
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

        private fun handleMouseBack(win: ComposeWindow, clickedComp: java.awt.Component?, timestamp: Long) {
            val target = win.focusOwner ?: clickedComp ?: findFocusableLeaf(win) ?: win
            val pressed = AwtKeyEvent(
                target,
                AwtKeyEvent.KEY_PRESSED,
                timestamp,
                0,
                AwtKeyEvent.VK_ESCAPE,
                AwtKeyEvent.CHAR_UNDEFINED,
            )
            val released = AwtKeyEvent(
                target,
                AwtKeyEvent.KEY_RELEASED,
                timestamp,
                0,
                AwtKeyEvent.VK_ESCAPE,
                AwtKeyEvent.CHAR_UNDEFINED,
            )
            val kfm = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
            kfm.dispatchKeyEvent(pressed)
            if (pressed.isConsumed) {
                kfm.dispatchKeyEvent(released)
                return
            }
            // Fallback: directly invoke the registered window back handler (e.g. Voyager navigator.pop()).
            backHandlers[win]?.invoke()
        }

        private fun findFocusableLeaf(root: java.awt.Container): java.awt.Component? {
            for (c in root.components) {
                if (c.javaClass.name.contains("SkiaLayer")) return c
                if (c is java.awt.Container) {
                    findFocusableLeaf(c)?.let { return it }
                }
            }
            return null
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
