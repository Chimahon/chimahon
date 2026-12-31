package eu.kanade.presentation.more.settings.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import eu.kanade.presentation.more.settings.Preference
import tachiyomi.i18n.kmk.KMR

/**
 * Per-profile Anki field update behavior when updating an existing card
 * (Skip / Prepend / Append / Fill if empty / Overwrite if available / Overwrite).
 * Preference widgets are shared from [SettingsDictionaryScreen].
 */
object SettingsAnkiFieldOverwriteScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = KMR.strings.pref_anki_field_update_behavior

    @Composable
    override fun getPreferences(): List<Preference> =
        SettingsDictionaryScreen.fieldOverwritePreferences()
}
