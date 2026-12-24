package eu.kanade.tachiyomi.ui.controller

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.core.os.postDelayed

/**
 * Turns key events into [ControllerAction]s for one activity. Hat-axis D-pads need no handling
 * here: Android already sends unhandled hat motion as D-pad keys.
 *
 * @param situation the current top situation, or null to leave keys alone
 * @param inMenu whether a menu is open over the page, so that buttons without another use navigate in it
 * @param perform runs an action with its direction and the original key code if it can still fall through.
 * If it returns false because the action does not apply right now,
 * the button falls back to the next action it is bound to.
 */
class ControllerInput(
    private val preferences: ControllerPreferences,
    private val host: Host = Host.READER,
    private val inMenu: () -> Boolean = { false },
    internal val situation: () -> Situation?,
    private val perform: (action: ControllerAction, direction: Direction?, passThroughKeyCode: Int?) -> Boolean,
) {
    /** A button that is down, with the bindings from when it went down: its action may change the situation. */
    private class Held(val keyCode: Int, val downAt: Long, val situation: Situation, bound: List<BoundAction>) {
        private val own = bound.filter { keyCode in it.trigger.inputs }
        val taps = own.filter { it.trigger.type == TriggerType.PRESS || it.trigger.type == TriggerType.RELEASE }
        val hold = own.firstOrNull { it.trigger.type == TriggerType.HOLD }

        /** With a hold or combo too, a press has to wait for the release to know it was only a tap. */
        val waits = hold != null || own.any { it.trigger.type == TriggerType.COMBO } ||
            taps.firstOrNull()?.trigger?.type == TriggerType.RELEASE

        /** Set once the button has done its job, so that the release does nothing more. */
        var spent = false
        var repeating: BoundAction? = null
        var firedAt = downAt
    }

    private val handler = Handler(Looper.getMainLooper())

    /** The buttons that are down, or null for the ones that are left to others. */
    private val held = HashMap<Int, Held?>()

    /** Returns true if the event was used. */
    fun dispatch(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val time = event.eventTime
        val isUp = event.action == KeyEvent.ACTION_UP
        // Without its press, a button was pressed in another window, unless Android kept the press.
        val missed = keyCode in keptAfterTouch && keyCode !in held && !event.isCanceled
        if (missed || (!isUp && event.repeatCount == 0)) held[keyCode] = press(keyCode, time)
        val key = (if (isUp) held.remove(keyCode) else held[keyCode]) ?: return false
        if (isUp) return key.spent || event.isCanceled || release(key, time)
        repeat(key, time)
        return true
    }

    /** Returns null to leave the button to others. */
    private fun press(keyCode: Int, time: Long): Held? {
        if (!preferences.enabled().get()) return null
        val situation = situation() ?: return null
        val bindings = preferences.bindings().get()
        val bound = bindings.resolve(situation, host) +
            if (inMenu()) bindings.resolve(Situation.APP, host) else emptyList()
        // Left alone, Android would turn unused buttons into "back" or "select".
        val isButton = KeyEvent.isGamepadButton(keyCode)
        if (!isButton && bound.none { keyCode in it.trigger.inputs }) return null

        val key = Held(keyCode, time, situation, bound)
        val combo = bound.firstOrNull { (_, trigger) ->
            trigger.type == TriggerType.COMBO && keyCode in trigger.inputs &&
                (trigger.inputs - keyCode).all { input ->
                    held[input]?.let { !it.spent && time - it.downAt <= COMBO_MS } == true
                }
        }
        if (combo != null) {
            combo.trigger.inputs.forEach { held[it]?.spent = true }
            key.spent = true
            perform(combo.action, null, null)
        } else if (key.waits) {
            key.hold?.takeIf { it.fireOn() == HoldFireOn.THRESHOLD }?.let { hold ->
                handler.postDelayed(hold.holdMs()) {
                    if (held[keyCode] === key && !key.spent) {
                        key.spent = true
                        run(hold, key)
                    }
                }
            }
        } else {
            val used = key.taps.firstOrNull { run(it, key) }
            if (used == null && !isButton) return null
            key.spent = true
            key.repeating = used?.takeIf { it.action.repeats }
        }
        return key
    }

    private fun repeat(key: Held, time: Long) {
        if (time - key.firedAt < REPEAT_MS || situation() != key.situation) return
        key.firedAt = time
        key.repeating?.let { run(it, key) }
    }

    private fun release(key: Held, time: Long): Boolean {
        val hold = key.hold?.takeIf { time - key.downAt >= it.holdMs() }
        val used = if (hold != null) run(hold, key) else key.taps.any { run(it, key) }
        return used || KeyEvent.isGamepadButton(key.keyCode)
    }

    private fun run(bound: BoundAction, key: Held): Boolean {
        val (action, trigger) = bound
        val input = trigger.inputs.indexOf(key.keyCode)
        val direction = if (action.directional) Direction.entries.getOrNull(input) else null
        // Holds can fire on a timer, outside dispatch of the original event.
        val consumed = trigger.type == TriggerType.HOLD || KeyEvent.isGamepadButton(key.keyCode)
        return perform(action, direction, if (consumed) null else key.keyCode)
    }

    private fun BoundAction.holdMs() = (trigger.holdMs ?: preferences.holdMs().get()).toLong()

    private fun BoundAction.fireOn() = trigger.fireOn ?: preferences.holdFireOn().get()
}

private const val COMBO_MS = 150L
private const val REPEAT_MS = 90L

/** Android keeps the first press of these after a touch to itself. */
private val keptAfterTouch = listOf(
    KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER,
    KeyEvent.KEYCODE_TAB..KeyEvent.KEYCODE_SPACE,
    KeyEvent.KEYCODE_ENTER..KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_PAGE_UP..KeyEvent.KEYCODE_PAGE_DOWN,
    KeyEvent.KEYCODE_MOVE_HOME..KeyEvent.KEYCODE_MOVE_END,
).flatten()
