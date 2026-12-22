package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import kotlinx.serialization.Serializable

enum class Direction { UP, DOWN, LEFT, RIGHT }

/** Input contexts. An action a situation does not mention is inherited from [parent]. */
enum class Situation(val parent: Situation?) {
    APP(null),
    READER(APP),
    LOOKUP_CURSOR(READER),
    DICTIONARY_POPUP(LOOKUP_CURSOR),
    DEFINITION_CURSOR(DICTIONARY_POPUP),
    DEFINITION_SELECTION(DEFINITION_CURSOR),
    PLAYER(APP),
    PLAYER_LOOKUP_CURSOR(PLAYER),
    ;

    /** This situation and its ancestors, nearest first. The popup is shared, so its ancestry follows the host. */
    fun chain(inPlayer: Boolean): List<Situation> = generateSequence(this) { it.parent }
        .map {
            when {
                inPlayer && it == LOOKUP_CURSOR -> PLAYER_LOOKUP_CURSOR
                inPlayer && it == READER -> PLAYER
                else -> it
            }
        }
        .toList()
}

/**
 * [directional] actions take four inputs, in [Direction] order. [repeats] actions fire again
 * while their button stays down.
 */
enum class ControllerAction(val directional: Boolean = false, val repeats: Boolean = false) {
    NAV_BACK,
    NAV_ACTIVATE,
    TAB_PREV,
    TAB_NEXT,
    CURSOR_SHOW_OR_PAGE_TURN(directional = true),
    CURSOR_SHOW,
    PAGE_PREV,
    PAGE_NEXT,
    CHAPTER_PREV,
    CHAPTER_NEXT,
    READER_MENU_TOGGLE,
    CURSOR_MOVE(directional = true, repeats = true),
    WORD_PREV(repeats = true),
    WORD_NEXT(repeats = true),
    PAGE_PREV_FOLLOW,
    PAGE_NEXT_FOLLOW,
    LOOKUP_TOGGLE,
    CURSOR_HIDE,
    CURSOR_MOVE_AND_RELOOKUP(directional = true, repeats = true),
    POPUP_SCROLL_UP(repeats = true),
    POPUP_SCROLL_DOWN(repeats = true),
    ENTRY_PREV,
    ENTRY_NEXT,
    DEFINITION_NEXT,
    DEFINITION_PREV,
    POPUP_BACK_OR_CLOSE,
    POPUP_CLOSE,
    ANKI_ADD,
    DEF_CURSOR_ENTER,
    DEF_CURSOR_MOVE(directional = true, repeats = true),
    DEF_WORD_PREV(repeats = true),
    DEF_WORD_NEXT(repeats = true),
    DEF_LOOKUP_RECURSIVE,
    DEF_CURSOR_EXIT,
    DEF_SELECTION_TOGGLE,
    DEF_SELECTION_EXTEND(directional = true, repeats = true),
    DEF_SELECTION_CONFIRM_ANKI,
    DEF_SELECTION_CANCEL,
    PLAYER_PLAY_PAUSE,
    SUBTITLE_PREV,
    SUBTITLE_NEXT,
    SUBTITLE_REPLAY,
    SEEK_BACKWARD(repeats = true),
    SEEK_FORWARD(repeats = true),
    PLAYER_CURSOR_SHOW,
    SUBTITLE_PREV_FOLLOW,
    SUBTITLE_NEXT_FOLLOW,
    PLAYER_CLOSE_AND_RESUME,
}

enum class TriggerType { PRESS, RELEASE, HOLD, COMBO }

enum class HoldFireOn { THRESHOLD, RELEASE }

/** Any one of [inputs] (key codes) fires the trigger, except for a combo, which needs all of them. */
@Serializable
data class Trigger(
    val inputs: List<Int>,
    val type: TriggerType = TriggerType.PRESS,
    val holdMs: Int? = null,
    val fireOn: HoldFireOn? = null,
)

/** A trigger overrides the parent, null disables the action, and a missing action is inherited. */
typealias SituationBindings = Map<ControllerAction, Trigger?>

typealias ControllerBindings = Map<Situation, SituationBindings>

data class BoundAction(val action: ControllerAction, val trigger: Trigger)

/** Every active binding along [chain], nearest first, so a child's button hides its parent's. */
fun ControllerBindings.resolve(chain: List<Situation>): List<BoundAction> {
    val seen = HashSet<ControllerAction>()
    return chain.flatMap { situation ->
        of(situation)
            .filterKeys(seen::add)
            .mapNotNull { (action, trigger) -> trigger?.let { BoundAction(action, it) } }
    }
}

/** With a hold or combo around, a press has to wait for the release to know it was only a tap. */
fun List<BoundAction>.pressWaitsForRelease(): Boolean =
    any { it.trigger.type == TriggerType.HOLD || it.trigger.type == TriggerType.COMBO }

fun ControllerBindings.of(situation: Situation): SituationBindings =
    this[situation] ?: DefaultBindings.getValue(situation)

/** Only keeps what differs from the defaults. */
fun ControllerBindings.with(situation: Situation, bindings: SituationBindings): ControllerBindings =
    if (bindings == DefaultBindings[situation]) this - situation else this + (situation to bindings)

/** Nearest first. The popup has parents in the readers and in the player. */
private val Situation.ancestry get() = (chain(inPlayer = false) + chain(inPlayer = true)).distinct()

/** The trigger [action] has if [situation] does not mention it. */
fun ControllerBindings.inherited(situation: Situation, action: ControllerAction): Trigger? =
    situation.ancestry.drop(1).map(::of).firstOrNull { action in it }?.get(action)

/** Whether a hold or combo makes the presses of [situation] wait for the release. */
fun ControllerBindings.convertsPresses(situation: Situation): Boolean =
    listOf(false, true).any { resolve(situation.chain(it)).pressWaitsForRelease() }

/** What can be bound here, by the situation it was made for. */
fun Situation.actions(): Map<Situation, List<ControllerAction>> {
    val seen = HashSet<ControllerAction>()
    return ancestry.associateWith { DefaultBindings.getValue(it).keys.filter(seen::add) }
}

private fun press(vararg keys: Int) = Trigger(keys.toList())

private val dpad = press(
    KeyEvent.KEYCODE_DPAD_UP,
    KeyEvent.KEYCODE_DPAD_DOWN,
    KeyEvent.KEYCODE_DPAD_LEFT,
    KeyEvent.KEYCODE_DPAD_RIGHT,
)

/** Laid out for the 8BitDo Micro: no sticks, and no holds on the keys used most. */
val DefaultBindings: ControllerBindings = mapOf(
    Situation.APP to mapOf(
        ControllerAction.NAV_BACK to press(KeyEvent.KEYCODE_BUTTON_B),
        ControllerAction.NAV_ACTIVATE to press(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER),
        ControllerAction.TAB_PREV to press(KeyEvent.KEYCODE_BUTTON_L1),
        ControllerAction.TAB_NEXT to press(KeyEvent.KEYCODE_BUTTON_R1),
    ),
    Situation.READER to mapOf(
        ControllerAction.CURSOR_SHOW_OR_PAGE_TURN to dpad,
        ControllerAction.CURSOR_SHOW to press(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER),
        ControllerAction.PAGE_PREV to press(KeyEvent.KEYCODE_BUTTON_L1),
        ControllerAction.PAGE_NEXT to press(KeyEvent.KEYCODE_BUTTON_R1),
        ControllerAction.CHAPTER_PREV to press(KeyEvent.KEYCODE_BUTTON_L2),
        ControllerAction.CHAPTER_NEXT to press(KeyEvent.KEYCODE_BUTTON_R2),
        ControllerAction.READER_MENU_TOGGLE to press(KeyEvent.KEYCODE_BUTTON_START),
    ),
    Situation.LOOKUP_CURSOR to mapOf(
        ControllerAction.CURSOR_MOVE to dpad,
        ControllerAction.WORD_PREV to press(KeyEvent.KEYCODE_BUTTON_L2),
        ControllerAction.WORD_NEXT to press(KeyEvent.KEYCODE_BUTTON_R2),
        ControllerAction.PAGE_PREV_FOLLOW to press(KeyEvent.KEYCODE_BUTTON_L1),
        ControllerAction.PAGE_NEXT_FOLLOW to press(KeyEvent.KEYCODE_BUTTON_R1),
        ControllerAction.LOOKUP_TOGGLE to press(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER),
        // B would otherwise inherit "back" and close the book.
        ControllerAction.CURSOR_HIDE to press(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_B),
    ),
    Situation.DICTIONARY_POPUP to mapOf(
        ControllerAction.CURSOR_MOVE_AND_RELOOKUP to dpad,
        ControllerAction.POPUP_SCROLL_UP to press(KeyEvent.KEYCODE_BUTTON_L1),
        ControllerAction.POPUP_SCROLL_DOWN to press(KeyEvent.KEYCODE_BUTTON_R1),
        ControllerAction.ENTRY_PREV to press(KeyEvent.KEYCODE_BUTTON_L2),
        ControllerAction.ENTRY_NEXT to press(KeyEvent.KEYCODE_BUTTON_R2),
        ControllerAction.DEFINITION_NEXT to press(KeyEvent.KEYCODE_BUTTON_A),
        ControllerAction.DEFINITION_PREV to press(KeyEvent.KEYCODE_BUTTON_Y),
        ControllerAction.POPUP_BACK_OR_CLOSE to press(KeyEvent.KEYCODE_BUTTON_B),
        ControllerAction.POPUP_CLOSE to press(KeyEvent.KEYCODE_BUTTON_X),
        ControllerAction.ANKI_ADD to press(KeyEvent.KEYCODE_BUTTON_SELECT),
        ControllerAction.DEF_CURSOR_ENTER to press(KeyEvent.KEYCODE_BUTTON_START),
    ),
    Situation.DEFINITION_CURSOR to mapOf(
        ControllerAction.DEF_CURSOR_MOVE to dpad,
        ControllerAction.DEF_WORD_PREV to press(KeyEvent.KEYCODE_BUTTON_X),
        ControllerAction.DEF_WORD_NEXT to press(KeyEvent.KEYCODE_BUTTON_Y),
        ControllerAction.DEF_LOOKUP_RECURSIVE to press(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER),
        ControllerAction.DEF_SELECTION_TOGGLE to press(KeyEvent.KEYCODE_BUTTON_START),
        ControllerAction.DEF_CURSOR_EXIT to press(KeyEvent.KEYCODE_BUTTON_B),
    ),
    Situation.DEFINITION_SELECTION to mapOf(
        ControllerAction.DEF_SELECTION_EXTEND to dpad,
        ControllerAction.DEF_SELECTION_CONFIRM_ANKI to
            press(KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER),
        ControllerAction.DEF_SELECTION_CANCEL to press(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_START),
    ),
    Situation.PLAYER to mapOf(
        ControllerAction.PLAYER_PLAY_PAUSE to press(KeyEvent.KEYCODE_BUTTON_A),
        ControllerAction.SUBTITLE_PREV to press(KeyEvent.KEYCODE_BUTTON_L1),
        ControllerAction.SUBTITLE_NEXT to press(KeyEvent.KEYCODE_BUTTON_R1),
        ControllerAction.SUBTITLE_REPLAY to press(KeyEvent.KEYCODE_BUTTON_X),
        ControllerAction.SEEK_BACKWARD to press(KeyEvent.KEYCODE_BUTTON_L2),
        ControllerAction.SEEK_FORWARD to press(KeyEvent.KEYCODE_BUTTON_R2),
        ControllerAction.PLAYER_CURSOR_SHOW to press(KeyEvent.KEYCODE_BUTTON_Y),
    ),
    Situation.PLAYER_LOOKUP_CURSOR to mapOf(
        ControllerAction.CURSOR_MOVE to dpad,
        ControllerAction.SUBTITLE_PREV_FOLLOW to press(KeyEvent.KEYCODE_BUTTON_L1),
        ControllerAction.SUBTITLE_NEXT_FOLLOW to press(KeyEvent.KEYCODE_BUTTON_R1),
        ControllerAction.LOOKUP_TOGGLE to press(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER),
        ControllerAction.PLAYER_CLOSE_AND_RESUME to press(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_START),
        ControllerAction.CURSOR_HIDE to press(KeyEvent.KEYCODE_BUTTON_X),
    ),
)
