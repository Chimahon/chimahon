package eu.kanade.presentation.more.settings.screen

import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.more.settings.widget.InfoWidget
import eu.kanade.presentation.more.settings.widget.PreferenceGroupHeader
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.controller.ControllerAction
import eu.kanade.tachiyomi.ui.controller.ControllerBindings
import eu.kanade.tachiyomi.ui.controller.ControllerPreferences
import eu.kanade.tachiyomi.ui.controller.Direction
import eu.kanade.tachiyomi.ui.controller.Host
import eu.kanade.tachiyomi.ui.controller.Situation
import eu.kanade.tachiyomi.ui.controller.Trigger
import eu.kanade.tachiyomi.ui.controller.TriggerType
import eu.kanade.tachiyomi.ui.controller.actions
import eu.kanade.tachiyomi.ui.controller.convertsPresses
import eu.kanade.tachiyomi.ui.controller.inherited
import eu.kanade.tachiyomi.ui.controller.meets
import eu.kanade.tachiyomi.ui.controller.of
import eu.kanade.tachiyomi.ui.controller.ownActions
import eu.kanade.tachiyomi.ui.controller.with
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** What each button does, with one tab per situation. */
class SettingsControllerBindingsScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val preference = remember { Injekt.get<ControllerPreferences>().bindings() }
        val bindings by preference.collectAsState()
        var situation by rememberSaveable { mutableStateOf(Situation.APP) }
        var editing by rememberSaveable { mutableStateOf<ControllerAction?>(null) }

        Scaffold(
            topBar = {
                AppBar(
                    title = stringResource(KMR.strings.pref_controller_bindings),
                    navigateUp = navigator::pop,
                    actions = {
                        TextButton(onClick = preference::delete, enabled = bindings.isNotEmpty()) {
                            Text(stringResource(KMR.strings.pref_controller_reset_all))
                        }
                    },
                    scrollBehavior = it,
                )
            },
        ) { contentPadding ->
            Column(Modifier.padding(contentPadding)) {
                PrimaryScrollableTabRow(selectedTabIndex = situation.ordinal, edgePadding = 0.dp) {
                    Situation.entries.forEach {
                        Tab(
                            selected = it == situation,
                            onClick = { situation = it },
                            text = { Text(stringResource(it.title)) },
                            unselectedContentColor = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                LazyColumn(state = key(situation) { rememberLazyListState() }) {
                    if (bindings.convertsPresses(situation)) {
                        item {
                            InfoWidget(
                                stringResource(KMR.strings.pref_controller_converted, stringResource(situation.title)),
                            )
                        }
                    }
                    situation.actions().forEach { (from, actions) ->
                        // The same buttons do different things in the reader and in the player.
                        val sections = if (from == Situation.READER_PLAYER && situation.host == null) {
                            actions.groupBy { it.host?.title }
                        } else {
                            mapOf(from.title.takeIf { from != situation } to actions)
                        }
                        sections.forEach { (title, actions) ->
                            if (title != null) item { PreferenceGroupHeader(stringResource(title)) }
                            items(actions) { action ->
                                TextPreferenceWidget(
                                    title = stringResource(action.title),
                                    subtitle = bindings.describe(situation, action),
                                    onPreferenceClick = { editing = action },
                                )
                            }
                        }
                        if (from == situation) {
                            item {
                                TextButton(
                                    onClick = { preference.set(bindings - situation) },
                                    enabled = situation in bindings,
                                    modifier = Modifier.padding(16.dp),
                                ) {
                                    Text(stringResource(KMR.strings.pref_controller_reset_situation))
                                }
                            }
                        }
                    }
                }
            }
        }

        editing?.let { action ->
            BindingDialog(
                situation = situation,
                action = action,
                bindings = bindings,
                onDismiss = { editing = null },
                onSave = {
                    preference.set(it)
                    editing = null
                },
            )
        }
    }
}

private enum class Mode(val title: StringResource) {
    INHERIT(KMR.strings.pref_controller_inherit),
    OVERRIDE(KMR.strings.pref_controller_override),
    DISABLED(MR.strings.disabled),
}

@Composable
private fun BindingDialog(
    situation: Situation,
    action: ControllerAction,
    bindings: ControllerBindings,
    onDismiss: () -> Unit,
    onSave: (ControllerBindings) -> Unit,
) {
    val own = bindings.of(situation)
    val current = own[action] ?: bindings.inherited(situation, action)
    var mode by remember {
        mutableStateOf(
            when {
                action !in own -> Mode.DISABLED
                own[action] == null -> Mode.INHERIT
                else -> Mode.OVERRIDE
            },
        )
    }
    var type by remember { mutableStateOf(current?.type ?: TriggerType.PRESS) }
    // Replaces the current buttons with the first one that is pressed.
    var pressed by remember { mutableStateOf(emptyList<Int>()) }
    val inputs = pressed.ifEmpty { current?.inputs.orEmpty() }
    val complete = when {
        action.directional -> inputs.size == Direction.entries.size
        type == TriggerType.COMBO -> inputs.size > 1
        else -> inputs.isNotEmpty()
    }
    val focus = remember { FocusRequester() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(action.title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.onPreviewKeyEvent {
                    val event = it.nativeKeyEvent
                    if (mode != Mode.OVERRIDE || event.isSystem) return@onPreviewKeyEvent false
                    // After a touch, Android only sends the release of the first D-pad press.
                    val full = action.directional && pressed.size == Direction.entries.size
                    if (event.action == KeyEvent.ACTION_UP && event.keyCode !in pressed && !full) {
                        pressed = pressed + event.keyCode
                    }
                    true
                },
            ) {
                val modes = Mode.entries.filter { it != Mode.INHERIT || action !in situation.ownActions }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    modes.forEachIndexed { index, it ->
                        SegmentedButton(
                            selected = it == mode,
                            onClick = { mode = it },
                            shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                            icon = {},
                        ) {
                            Text(stringResource(it.title), maxLines = 1)
                        }
                    }
                }
                if (mode == Mode.INHERIT) Text(bindings.describeInherited(situation, action))
                if (mode == Mode.OVERRIDE) {
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TriggerType.entries.filter { it != TriggerType.COMBO || !action.directional }.forEach {
                            FilterChip(
                                selected = it == type,
                                onClick = { type = it },
                                label = { Text(stringResource(it.title)) },
                            )
                        }
                    }
                    Text(
                        text = if (inputs.isEmpty()) {
                            stringResource(KMR.strings.pref_controller_not_set)
                        } else {
                            Trigger(inputs, type).describe()
                        },
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.focusRequester(focus).focusable(),
                    )
                    val hint = when {
                        action.directional -> Direction.entries.getOrNull(pressed.size)?.let {
                            stringResource(KMR.strings.pref_controller_press_direction, stringResource(it.title))
                        }
                        type == TriggerType.COMBO -> stringResource(KMR.strings.pref_controller_press_combo)
                        else -> stringResource(KMR.strings.pref_controller_press_any)
                    }
                    if (hint != null) Text(hint)
                    val clash = own.entries.firstOrNull { (other, trigger) ->
                        other != action && other meets action && trigger != null && trigger.inputs.any(inputs::contains) &&
                            TriggerType.COMBO !in listOf(type, trigger.type) &&
                            (type == TriggerType.HOLD) == (trigger.type == TriggerType.HOLD)
                    }
                    if (clash != null) {
                        Text(
                            stringResource(KMR.strings.pref_controller_clash, stringResource(clash.key.title)),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (pressed.isNotEmpty()) {
                        TextButton(onClick = { pressed = emptyList() }) {
                            Text(stringResource(KMR.strings.pref_controller_press_again))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val changed = when (mode) {
                        Mode.INHERIT -> own + (action to null)
                        Mode.OVERRIDE -> own + (action to Trigger(inputs, type, current?.holdMs, current?.fireOn))
                        Mode.DISABLED -> own - action
                    }
                    onSave(bindings.with(situation, changed))
                },
                enabled = mode != Mode.OVERRIDE || complete,
            ) {
                Text(stringResource(MR.strings.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}

@Composable
private fun ControllerBindings.describe(situation: Situation, action: ControllerAction): String {
    val own = of(situation)
    if (action !in own) return stringResource(MR.strings.disabled)
    return own[action]?.describe() ?: describeInherited(situation, action)
}

@Composable
private fun ControllerBindings.describeInherited(situation: Situation, action: ControllerAction): String =
    inherited(situation, action)?.let { stringResource(KMR.strings.pref_controller_inherited, it.describe()) }
        ?: stringResource(KMR.strings.pref_controller_not_set)

@Composable
private fun Trigger.describe(): String {
    val names = inputs.map {
        KeyEvent.keyCodeToString(it).removePrefix("KEYCODE_").removePrefix("BUTTON_")
            .replace('_', ' ').lowercase().replaceFirstChar(Char::uppercase)
    }
    return when (type) {
        TriggerType.PRESS -> names.joinToString()
        TriggerType.COMBO -> names.joinToString(" + ")
        else -> "${names.joinToString()} (${stringResource(type.title)})"
    }
}

private val Direction.title
    get() = when (this) {
        Direction.UP -> KMR.strings.pref_controller_up
        Direction.DOWN -> KMR.strings.pref_controller_down
        Direction.LEFT -> KMR.strings.pref_controller_left
        Direction.RIGHT -> KMR.strings.pref_controller_right
    }

private val TriggerType.title
    get() = when (this) {
        TriggerType.PRESS -> KMR.strings.pref_controller_press
        TriggerType.RELEASE -> KMR.strings.pref_controller_release
        TriggerType.HOLD -> KMR.strings.pref_controller_hold
        TriggerType.COMBO -> KMR.strings.pref_controller_combo
    }

private val Host.title
    get() = when (this) {
        Host.READER -> KMR.strings.controller_host_reader
        Host.PLAYER -> KMR.strings.controller_host_player
    }

private val Situation.title
    get() = when (this) {
        Situation.APP -> KMR.strings.controller_situation_app
        Situation.READER_PLAYER -> KMR.strings.controller_situation_reader_player
        Situation.LOOKUP_CURSOR -> KMR.strings.controller_situation_lookup_cursor
        Situation.DICTIONARY_POPUP -> KMR.strings.controller_situation_dictionary_popup
        Situation.DEFINITION_CURSOR -> KMR.strings.controller_situation_definition_cursor
        Situation.DEFINITION_SELECTION -> KMR.strings.controller_situation_definition_selection
        Situation.PLAYER_LOOKUP_CURSOR -> KMR.strings.controller_situation_player_lookup_cursor
    }

private val ControllerAction.title
    get() = when (this) {
        ControllerAction.NAV_BACK -> KMR.strings.controller_action_nav_back
        ControllerAction.NAV_ACTIVATE -> KMR.strings.controller_action_nav_activate
        ControllerAction.TAB_PREV -> KMR.strings.controller_action_tab_prev
        ControllerAction.TAB_NEXT -> KMR.strings.controller_action_tab_next
        ControllerAction.CURSOR_SHOW_OR_PAGE_TURN -> KMR.strings.controller_action_cursor_show_or_page_turn
        ControllerAction.CURSOR_SHOW -> KMR.strings.controller_action_cursor_show
        ControllerAction.PAGE_PREV -> KMR.strings.controller_action_page_prev
        ControllerAction.PAGE_NEXT -> KMR.strings.controller_action_page_next
        ControllerAction.CHAPTER_PREV -> KMR.strings.controller_action_chapter_prev
        ControllerAction.CHAPTER_NEXT -> KMR.strings.controller_action_chapter_next
        ControllerAction.READER_MENU_TOGGLE -> KMR.strings.controller_action_reader_menu_toggle
        ControllerAction.CURSOR_MOVE -> KMR.strings.controller_action_cursor_move
        ControllerAction.WORD_PREV -> KMR.strings.controller_action_word_prev
        ControllerAction.WORD_NEXT -> KMR.strings.controller_action_word_next
        ControllerAction.PARAGRAPH_PREV -> KMR.strings.controller_action_paragraph_prev
        ControllerAction.PARAGRAPH_NEXT -> KMR.strings.controller_action_paragraph_next
        ControllerAction.LOOKUP_TOGGLE -> KMR.strings.controller_action_lookup_toggle
        ControllerAction.CURSOR_HIDE -> KMR.strings.controller_action_cursor_hide
        ControllerAction.CURSOR_MOVE_AND_RELOOKUP -> KMR.strings.controller_action_cursor_move_and_relookup
        ControllerAction.POPUP_SCROLL_UP -> KMR.strings.controller_action_popup_scroll_up
        ControllerAction.POPUP_SCROLL_DOWN -> KMR.strings.controller_action_popup_scroll_down
        ControllerAction.ENTRY_PREV -> KMR.strings.controller_action_entry_prev
        ControllerAction.ENTRY_NEXT -> KMR.strings.controller_action_entry_next
        ControllerAction.DEFINITION_NEXT -> KMR.strings.controller_action_definition_next
        ControllerAction.DEFINITION_PREV -> KMR.strings.controller_action_definition_prev
        ControllerAction.POPUP_BACK_OR_CLOSE -> KMR.strings.controller_action_popup_back_or_close
        ControllerAction.POPUP_CLOSE -> KMR.strings.controller_action_popup_close
        ControllerAction.ANKI_ADD -> KMR.strings.controller_action_anki_add
        ControllerAction.DEF_CURSOR_ENTER -> KMR.strings.controller_action_def_cursor_enter
        ControllerAction.DEF_CURSOR_MOVE -> KMR.strings.controller_action_def_cursor_move
        ControllerAction.DEF_WORD_PREV -> KMR.strings.controller_action_def_word_prev
        ControllerAction.DEF_WORD_NEXT -> KMR.strings.controller_action_def_word_next
        ControllerAction.DEF_LOOKUP_RECURSIVE -> KMR.strings.controller_action_def_lookup_recursive
        ControllerAction.DEF_CURSOR_EXIT -> KMR.strings.controller_action_def_cursor_exit
        ControllerAction.DEF_SELECTION_TOGGLE -> KMR.strings.controller_action_def_selection_toggle
        ControllerAction.DEF_SELECTION_EXTEND -> KMR.strings.controller_action_def_selection_extend
        ControllerAction.DEF_SELECTION_CONFIRM_ANKI -> KMR.strings.controller_action_def_selection_confirm_anki
        ControllerAction.DEF_SELECTION_CANCEL -> KMR.strings.controller_action_def_selection_cancel
        ControllerAction.PLAYER_PLAY_PAUSE -> KMR.strings.controller_action_player_play_pause
        ControllerAction.SUBTITLE_PREV -> KMR.strings.controller_action_subtitle_prev
        ControllerAction.SUBTITLE_NEXT -> KMR.strings.controller_action_subtitle_next
        ControllerAction.SUBTITLE_REPLAY -> KMR.strings.controller_action_subtitle_replay
        ControllerAction.SEEK_BACKWARD -> KMR.strings.controller_action_seek_backward
        ControllerAction.SEEK_FORWARD -> KMR.strings.controller_action_seek_forward
        ControllerAction.PLAYER_CURSOR_SHOW -> KMR.strings.controller_action_player_cursor_show
        ControllerAction.PLAYER_CLOSE_AND_RESUME -> KMR.strings.controller_action_player_close_and_resume
    }
