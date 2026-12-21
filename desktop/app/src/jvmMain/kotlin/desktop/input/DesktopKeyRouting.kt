package desktop.input

import androidx.activity.compose.DesktopBackDispatcher
import androidx.compose.ui.input.key.Key
import java.awt.KeyboardFocusManager
import java.awt.KeyEventDispatcher
import java.awt.event.KeyEvent as AwtKeyEvent

/** Process-wide keyboard route for the active reader viewer. */
object DesktopReaderInput {
    @Volatile
    var keyHandler: ((Key) -> Boolean)? = null

    fun dispatch(key: Key): Boolean = keyHandler?.invoke(key) ?: false
}

/**
 * AWT-level key router: Compose key preview needs a focused node, so a
 * KeyEventDispatcher catches window keys first. Escape is offered to
 * [DesktopBackDispatcher] (modal/selection back handling), then everything
 * maps to the reader viewer when one is active.
 */
object DesktopKeyRouting {
    private var dispatcher: KeyEventDispatcher? = null

    fun install() {
        if (dispatcher != null) return
        val d = KeyEventDispatcher { event ->
            if (event !is AwtKeyEvent || event.id != AwtKeyEvent.KEY_PRESSED) {
                false
            } else {
                val key = mapKey(event.keyCode)
                if (key == null) {
                    false
                } else if (key == Key.Escape && DesktopBackDispatcher.dispatch()) {
                    true
                } else {
                    DesktopReaderInput.dispatch(key)
                }
            }
        }
        dispatcher = d
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(d)
    }

    fun uninstall() {
        val d = dispatcher ?: return
        dispatcher = null
        runCatching {
            KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(d)
        }
    }

    private fun mapKey(keyCode: Int): Key? = when (keyCode) {
        AwtKeyEvent.VK_LEFT -> Key.DirectionLeft
        AwtKeyEvent.VK_RIGHT -> Key.DirectionRight
        AwtKeyEvent.VK_UP -> Key.DirectionUp
        AwtKeyEvent.VK_DOWN -> Key.DirectionDown
        AwtKeyEvent.VK_PAGE_UP -> Key.PageUp
        AwtKeyEvent.VK_PAGE_DOWN -> Key.PageDown
        AwtKeyEvent.VK_SPACE -> Key.Spacebar
        AwtKeyEvent.VK_HOME -> Key.MoveHome
        AwtKeyEvent.VK_END -> Key.MoveEnd
        AwtKeyEvent.VK_ESCAPE -> Key.Escape
        AwtKeyEvent.VK_M -> Key.M
        AwtKeyEvent.VK_F -> Key.F
        AwtKeyEvent.VK_F11 -> Key.F11
        // PC has no volume keys: [ and ] turn pages like Android volume keys
        // (volume-down = previous, volume-up = next in both viewers).
        AwtKeyEvent.VK_OPEN_BRACKET -> Key.VolumeDown
        AwtKeyEvent.VK_CLOSE_BRACKET -> Key.VolumeUp
        else -> null
    }
}
