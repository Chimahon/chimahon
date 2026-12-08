package tachiyomi.domain.library.service

import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.domain.library.model.LibraryDisplayMode

enum class AutomaticListening { NEVER, ALWAYS, REMEMBER }

class NovelLibraryPreferences(
    private val preferenceStore: PreferenceStore,
) {

    fun displayMode() = preferenceStore.getObjectFromString(
        "pref_novel_display_mode_library",
        LibraryDisplayMode.default,
        LibraryDisplayMode.Serializer::serialize,
        LibraryDisplayMode.Serializer::deserialize,
    )

    fun portraitColumns() = preferenceStore.getInt("pref_novel_library_columns_portrait_key", 2)

    fun landscapeColumns() = preferenceStore.getInt("pref_novel_library_columns_landscape_key", 0)

    fun automaticListening() = preferenceStore.getEnum("novel_automatic_listening", AutomaticListening.NEVER)

    fun copyAudioFiles() = preferenceStore.getBoolean("copy_local_novel_audiobook_files", false)

    fun audioDefaultSpeed() = preferenceStore.getFloat("novel_audiobook_default_speed", 1f)

    fun audioSpeedPresets() = preferenceStore.getStringSet(
        "novel_listening_speed_presets",
        setOf("75", "100", "125", "150", "200"),
    )

    fun categoryTabs() = preferenceStore.getBoolean("display_novel_category_tabs", true)

    fun categoryNumberOfItems() = preferenceStore.getBoolean("display_novel_number_of_items", false)

    fun showHiddenCategories() = preferenceStore.getBoolean("hide_novel_hidden_categories", false)

    fun defaultCategory() = preferenceStore.getInt(NOVEL_DEFAULT_CATEGORY_PREF_KEY, -1)

    fun downloadedBookFolder(novelId: Long) = preferenceStore.getString("novel_downloaded_book_folder_$novelId", "")

    fun sortMode() = preferenceStore.getString("pref_novel_library_sort_mode", "DateAdded")

    fun sortDescending() = preferenceStore.getBoolean("pref_novel_library_sort_descending", true)

    fun jsonMigrated() = preferenceStore.getBoolean("novel_json_migrated", false)

    fun sidecarsFolded() = preferenceStore.getBoolean("novel_sidecars_folded", false)

    companion object {
        const val NOVEL_DEFAULT_CATEGORY_PREF_KEY = "novel_default_category"
    }
}
