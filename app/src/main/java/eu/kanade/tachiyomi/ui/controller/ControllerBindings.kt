package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import kotlinx.serialization.Serializable

enum class Direction { UP, DOWN, LEFT, RIGHT }

/** The kinds of screen that share situations but not all of their actions. */
enum class Host { READER, PLAYER }

/**
 * Input contexts. The actions of a [parent] can be used too, but only do something if they are bound here.
 *
 * @param host the only screen it is for, or null for both
 */
enum class Situation(val parent: Situation?, val host: Host? = null) {
    APP(null),
    READER_PLAYER(APP),
    LOOKUP_CURSOR(READER_PLAYER, Host.READER),
    PLAYER_LOOKUP_CURSOR(READER_PLAYER, Host.PLAYER),
    DICTIONARY_POPUP(LOOKUP_CURSOR),
    DEFINITION_CURSOR(DICTIONARY_POPUP),
    DEFINITION_SELECTION(DEFINITION_CURSOR),
    ;

    /** This situation and its ancestors, nearest first. The popup is shared, so its ancestry follows the host. */
    fun chain(host: Host): List<Situation> = generateSequence(this) { it.parent }
        .map { if (it == LOOKUP_CURSOR && host == Host.PLAYER) PLAYER_LOOKUP_CURSOR else it }
        .toList()
}

/**
 * [directional] actions take four inputs, in [Direction] order. [repeats] actions fire again
 * while their button stays down. [host] is the only screen that has the action, or null for both.
 */
enum class ControllerAction(
    val directional: Boolean = false,
    val repeats: Boolean = false,
    val host: Host? = null,
) {
    NAV_BACK,
    NAV_ACTIVATE,
    TAB_PREV,
    TAB_NEXT,
    CURSOR_SHOW_OR_PAGE_TURN(directional = true, host = Host.READER),
    CURSOR_SHOW(host = Host.READER),
    PAGE_PREV(host = Host.READER),
    PAGE_NEXT(host = Host.READER),
    CHAPTER_PREV(host = Host.READER),
    CHAPTER_NEXT(host = Host.READER),
    READER_MENU_TOGGLE(host = Host.READER),
    CURSOR_MOVE(directional = true, repeats = true),
    WORD_PREV(repeats = true),
    WORD_NEXT(repeats = true),
    PARAGRAPH_PREV(repeats = true, host = Host.READER),
    PARAGRAPH_NEXT(repeats = true, host = Host.READER),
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
    PLAYER_PLAY_PAUSE(host = Host.PLAYER),
    SUBTITLE_PREV(host = Host.PLAYER),
    SUBTITLE_NEXT(host = Host.PLAYER),
    SUBTITLE_REPLAY(host = Host.PLAYER),
    SEEK_BACKWARD(repeats = true, host = Host.PLAYER),
    SEEK_FORWARD(repeats = true, host = Host.PLAYER),
    PLAYER_CURSOR_SHOW(host = Host.PLAYER),
    PLAYER_CLOSE_AND_RESUME(host = Host.PLAYER),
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

/** Null takes the trigger from the parent, and a missing action is disabled. */
typealias SituationBindings = Map<ControllerAction, Trigger?>

typealias ControllerBindings = Map<Situation, SituationBindings>

data class BoundAction(val action: ControllerAction, val trigger: Trigger)

private infix fun Host?.meets(other: Host?) = this == null || other == null || this == other

/** Whether both can be used on the same screen. */
infix fun ControllerAction.meets(other: ControllerAction) = host meets other.host

/** What is bound in [situation], its own buttons before the ones it takes from its parents. */
fun ControllerBindings.resolve(situation: Situation, host: Host): List<BoundAction> {
    val chain = situation.chain(host)
    return of(situation).keys
        .filter { it.host meets host }
        .mapNotNull { action ->
            chain.withIndex().firstNotNullOfOrNull { (distance, from) ->
                of(from)[action]?.let { distance to BoundAction(action, it) }
            }
        }
        .sortedBy { (distance) -> distance }
        .map { (_, bound) -> bound }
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
private val Situation.ancestry
    get() = Host.entries.filter { it meets host }.flatMap(::chain).distinct()
        .sortedByDescending { it.chain(Host.READER).size }

/** The trigger [action] gets from the parents of [situation]. */
fun ControllerBindings.inherited(situation: Situation, action: ControllerAction): Trigger? =
    situation.ancestry.drop(1).firstNotNullOfOrNull { of(it)[action] }

/** Whether a hold or combo makes the presses of [situation] wait for the release. */
fun ControllerBindings.convertsPresses(situation: Situation): Boolean =
    Host.entries.any { it meets situation.host && resolve(situation, it).pressWaitsForRelease() }

/** The actions made for this situation, which have no parent to take a trigger from. */
val Situation.ownActions: Set<ControllerAction>
    get() = DefaultBindings.getValue(this).filterValues { it != null }.keys

/** What can be bound here, by the situation it was made for. */
fun Situation.actions(): Map<Situation, List<ControllerAction>> {
    val seen = HashSet<ControllerAction>()
    return ancestry.associateWith { from -> from.ownActions.filter { it.host meets host && seen.add(it) } }
        .filterValues { it.isNotEmpty() }
}

private fun press(vararg keys: Int) = Trigger(keys.toList())

private val dpad = press(
    KeyEvent.KEYCODE_DPAD_UP,
    KeyEvent.KEYCODE_DPAD_DOWN,
    KeyEvent.KEYCODE_DPAD_LEFT,
    KeyEvent.KEYCODE_DPAD_RIGHT,
)

/**
 * Laid out for the 8BitDo Micro: no sticks, and no holds on the keys used most. Of the parents' actions,
 * only the page and subtitle turns are on, because they take the cursor along.
 */
val DefaultBindings: ControllerBindings = mapOf(
    Situation.APP to mapOf(
        ControllerAction.NAV_BACK to press(KeyEvent.KEYCODE_BUTTON_B),
        ControllerAction.NAV_ACTIVATE to press(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER),
        ControllerAction.TAB_PREV to press(KeyEvent.KEYCODE_BUTTON_L1),
        ControllerAction.TAB_NEXT to press(KeyEvent.KEYCODE_BUTTON_R1),
    ),
    Situation.READER_PLAYER to mapOf(
        ControllerAction.CURSOR_SHOW_OR_PAGE_TURN to dpad,
        ControllerAction.CURSOR_SHOW to press(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER),
        ControllerAction.PAGE_PREV to press(KeyEvent.KEYCODE_BUTTON_L1),
        ControllerAction.PAGE_NEXT to press(KeyEvent.KEYCODE_BUTTON_R1),
        ControllerAction.CHAPTER_PREV to press(KeyEvent.KEYCODE_BUTTON_L2),
        ControllerAction.CHAPTER_NEXT to press(KeyEvent.KEYCODE_BUTTON_R2),
        ControllerAction.READER_MENU_TOGGLE to press(KeyEvent.KEYCODE_BUTTON_START),
        ControllerAction.PLAYER_PLAY_PAUSE to press(KeyEvent.KEYCODE_BUTTON_A),
        ControllerAction.SUBTITLE_PREV to press(KeyEvent.KEYCODE_BUTTON_L1),
        ControllerAction.SUBTITLE_NEXT to press(KeyEvent.KEYCODE_BUTTON_R1),
        ControllerAction.SUBTITLE_REPLAY to press(KeyEvent.KEYCODE_BUTTON_X),
        ControllerAction.SEEK_BACKWARD to press(KeyEvent.KEYCODE_BUTTON_L2),
        ControllerAction.SEEK_FORWARD to press(KeyEvent.KEYCODE_BUTTON_R2),
        ControllerAction.PLAYER_CURSOR_SHOW to press(KeyEvent.KEYCODE_BUTTON_Y),
    ),
    Situation.LOOKUP_CURSOR to mapOf(
        ControllerAction.CURSOR_MOVE to dpad,
        ControllerAction.WORD_PREV to press(KeyEvent.KEYCODE_BUTTON_L2),
        ControllerAction.WORD_NEXT to press(KeyEvent.KEYCODE_BUTTON_R2),
        ControllerAction.PARAGRAPH_PREV to press(KeyEvent.KEYCODE_BUTTON_SELECT),
        ControllerAction.PARAGRAPH_NEXT to press(KeyEvent.KEYCODE_BUTTON_START),
        ControllerAction.PAGE_PREV to null,
        ControllerAction.PAGE_NEXT to null,
        ControllerAction.LOOKUP_TOGGLE to press(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER),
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
    Situation.PLAYER_LOOKUP_CURSOR to mapOf(
        ControllerAction.CURSOR_MOVE to dpad,
        ControllerAction.SUBTITLE_PREV to null,
        ControllerAction.SUBTITLE_NEXT to null,
        ControllerAction.LOOKUP_TOGGLE to press(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER),
        ControllerAction.PLAYER_CLOSE_AND_RESUME to press(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_START),
        ControllerAction.CURSOR_HIDE to press(KeyEvent.KEYCODE_BUTTON_X),
    ),
)
