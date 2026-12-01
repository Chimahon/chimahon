package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Translates raw [KeyEvent]s into [ControllerAction]s using the user's bindings.
 *
 * Actions fire on key down (and on auto-repeat for [ControllerAction.repeatable] actions). When the
 * handler accepts a key down, the matching key up is swallowed too, so existing key-up based
 * handlers (pager page turns, novel pagination, mpv) never see half of a key press. When the
 * handler declines (e.g. no OCR text on the page), both halves fall through untouched.
 *
 * Gamepad hats need no special handling: Android synthesizes D-pad key events from unhandled
 * hat/joystick motion events, which then arrive here as ordinary D-pad keys.
 */
class ControllerKeyDispatcher(
    private val preferences: ControllerPreferences = Injekt.get(),
) {
    private val consumedKeys = mutableSetOf<Int>()
    private var cachedRaw: String? = null
    private var cachedBindings: ControllerBindings = ControllerBindings.DEFAULT

    val isEnabled: Boolean get() = preferences.enabled().get()

    private fun bindings(): ControllerBindings {
        val raw = preferences.bindings().get()
        if (raw != cachedRaw) {
            cachedRaw = raw
            cachedBindings = ControllerBindings.parse(raw)
        }
        return cachedBindings
    }

    /** The action bound to [event]'s key, ignoring the enabled switch and modifiers. */
    fun actionFor(event: KeyEvent): ControllerAction? = bindings().actionFor(event.keyCode)

    /**
     * @param handler performs the action and returns whether it applied in the current state.
     * @return true when the event was consumed.
     */
    fun dispatch(event: KeyEvent, handler: (ControllerAction) -> Boolean): Boolean {
        if (!isEnabled) {
            consumedKeys.clear()
            return false
        }
        val code = event.keyCode
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                // Ctrl/Alt/Meta combinations keep their existing meaning (e.g. Ctrl+Right = next chapter).
                if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return false
                val action = bindings().actionFor(code) ?: return false
                if (event.repeatCount > 0) {
                    if (code !in consumedKeys) return false
                    if (action.repeatable) handler(action)
                    return true
                }
                val handled = handler(action)
                if (handled) consumedKeys += code else consumedKeys -= code
                handled
            }
            KeyEvent.ACTION_UP -> consumedKeys.remove(code)
            else -> code in consumedKeys
        }
    }

    /** Forget pending key-ups, e.g. when the window loses focus mid-press. */
    fun reset() {
        consumedKeys.clear()
    }
}
