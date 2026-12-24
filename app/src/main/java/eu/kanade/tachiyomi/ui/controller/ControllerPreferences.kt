package eu.kanade.tachiyomi.ui.controller

import dev.icerock.moko.resources.StringResource
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.i18n.kmk.KMR

private const val DEFAULT_CHARS_PER_HOUR = 6_000
private const val DEFAULT_POPUP_SCROLL_PERCENT = 75
private const val DEFAULT_HOLD_MS = 400

enum class CursorStyle(val titleRes: StringResource) {
    HIGHLIGHT(KMR.strings.pref_controller_cursor_highlight),
    UNDERLINE(KMR.strings.pref_controller_cursor_underline),
    BOX(KMR.strings.pref_controller_cursor_box),
}

enum class CursorStart(val titleRes: StringResource) {
    ESTIMATED(KMR.strings.pref_controller_start_estimated),
    FIRST_CHARACTER(KMR.strings.pref_controller_start_first),
    MIDDLE_CHARACTER(KMR.strings.pref_controller_start_middle),
}

class ControllerPreferences(private val preferenceStore: PreferenceStore) {

    /** Master switch. While off, no key reaches the controller code. */
    fun enabled() = preferenceStore.getBoolean("pref_controller_enabled", false)

    fun cursorStyle() = preferenceStore.getEnum("pref_controller_cursor_style", CursorStyle.HIGHLIGHT)

    fun cursorWholeWord() = preferenceStore.getBoolean("pref_controller_cursor_whole_word", false)

    /** Outlines the text boxes of a manga before and after the one with the cursor. */
    fun markBoxes() = preferenceStore.getBoolean("pref_controller_mark_boxes", false)

    fun cursorTurnsPages() = preferenceStore.getBoolean("pref_controller_cursor_turns_pages", true)

    fun cursorStart() = preferenceStore.getEnum("pref_controller_cursor_start", CursorStart.ESTIMATED)

    /** Reading speed for [CursorStart.ESTIMATED] until there are statistics to use. */
    fun fallbackCharsPerHour() =
        preferenceStore.getInt("pref_controller_fallback_chars_per_hour", DEFAULT_CHARS_PER_HOUR)

    fun lookupWhileMoving() = preferenceStore.getBoolean("pref_controller_lookup_while_moving", true)

    fun popupScrollPercent() =
        preferenceStore.getInt("pref_controller_popup_scroll_percent", DEFAULT_POPUP_SCROLL_PERCENT)

    fun holdMs() = preferenceStore.getInt("pref_controller_hold_ms", DEFAULT_HOLD_MS)

    fun holdFireOn() = preferenceStore.getEnum("pref_controller_hold_fire_on", HoldFireOn.THRESHOLD)

    /** Only the situations the user edited; [DefaultBindings] covers the rest. */
    fun bindings() = preferenceStore.getObjectFromString<ControllerBindings>(
        key = "pref_controller_bindings",
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { runCatching { Json.decodeFromString<ControllerBindings>(it) }.getOrDefault(emptyMap()) },
    )
}
