package tachiyomi.domain.library.service

import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.TriState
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

    fun compactListeningHintShown() = preferenceStore.getBoolean("compact_listening_hint_shown", false)

    fun listeningBarPosition() = preferenceStore.getInt("listening_bar_position", 1)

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

    fun lastUsedCategory() = preferenceStore.getInt("last_used_novel_category", 0)

    fun downloadedBookFolder(novelId: Long) = preferenceStore.getString("novel_downloaded_book_folder_$novelId", "")

    fun sortMode() = preferenceStore.getString("pref_novel_library_sort_mode", "DateAdded")

    fun sortDescending() = preferenceStore.getBoolean("pref_novel_library_sort_descending", true)

    fun categorySortMode(categoryId: String) =
        preferenceStore.getString("pref_novel_category_sort_mode_$categoryId", "")

    fun categorySortDescending(categoryId: String) =
        preferenceStore.getBoolean("pref_novel_category_sort_descending_$categoryId", true)

    fun filterDownloaded() = preferenceStore.getEnum("pref_novel_filter_downloaded", TriState.DISABLED)

    fun filterUnread() = preferenceStore.getEnum("pref_novel_filter_unread", TriState.DISABLED)

    fun filterStarted() = preferenceStore.getEnum("pref_novel_filter_started", TriState.DISABLED)

    fun filterBookmarked() = preferenceStore.getEnum("pref_novel_filter_bookmarked", TriState.DISABLED)

    fun filterCompleted() = preferenceStore.getEnum("pref_novel_filter_completed", TriState.DISABLED)

    fun filterLocal() = preferenceStore.getEnum("pref_novel_filter_local", TriState.DISABLED)

    fun jsonMigrated() = preferenceStore.getBoolean("novel_json_migrated", false)

    fun sidecarsFolded() = preferenceStore.getBoolean("novel_sidecars_folded", false)

    fun openSingleVolumeDirectly() = preferenceStore.getBoolean("pref_novel_open_single_volume_directly", false)

    fun showContinueReadingButton() = preferenceStore.getBoolean("display_novel_continue_reading_button", false)

    fun downloadBadge() = preferenceStore.getBoolean("display_novel_download_badge", true)

    fun unreadBadge() = preferenceStore.getBoolean("display_novel_unread_badge", true)

    fun localBadge() = preferenceStore.getBoolean("display_novel_local_badge", true)

    fun languageBadge() = preferenceStore.getBoolean("display_novel_language_badge", true)

    fun progressBadge() = preferenceStore.getBoolean("display_novel_progress_badge", true)

    companion object {
        const val NOVEL_DEFAULT_CATEGORY_PREF_KEY = "novel_default_category"
    }
}
