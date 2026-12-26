package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import dev.icerock.moko.resources.StringResource
import kotlinx.serialization.Serializable
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR

enum class Direction(val titleRes: StringResource, val dpadKeyCode: Int) {
    UP(KMR.strings.pref_controller_up, KeyEvent.KEYCODE_DPAD_UP),
    DOWN(KMR.strings.pref_controller_down, KeyEvent.KEYCODE_DPAD_DOWN),
    LEFT(KMR.strings.pref_controller_left, KeyEvent.KEYCODE_DPAD_LEFT),
    RIGHT(KMR.strings.pref_controller_right, KeyEvent.KEYCODE_DPAD_RIGHT),
    ;

    /** Whether it follows the reading order, which runs down and to one side. */
    fun isForward(rightToLeft: Boolean) = this == DOWN || this == if (rightToLeft) LEFT else RIGHT
}

/** The kinds of screen that share situations but not all of their actions. */
enum class Host(val titleRes: StringResource) {
    READER(MR.strings.pref_category_reader),
    PLAYER(MR.strings.pref_category_player),
}

/**
 * Input contexts. The actions of a [parent] can be used too, but only do something if they are bound here.
 *
 * @param host the only screen it is for, or null for both
 */
enum class Situation(val titleRes: StringResource, val parent: Situation?, val host: Host? = null) {
    APP(KMR.strings.controller_situation_app, null),
    READER_PLAYER(KMR.strings.controller_situation_reader_player, APP),
    LOOKUP_CURSOR(KMR.strings.controller_situation_lookup_cursor, READER_PLAYER, Host.READER),
    PLAYER_LOOKUP_CURSOR(KMR.strings.controller_situation_player_lookup_cursor, READER_PLAYER, Host.PLAYER),
    DICTIONARY_POPUP(MR.strings.pref_dict_recursive_mode_popup, LOOKUP_CURSOR),
    DEFINITION_CURSOR(KMR.strings.controller_situation_definition_cursor, DICTIONARY_POPUP),
    DEFINITION_SELECTION(KMR.strings.controller_situation_definition_selection, DEFINITION_CURSOR),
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
    val titleRes: StringResource,
    val directional: Boolean = false,
    val repeats: Boolean = false,
    val host: Host? = null,
) {
    NAV_BACK(KMR.strings.controller_action_nav_back),
    NAV_ACTIVATE(KMR.strings.controller_action_nav_activate),
    TAB_PREV(KMR.strings.controller_action_tab_prev),
    TAB_NEXT(KMR.strings.controller_action_tab_next),
    CURSOR_SHOW_OR_PAGE_TURN(
        KMR.strings.controller_action_cursor_show_or_page_turn,
        directional = true,
        host = Host.READER,
    ),
    CURSOR_SHOW(KMR.strings.controller_action_cursor_show, host = Host.READER),
    PAGE_PREV(MR.strings.spen_previous_page, host = Host.READER),
    PAGE_NEXT(MR.strings.spen_next_page, host = Host.READER),
    CHAPTER_PREV(MR.strings.action_previous_chapter, host = Host.READER),
    CHAPTER_NEXT(MR.strings.action_next_chapter, host = Host.READER),
    READER_MENU_TOGGLE(KMR.strings.controller_action_reader_menu_toggle, host = Host.READER),
    CURSOR_MOVE(KMR.strings.controller_action_cursor_move, directional = true, repeats = true),
    WORD_PREV(KMR.strings.controller_action_word_prev, repeats = true),
    WORD_NEXT(KMR.strings.controller_action_word_next, repeats = true),
    PARAGRAPH_PREV(KMR.strings.controller_action_paragraph_prev, repeats = true, host = Host.READER),
    PARAGRAPH_NEXT(KMR.strings.controller_action_paragraph_next, repeats = true, host = Host.READER),
    LOOKUP_TOGGLE(KMR.strings.controller_action_lookup_toggle),
    CURSOR_HIDE(KMR.strings.controller_action_cursor_hide),
    CURSOR_MOVE_AND_RELOOKUP(
        KMR.strings.controller_action_cursor_move_and_relookup,
        directional = true,
        repeats = true,
    ),
    POPUP_SCROLL_UP(KMR.strings.controller_action_popup_scroll_up, repeats = true),
    POPUP_SCROLL_DOWN(KMR.strings.controller_action_popup_scroll_down, repeats = true),
    ENTRY_PREV(KMR.strings.controller_action_entry_prev),
    ENTRY_NEXT(KMR.strings.controller_action_entry_next),
    DEFINITION_NEXT(KMR.strings.controller_action_definition_next),
    DEFINITION_PREV(KMR.strings.controller_action_definition_prev),
    POPUP_BACK_OR_CLOSE(KMR.strings.controller_action_popup_back_or_close),
    POPUP_CLOSE(KMR.strings.controller_action_popup_close),
    ANKI_ADD(MR.strings.anki_add_to),
    DEF_CURSOR_ENTER(KMR.strings.controller_action_def_cursor_enter),
    DEF_CURSOR_MOVE(KMR.strings.controller_action_def_cursor_move, directional = true, repeats = true),
    DEF_WORD_PREV(KMR.strings.controller_action_def_word_prev, repeats = true),
    DEF_WORD_NEXT(KMR.strings.controller_action_def_word_next, repeats = true),
    DEF_LOOKUP_RECURSIVE(KMR.strings.controller_action_def_lookup_recursive),
    DEF_CURSOR_EXIT(KMR.strings.controller_action_def_cursor_exit),
    DEF_SELECTION_TOGGLE(KMR.strings.controller_action_def_selection_toggle),
    DEF_SELECTION_EXTEND(KMR.strings.controller_action_def_selection_extend, directional = true, repeats = true),
    DEF_SELECTION_CONFIRM_ANKI(KMR.strings.controller_action_def_selection_confirm_anki),
    DEF_SELECTION_CANCEL(KMR.strings.controller_action_def_selection_cancel),
    PLAYER_PLAY_PAUSE(KMR.strings.controller_action_player_play_pause, host = Host.PLAYER),
    SUBTITLE_PREV(KMR.strings.controller_action_subtitle_prev, host = Host.PLAYER),
    SUBTITLE_NEXT(KMR.strings.controller_action_subtitle_next, host = Host.PLAYER),
    SUBTITLE_REPLAY(KMR.strings.controller_action_subtitle_replay, host = Host.PLAYER),
    SEEK_BACKWARD(KMR.strings.controller_action_seek_backward, repeats = true, host = Host.PLAYER),
    SEEK_FORWARD(KMR.strings.controller_action_seek_forward, repeats = true, host = Host.PLAYER),
    PLAYER_CURSOR_SHOW(KMR.strings.controller_action_player_cursor_show, host = Host.PLAYER),
    PLAYER_CLOSE_AND_RESUME(KMR.strings.controller_action_player_close_and_resume, host = Host.PLAYER),
}

enum class TriggerType(val titleRes: StringResource) {
    PRESS(KMR.strings.pref_controller_press),
    RELEASE(KMR.strings.pref_controller_release),
    HOLD(KMR.strings.pref_controller_hold),
    COMBO(KMR.strings.pref_controller_combo),
}

enum class HoldFireOn(val titleRes: StringResource) {
    THRESHOLD(KMR.strings.pref_controller_hold_threshold),
    RELEASE(KMR.strings.pref_controller_hold_release),
}

/** Any one of [inputs] (key codes) fires the trigger, except for a combo, which needs all of them. */
@Serializable
data class Trigger(
    val inputs: List<Int>,
    val type: TriggerType = TriggerType.PRESS,
    val holdMs: Int? = null,
    val fireOn: HoldFireOn? = null,
) {
    /** Whether the same button would set off both. */
    fun clashesWith(other: Trigger) = inputs.any(other.inputs::contains) &&
        TriggerType.COMBO !in listOf(type, other.type) &&
        (type == TriggerType.HOLD) == (other.type == TriggerType.HOLD)
}

/** Null takes the trigger from the parent, and a missing action is disabled. */
typealias SituationBindings = Map<ControllerAction, Trigger?>

typealias ControllerBindings = Map<Situation, SituationBindings>

data class BoundAction(val action: ControllerAction, val trigger: Trigger)

private infix fun Host?.meets(other: Host?) = this == null || other == null || this == other

/** Whether both can be used on the same screen. */
infix fun ControllerAction.meets(other: ControllerAction) = host meets other.host

/** What is bound in [situation], its own buttons before the ones it takes from its parents. */
fun ControllerBindings.resolve(situation: Situation, host: Host): List<BoundAction> {
    val actions = of(situation).keys.filter { it.host meets host }
    return situation.chain(host)
        .flatMap { from -> actions.mapNotNull { action -> of(from)[action]?.let { BoundAction(action, it) } } }
        .distinctBy { it.action }
}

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

/** The buttons whose press waits for the release in [situation], because they have a hold or combo too. */
fun ControllerBindings.waitingButtons(situation: Situation): Set<Int> =
    Host.entries.filter { it meets situation.host }.flatMapTo(LinkedHashSet()) { host ->
        val triggers = resolve(situation, host).map { it.trigger }
        fun buttons(vararg types: TriggerType) = triggers.filter { it.type in types }.flatMap { it.inputs }.toSet()
        buttons(TriggerType.PRESS) intersect buttons(TriggerType.HOLD, TriggerType.COMBO)
    }

/** The actions made for this situation, which have no parent to take a trigger from. */
val Situation.ownActions: Set<ControllerAction>
    get() = DefaultBindings.getValue(this).filterValues { it != null }.keys

/** What can be bound here, by the situation it was made for. */
fun Situation.actions(): Map<Situation, List<ControllerAction>> {
    val seen = HashSet<ControllerAction>()
    return ancestry.associateWith { from -> from.ownActions.filter { it.host meets host && seen.add(it) } }
        .filterValues { it.isNotEmpty() }
}

/** The key that does the same as a button. Next to each other for previous and next: Q and E, A and D, W and S. */
private val keyboard = mapOf(
    KeyEvent.KEYCODE_BUTTON_A to KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_BUTTON_B to KeyEvent.KEYCODE_ESCAPE,
    KeyEvent.KEYCODE_BUTTON_X to KeyEvent.KEYCODE_X,
    KeyEvent.KEYCODE_BUTTON_Y to KeyEvent.KEYCODE_C,
    KeyEvent.KEYCODE_BUTTON_L1 to KeyEvent.KEYCODE_Q,
    KeyEvent.KEYCODE_BUTTON_R1 to KeyEvent.KEYCODE_E,
    KeyEvent.KEYCODE_BUTTON_L2 to KeyEvent.KEYCODE_A,
    KeyEvent.KEYCODE_BUTTON_R2 to KeyEvent.KEYCODE_D,
    KeyEvent.KEYCODE_BUTTON_SELECT to KeyEvent.KEYCODE_W,
    KeyEvent.KEYCODE_BUTTON_START to KeyEvent.KEYCODE_S,
)

private fun press(vararg buttons: Int) = Trigger(buttons.toList() + buttons.map(keyboard::getValue))

/** The arrow keys of a keyboard too. */
private val dpad = Trigger(Direction.entries.map { it.dpadKeyCode })

/**
 * Laid out for the 8BitDo Micro: no sticks, and no holds on the keys used most. Of the parents' actions,
 * only the page and subtitle turns are on, because they take the cursor along.
 */
val DefaultBindings: ControllerBindings = mapOf(
    Situation.APP to mapOf(
        ControllerAction.NAV_BACK to press(KeyEvent.KEYCODE_BUTTON_B),
        ControllerAction.NAV_ACTIVATE to press(KeyEvent.KEYCODE_BUTTON_A),
        ControllerAction.TAB_PREV to press(KeyEvent.KEYCODE_BUTTON_L1),
        ControllerAction.TAB_NEXT to press(KeyEvent.KEYCODE_BUTTON_R1),
    ),
    Situation.READER_PLAYER to mapOf(
        ControllerAction.CURSOR_SHOW_OR_PAGE_TURN to dpad,
        ControllerAction.CURSOR_SHOW to press(KeyEvent.KEYCODE_BUTTON_A),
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
        ControllerAction.LOOKUP_TOGGLE to press(KeyEvent.KEYCODE_BUTTON_A),
        ControllerAction.CURSOR_HIDE to press(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_B),
    ),
    Situation.PLAYER_LOOKUP_CURSOR to mapOf(
        ControllerAction.CURSOR_MOVE to dpad,
        ControllerAction.SUBTITLE_PREV to null,
        ControllerAction.SUBTITLE_NEXT to null,
        ControllerAction.LOOKUP_TOGGLE to press(KeyEvent.KEYCODE_BUTTON_A),
        ControllerAction.PLAYER_CLOSE_AND_RESUME to press(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_START),
        ControllerAction.CURSOR_HIDE to press(KeyEvent.KEYCODE_BUTTON_X),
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
        ControllerAction.DEF_LOOKUP_RECURSIVE to press(KeyEvent.KEYCODE_BUTTON_A),
        ControllerAction.DEF_SELECTION_TOGGLE to press(KeyEvent.KEYCODE_BUTTON_START),
        ControllerAction.DEF_CURSOR_EXIT to press(KeyEvent.KEYCODE_BUTTON_B),
    ),
    Situation.DEFINITION_SELECTION to mapOf(
        ControllerAction.DEF_SELECTION_EXTEND to dpad,
        ControllerAction.DEF_SELECTION_CONFIRM_ANKI to press(KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_A),
        ControllerAction.DEF_SELECTION_CANCEL to press(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_START),
    ),
)
