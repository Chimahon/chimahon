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
    /** Keys whose down was consumed, with the binding that fired so repeats re-fire the same one. */
    private val consumedKeys = mutableMapOf<Int, BindingSlot>()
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

    /**
     * @param contexts the active contexts, most specific first. The key goes to the first context
     * binding it whose handler accepts; declined keys continue to the next context, then fall through.
     * @param handler performs the action and returns whether it applied in the current state.
     * @return true when the event was consumed.
     */
    fun dispatch(
        event: KeyEvent,
        contexts: List<ControllerContext>,
        handler: (ControllerAction, ControllerContext) -> Boolean,
    ): Boolean {
        if (!isEnabled) {
            consumedKeys.clear()
            return false
        }
        val code = event.keyCode
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                // Ctrl/Alt/Meta combinations keep their existing meaning (e.g. Ctrl+Right = next chapter).
                if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return false
                if (event.repeatCount > 0) {
                    val slot = consumedKeys[code] ?: return false
                    if (slot.action.repeatable) handler(slot.action, slot.context)
                    return true
                }
                consumedKeys -= code
                val bindings = bindings()
                for (context in contexts) {
                    val action = bindings.actionFor(context, code) ?: continue
                    if (handler(action, context)) {
                        consumedKeys[code] = BindingSlot(context, action)
                        return true
                    }
                }
                false
            }
            KeyEvent.ACTION_UP -> consumedKeys.remove(code) != null
            else -> code in consumedKeys
        }
    }

    /** Forget pending key-ups, e.g. when the window loses focus mid-press. */
    fun reset() {
        consumedKeys.clear()
    }
}
