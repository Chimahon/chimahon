package eu.kanade.presentation.more.settings.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.tachiyomi.ui.controller.ControllerPreferences
import eu.kanade.tachiyomi.ui.controller.CursorStart
import eu.kanade.tachiyomi.ui.controller.CursorStyle
import eu.kanade.tachiyomi.ui.controller.HoldFireOn
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableMap
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.text.NumberFormat

private val POPUP_SCROLL_PERCENT = 10..100 step 5
private val HOLD_RANGE_MS = 200..1_000 step 50
private val READING_SPEED_CHARS_PER_HOUR = 1_000..30_000 step 1_000

// Compose counts only the selectable positions between the endpoints.
private val IntProgression.sliderSteps get() = count() - 2

object SettingsControllerScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = KMR.strings.pref_category_controller

    @Composable
    override fun getPreferences(): List<Preference> {
        val preferences = remember { Injekt.get<ControllerPreferences>() }
        val enabled by preferences.enabled().collectAsState()
        return listOf(
            Preference.PreferenceItem.SwitchPreference(
                preference = preferences.enabled(),
                title = stringResource(KMR.strings.pref_controller_enabled),
                subtitle = stringResource(KMR.strings.pref_controller_enabled_summary),
            ),
            cursorGroup(preferences, enabled),
            buttonGroup(preferences, enabled),
        )
    }

    @Composable
    private fun buttonGroup(preferences: ControllerPreferences, enabled: Boolean): Preference.PreferenceGroup {
        val navigator = LocalNavigator.currentOrThrow
        val scrollPercent by preferences.popupScrollPercent().collectAsState()
        val holdMs by preferences.holdMs().collectAsState()
        val percentFormat = remember { NumberFormat.getPercentInstance() }
        return Preference.PreferenceGroup(
            title = stringResource(KMR.strings.pref_controller_popup),
            enabled = enabled,
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(KMR.strings.pref_controller_bindings),
                    subtitle = stringResource(KMR.strings.pref_controller_bindings_summary),
                    onClick = { navigator.push(SettingsControllerBindingsScreen()) },
                ),
                Preference.PreferenceItem.SliderPreference(
                    value = scrollPercent,
                    title = stringResource(KMR.strings.pref_controller_popup_scroll),
                    subtitle = stringResource(KMR.strings.pref_controller_popup_scroll_summary),
                    valueString = percentFormat.format(scrollPercent / 100f),
                    valueRange = POPUP_SCROLL_PERCENT,
                    steps = POPUP_SCROLL_PERCENT.sliderSteps,
                    onValueChanged = { preferences.popupScrollPercent().set(it) },
                ),
                Preference.PreferenceItem.SliderPreference(
                    value = holdMs,
                    title = stringResource(KMR.strings.pref_controller_hold_ms),
                    valueString = stringResource(MR.strings.pref_flash_duration_summary, holdMs),
                    valueRange = HOLD_RANGE_MS,
                    steps = HOLD_RANGE_MS.sliderSteps,
                    onValueChanged = { preferences.holdMs().set(it) },
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = preferences.holdFireOn(),
                    entries = HoldFireOn.entries.associateWith { stringResource(it.titleRes) }.toImmutableMap(),
                    title = stringResource(KMR.strings.pref_controller_hold_fire_on),
                ),
            ),
        )
    }

    @Composable
    private fun cursorGroup(preferences: ControllerPreferences, enabled: Boolean): Preference.PreferenceGroup {
        val start by preferences.cursorStart().collectAsState()
        val charsPerHour by preferences.fallbackCharsPerHour().collectAsState()
        return Preference.PreferenceGroup(
            title = stringResource(KMR.strings.controller_situation_lookup_cursor),
            enabled = enabled,
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.ListPreference(
                    preference = preferences.cursorStyle(),
                    entries = CursorStyle.entries.associateWith { stringResource(it.titleRes) }.toImmutableMap(),
                    title = stringResource(KMR.strings.pref_controller_cursor_style),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = preferences.cursorWholeWord(),
                    title = stringResource(KMR.strings.pref_controller_cursor_whole_word),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = preferences.markBoxes(),
                    title = stringResource(KMR.strings.pref_controller_mark_boxes),
                    subtitle = stringResource(KMR.strings.pref_controller_mark_boxes_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = preferences.cursorTurnsPages(),
                    title = stringResource(KMR.strings.pref_controller_cursor_turns_pages),
                    subtitle = stringResource(KMR.strings.pref_controller_cursor_turns_pages_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = preferences.lookupWhileMoving(),
                    title = stringResource(KMR.strings.pref_controller_lookup_while_moving),
                    subtitle = stringResource(KMR.strings.pref_controller_lookup_while_moving_summary),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = preferences.cursorStart(),
                    entries = CursorStart.entries.associateWith { stringResource(it.titleRes) }.toImmutableMap(),
                    title = stringResource(KMR.strings.pref_controller_start),
                ),
                Preference.PreferenceItem.SliderPreference(
                    value = charsPerHour,
                    title = stringResource(KMR.strings.novel_stats_reading_speed),
                    subtitle = stringResource(KMR.strings.pref_controller_fallback_speed_summary),
                    valueRange = READING_SPEED_CHARS_PER_HOUR,
                    steps = READING_SPEED_CHARS_PER_HOUR.sliderSteps,
                    enabled = start == CursorStart.ESTIMATED,
                    onValueChanged = { preferences.fallbackCharsPerHour().set(it) },
                ),
            ),
        )
    }
}
