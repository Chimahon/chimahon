package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** What a key press means in the current situation; see [ControllerBindings.resolve]. */
sealed interface KeyResolution {
    /**
     * Fire [slot]. When its action does not apply right now, the key falls through to the app's
     * default handling only if [fallThroughOnDecline], otherwise it is swallowed.
     */
    data class Fire(val slot: BindingSlot, val fallThroughOnDecline: Boolean) : KeyResolution

    /** Bound only in a situation that is blocked right now: consume it and do nothing. */
    data object Swallow : KeyResolution

    /** Not bound anywhere relevant: default key handling. */
    data object Ignore : KeyResolution
}

/**
 * Resolves [keyCode] for the situations [active] (most specific first) while [blocked] ones are
 * hidden behind them (e.g. the reader's own bindings while a dictionary popup is open).
 *
 * The first active situation binding the key owns it: its action fires, and if that action does
 * not apply right now the key is not handed to another situation. Only a screen situation (the
 * reader, player or app itself) lets a declined key reach the default handling, so unbound
 * keys and "nothing to do" keep their normal meaning there (e.g. D-pad page turns without text).
 */
fun ControllerBindings.resolve(
    keyCode: Int,
    active: List<ControllerContext>,
    blocked: List<ControllerContext> = emptyList(),
): KeyResolution {
    for (context in active) {
        val action = actionFor(context, keyCode) ?: continue
        return KeyResolution.Fire(BindingSlot(context, action), fallThroughOnDecline = context in ControllerContext.screens)
    }
    return if (blocked.any { actionFor(it, keyCode) != null }) KeyResolution.Swallow else KeyResolution.Ignore
}

/**
 * Translates raw [KeyEvent]s into [ControllerAction]s using the user's bindings.
 *
 * Actions fire on key down (and on auto-repeat for [ControllerAction.repeatable] actions). Once a
 * key down is consumed, the matching key up is swallowed too, so existing key-up based handlers
 * (pager page turns, novel pagination, mpv) never see half of a key press.
 *
 * Gamepad hats need no special handling: Android synthesizes D-pad key events from unhandled
 * hat/joystick motion events, which then arrive here as ordinary D-pad keys.
 */
class ControllerKeyDispatcher(
    private val preferences: ControllerPreferences = Injekt.get(),
) {
    /** Consumed keys, with the binding that fired (null when swallowed) so repeats repeat it. */
    private val consumedKeys = mutableMapOf<Int, BindingSlot?>()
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
     * @param contexts the active situations, most specific first.
     * @param blocked situations hidden behind the active ones; their keys are swallowed.
     * @param handler performs the action and returns whether it applied in the current state.
     * @return true when the event was consumed.
     */
    fun dispatch(
        event: KeyEvent,
        contexts: List<ControllerContext>,
        blocked: List<ControllerContext> = emptyList(),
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
                    if (code !in consumedKeys) return false
                    val slot = consumedKeys[code]
                    if (slot != null && slot.action.repeatable) handler(slot.action, slot.context)
                    return true
                }
                consumedKeys -= code
                when (val resolution = bindings().resolve(code, contexts, blocked)) {
                    KeyResolution.Ignore -> false
                    KeyResolution.Swallow -> {
                        consumedKeys[code] = null
                        true
                    }
                    is KeyResolution.Fire -> {
                        val applied = handler(resolution.slot.action, resolution.slot.context)
                        if (applied || !resolution.fallThroughOnDecline) {
                            consumedKeys[code] = resolution.slot
                            true
                        } else {
                            false
                        }
                    }
                }
            }
            KeyEvent.ACTION_UP -> {
                val consumed = code in consumedKeys
                consumedKeys -= code
                consumed
            }
            else -> code in consumedKeys
        }
    }

    /** Forget pending key-ups, e.g. when the window loses focus mid-press. */
    fun reset() {
        consumedKeys.clear()
    }
}
