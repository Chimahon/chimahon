package eu.kanade.presentation.more.settings.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.tachiyomi.ui.controller.ControllerAction
import eu.kanade.tachiyomi.ui.controller.ControllerBindings
import eu.kanade.tachiyomi.ui.controller.ControllerPreferences
import eu.kanade.tachiyomi.ui.controller.RESERVED_KEY_CODES
import eu.kanade.tachiyomi.ui.controller.keyCodeLabel
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Settings for gamepads (e.g. 8BitDo Micro), Bluetooth page turners and keyboards: an on/off
 * switch, the lookup cursor behavior and a key binding editor that captures real key presses.
 */
object SettingsControllerScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes(): StringResource = KMR.strings.pref_category_controller

    @Composable
    override fun getPreferences(): List<Preference> {
        val preferences = remember { Injekt.get<ControllerPreferences>() }
        val enabled by preferences.enabled().collectAsState()
        val speedSteps by preferences.fallbackReadingSpeedSteps().collectAsState()

        return listOf(
            Preference.PreferenceGroup(
                title = "General",
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.enabled(),
                        title = "Controller and keyboard actions",
                        subtitle = "Use the bindings below in the novel reader, manga reader (OCR) and player " +
                            "(subtitles). Bound keys replace their default action, e.g. the D-pad moves the " +
                            "lookup cursor instead of turning pages while text is on screen.",
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.cursorStartsAtReadingPosition(),
                        title = "Start cursor at reading position",
                        subtitle = "Place the cursor where you probably are, from your reading speed and the " +
                            "time spent on the page. In the player, from how far the subtitle has been spoken.",
                        enabled = enabled,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.lookupWhileMoving(),
                        title = "Look up while moving",
                        subtitle = "While the dictionary popup is open, moving the cursor looks up the new position",
                        enabled = enabled,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.cursorTurnsPages(),
                        title = "Cursor turns pages",
                        subtitle = "Moving past the first or last character turns the page",
                        enabled = enabled,
                    ),
                    Preference.PreferenceItem.SliderPreference(
                        value = speedSteps,
                        valueRange = ControllerPreferences.READING_SPEED_STEP_RANGE,
                        title = "Fallback reading speed",
                        subtitle = "Used until reading statistics exist",
                        valueString = "${speedSteps * ControllerPreferences.READING_SPEED_STEP} characters/hour",
                        enabled = enabled,
                        onValueChanged = { preferences.fallbackReadingSpeedSteps().set(it) },
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = "Key bindings",
                enabled = enabled,
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.CustomPreference(title = "Key bindings") {
                        KeyBindingsEditor(preferences, enabled)
                    },
                ),
            ),
        )
    }
}

@Composable
private fun KeyBindingsEditor(preferences: ControllerPreferences, enabled: Boolean) {
    val raw by preferences.bindings().collectAsState()
    val bindings = remember(raw) { ControllerBindings.parse(raw) }
    var editing by remember { mutableStateOf<ControllerAction?>(null) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Tap an action, then press the buttons or keys to assign. Gamepads must be in " +
                "Android (D-input) or keyboard mode.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        ControllerAction.entries.forEach { action ->
            val keys = bindings.keysFor(action)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = enabled) { editing = action }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(action.title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    action.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = if (keys.isEmpty()) "Not bound" else keys.joinToString("  ·  ") { keyCodeLabel(it) },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (keys.isEmpty()) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        TextButton(
            onClick = { preferences.bindings().set("") },
            enabled = enabled,
            modifier = Modifier.padding(horizontal = 8.dp),
        ) {
            Text("Reset all bindings")
        }
    }

    editing?.let { action ->
        KeyCaptureDialog(
            action = action,
            bindings = bindings,
            onChange = preferences::saveBindings,
            onDismiss = { editing = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyCaptureDialog(
    action: ControllerAction,
    bindings: ControllerBindings,
    onChange: (ControllerBindings) -> Unit,
    onDismiss: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(action.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 72.dp)
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent { event ->
                            val code = event.nativeKeyEvent.keyCode
                            if (code in RESERVED_KEY_CODES) return@onPreviewKeyEvent false
                            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                                val previous = bindings.actionFor(code)
                                if (previous != action) {
                                    onChange(bindings.withKey(action, code))
                                    message = if (previous != null) {
                                        "${keyCodeLabel(code)} moved from \"${previous.title}\""
                                    } else {
                                        "Added ${keyCodeLabel(code)}"
                                    }
                                }
                            }
                            // Swallow both halves so the press never activates dialog buttons.
                            true
                        }
                        .focusable(),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = message ?: "Press a button or key… (Back to finish)",
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                val keys = bindings.keysFor(action)
                if (keys.isEmpty()) {
                    Text("Not bound", color = MaterialTheme.colorScheme.outline)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        keys.forEach { code ->
                            InputChip(
                                selected = false,
                                onClick = { onChange(bindings.withoutKey(action, code)) },
                                label = { Text(keyCodeLabel(code)) },
                                trailingIcon = {
                                    Icon(Icons.Outlined.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
        dismissButton = {
            TextButton(onClick = { onChange(bindings.reset(action)) }) { Text("Default") }
        },
    )
}
