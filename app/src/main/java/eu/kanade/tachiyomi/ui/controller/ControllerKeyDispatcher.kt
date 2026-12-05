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

    /** Not bound in the current situation, but in another one of this screen: do nothing. */
    data object Swallow : KeyResolution

    /** Not bound anywhere relevant: default key handling. */
    data object Ignore : KeyResolution
}

/**
 * Resolves [keyCode] in the one current [situation]: only its bindings fire, never those of the
 * [others] (the other situations of the same screen, e.g. the novel reader under a popup).
 *
 * A key the situation does not bind, but one of the [others] does, is swallowed so it cannot
 * reach the default handling behind an overlay (e.g. a page turn behind the popup). Only a screen
 * situation (the reader, player or app itself) lets a declined or unbound key reach the default
 * handling, so "nothing to do" keeps its normal meaning there (e.g. D-pad page turns without text).
 */
fun ControllerBindings.resolve(
    keyCode: Int,
    situation: ControllerContext,
    others: List<ControllerContext> = emptyList(),
): KeyResolution {
    val screen = situation in ControllerContext.screens
    actionFor(situation, keyCode)?.let { return KeyResolution.Fire(BindingSlot(situation, it), fallThroughOnDecline = screen) }
    val boundElsewhere = others.any { actionFor(it, keyCode) != null }
    return if (boundElsewhere && !screen) KeyResolution.Swallow else KeyResolution.Ignore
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
     * @param situation the current situation; only its bindings fire.
     * @param others the screen's other situations; their keys are swallowed under an overlay.
     * @param handler performs the action and returns whether it applied in the current state.
     * @return true when the event was consumed.
     */
    fun dispatch(
        event: KeyEvent,
        situation: ControllerContext,
        others: List<ControllerContext> = emptyList(),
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
                    consumedKeys[code]?.takeIf { it.action.repeatable }?.let { handler(it.action, it.context) }
                    return true
                }
                consumedKeys -= code
                when (val resolution = bindings().resolve(code, situation, others)) {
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
