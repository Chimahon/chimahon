package eu.kanade.tachiyomi.ui.controller

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent

/**
 * Turns key events into [ControllerAction]s for one activity. Hat-axis D-pads need no handling
 * here: Android already sends unhandled hat motion as D-pad keys.
 *
 * @param situation the current top situation, or null to leave keys alone
 * @param inMenu whether a menu is open over the page, so that buttons without another use navigate in it
 * @param perform runs an action. If it returns false because the action does not apply right now,
 * the button falls back to the next action it is bound to.
 */
class ControllerInput(
    private val preferences: ControllerPreferences,
    private val host: Host = Host.READER,
    private val inMenu: () -> Boolean = { false },
    internal val situation: () -> Situation?,
    private val perform: (ControllerAction, Direction?) -> Boolean,
) {
    /** A button that is down, with the bindings from when it went down: its action may change the situation. */
    private class Held(val keyCode: Int, val downAt: Long, bound: List<BoundAction>) {
        private val own = bound.filter { keyCode in it.trigger.inputs }
        val taps = own.filter { it.trigger.type == TriggerType.PRESS || it.trigger.type == TriggerType.RELEASE }
        val hold = own.firstOrNull { it.trigger.type == TriggerType.HOLD }
        val waits = bound.pressWaitsForRelease() || taps.firstOrNull()?.trigger?.type == TriggerType.RELEASE

        /** Set once the button has done its job, so that the release does nothing more. */
        var spent = false
        var repeating: BoundAction? = null
        var firedAt = downAt
    }

    private val handler = Handler(Looper.getMainLooper())
    private val held = LinkedHashMap<Int, Held>()

    /** Buttons that are down, but that were left to others. */
    private val unused = HashSet<Int>()

    /** Returns true if the event was used. A button whose press was used also has its release used. */
    fun dispatch(event: KeyEvent): Boolean = when (event.action) {
        KeyEvent.ACTION_DOWN -> onDown(event.keyCode, event.eventTime, event.repeatCount)
        KeyEvent.ACTION_UP -> onUp(event.keyCode, event.eventTime, event.isCanceled)
        else -> false
    }

    private fun onDown(keyCode: Int, time: Long, repeatCount: Int = 0): Boolean {
        if (repeatCount == 0) {
            held.remove(keyCode)
            unused.remove(keyCode)
        }
        if (keyCode in unused) return false
        return press(keyCode, time).also { if (!it) unused.add(keyCode) }
    }

    private fun press(keyCode: Int, time: Long): Boolean {
        held[keyCode]?.let { key ->
            key.repeating?.takeIf { time - key.firedAt >= REPEAT_MS }?.let {
                key.firedAt = time
                run(it, keyCode)
            }
            return true
        }
        if (!preferences.enabled().get()) return false
        val situation = situation() ?: return false
        val bindings = preferences.bindings().get()
        val bound = bindings.resolve(situation, host) +
            if (inMenu()) bindings.resolve(Situation.APP, host) else emptyList()
        // Left alone, Android would turn unused buttons into "back" or "select".
        val isButton = keyCode in KeyEvent.KEYCODE_BUTTON_A..KeyEvent.KEYCODE_BUTTON_MODE
        if (!isButton && bound.none { keyCode in it.trigger.inputs }) return false
        val key = Held(keyCode, time, bound)
        held[keyCode] = key

        val combo = bound.firstOrNull { (_, trigger) ->
            trigger.type == TriggerType.COMBO && keyCode in trigger.inputs &&
                trigger.inputs.all {
                    held[it]?.let { other -> !other.spent && time - other.downAt <= COMBO_MS } == true
                }
        }
        if (combo != null) {
            combo.trigger.inputs.forEach { held.getValue(it).spent = true }
            perform(combo.action, null)
        } else if (key.waits) {
            key.hold?.takeIf { it.fireOn() == HoldFireOn.THRESHOLD }?.let { hold ->
                val fire = Runnable {
                    if (held[keyCode] === key && !key.spent) {
                        key.spent = true
                        run(hold, keyCode)
                    }
                }
                handler.postDelayed(fire, hold.holdMs())
            }
        } else {
            val used = key.taps.firstOrNull { run(it, keyCode) }
            if (used == null && !isButton) {
                held.remove(keyCode)
                return false
            }
            key.spent = true
            key.repeating = used?.takeIf { it.action.repeats }
        }
        return true
    }

    private fun onUp(keyCode: Int, time: Long, canceled: Boolean): Boolean {
        // Android keeps the first D-pad press after a touch to itself, and only sends its release.
        if (keyCode !in held && keyCode !in unused && !canceled) onDown(keyCode, time)
        unused.remove(keyCode)
        val key = held.remove(keyCode) ?: return false
        if (key.spent || canceled) return true
        val hold = key.hold
        if (hold != null && time - key.downAt >= hold.holdMs()) {
            run(hold, keyCode)
        } else {
            key.taps.firstOrNull { run(it, keyCode) }
        }
        return true
    }

    private fun run(bound: BoundAction, keyCode: Int): Boolean {
        val direction = if (bound.action.directional) {
            Direction.entries.getOrNull(bound.trigger.inputs.indexOf(keyCode))
        } else {
            null
        }
        return perform(bound.action, direction)
    }

    private fun BoundAction.holdMs() = (trigger.holdMs ?: preferences.holdMs().get()).toLong()

    private fun BoundAction.fireOn() = trigger.fireOn ?: preferences.holdFireOn().get()

    private companion object {
        const val COMBO_MS = 150L
        const val REPEAT_MS = 90L
    }
}
