package eu.kanade.presentation.more.settings.screen

import android.os.SystemClock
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
import eu.kanade.tachiyomi.ui.controller.Situation
import eu.kanade.tachiyomi.ui.controller.Trigger
import eu.kanade.tachiyomi.ui.controller.TriggerType
import eu.kanade.tachiyomi.ui.controller.actions
import eu.kanade.tachiyomi.ui.controller.inherited
import eu.kanade.tachiyomi.ui.controller.meets
import eu.kanade.tachiyomi.ui.controller.of
import eu.kanade.tachiyomi.ui.controller.ownActions
import eu.kanade.tachiyomi.ui.controller.waitingButtons
import eu.kanade.tachiyomi.ui.controller.with
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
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
                            Text(stringResource(MR.strings.player_reset_all))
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
                            text = { Text(stringResource(it.titleRes)) },
                            unselectedContentColor = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                LazyColumn(state = key(situation) { rememberLazyListState() }) {
                    val waiting = bindings.waitingButtons(situation).joinToString(transform = ::buttonName)
                    if (waiting.isNotEmpty()) {
                        item { InfoWidget(stringResource(KMR.strings.pref_controller_waits, waiting)) }
                    }
                    situation.actions().forEach { (from, actions) ->
                        // The same buttons do different things in the reader and in the player.
                        val sections = if (from == Situation.READER_PLAYER && situation.host == null) {
                            actions.groupBy { it.host?.titleRes }
                        } else {
                            mapOf(from.titleRes.takeIf { from != situation } to actions)
                        }
                        sections.forEach { (title, actions) ->
                            if (title != null) item { PreferenceGroupHeader(stringResource(title)) }
                            items(actions) { action ->
                                TextPreferenceWidget(
                                    title = stringResource(action.titleRes),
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
                                    modifier = Modifier.padding(MaterialTheme.padding.medium),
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

private enum class Mode(val titleRes: StringResource) {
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
    val chosen = when (mode) {
        Mode.INHERIT -> bindings.inherited(situation, action)
        Mode.OVERRIDE -> Trigger(inputs, type, current?.holdMs, current?.fireOn)
        Mode.DISABLED -> null
    }
    val focus = remember { FocusRequester() }
    val openedAt = remember { SystemClock.uptimeMillis() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(action.titleRes)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.mediumSmall),
                modifier = Modifier.onPreviewKeyEvent {
                    val event = it.nativeKeyEvent
                    if (mode != Mode.OVERRIDE || event.isSystem) return@onPreviewKeyEvent false
                    // After a touch, Android only sends the release of the first D-pad press. The button that
                    // opened this comes up here too.
                    val released = event.action == KeyEvent.ACTION_UP && event.downTime >= openedAt
                    val full = action.directional && pressed.size == Direction.entries.size
                    if (released && event.keyCode !in pressed && !full) pressed = pressed + event.keyCode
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
                            Text(stringResource(it.titleRes), maxLines = 1)
                        }
                    }
                }
                if (mode == Mode.INHERIT) Text(bindings.describeInherited(situation, action))
                if (mode == Mode.OVERRIDE) {
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                        TriggerType.entries.filter { it != TriggerType.COMBO || !action.directional }.forEach {
                            FilterChip(
                                selected = it == type,
                                onClick = { type = it },
                                label = { Text(stringResource(it.titleRes)) },
                            )
                        }
                    }
                    Text(
                        text = chosen?.takeIf { inputs.isNotEmpty() }?.describe()
                            ?: stringResource(KMR.strings.pref_controller_not_set),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.focusRequester(focus).focusable(),
                    )
                    val hint = when {
                        action.directional -> Direction.entries.getOrNull(pressed.size)?.let {
                            stringResource(KMR.strings.pref_controller_press_direction, stringResource(it.titleRes))
                        }
                        type == TriggerType.COMBO -> stringResource(KMR.strings.pref_controller_press_combo)
                        else -> stringResource(KMR.strings.pref_controller_press_any)
                    }
                    if (hint != null) Text(hint)
                    if (pressed.isNotEmpty()) {
                        TextButton(onClick = { pressed = emptyList() }) {
                            Text(stringResource(KMR.strings.pref_controller_press_again))
                        }
                    }
                }
                val clash = own.keys.firstOrNull { other ->
                    val trigger = own[other] ?: bindings.inherited(situation, other)
                    other != action && other meets action && trigger != null && chosen?.clashesWith(trigger) == true
                }
                if (clash != null) {
                    Text(
                        stringResource(KMR.strings.pref_controller_clash, stringResource(clash.titleRes)),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val changed = when (mode) {
                        Mode.INHERIT -> own + (action to null)
                        Mode.OVERRIDE -> own + (action to chosen)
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
    val names = inputs.map(::buttonName)
    return when (type) {
        TriggerType.PRESS -> names.joinToString()
        TriggerType.COMBO -> names.joinToString(" + ")
        else -> "${names.joinToString()} (${stringResource(type.titleRes)})"
    }
}

/** Such as "Button A" on a gamepad and "A" on a keyboard. */
private fun buttonName(keyCode: Int) = KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_").split('_')
    .joinToString(" ") { it.lowercase().replaceFirstChar(Char::uppercase) }
