package eu.kanade.tachiyomi.ui.controller

import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum

enum class CursorStyle { HIGHLIGHT, UNDERLINE, BOX }

enum class CursorStart { ESTIMATED, FIRST_CHARACTER, MIDDLE_CHARACTER }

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
    fun fallbackCharsPerHour() = preferenceStore.getInt("pref_controller_fallback_chars_per_hour", 6000)

    fun lookupWhileMoving() = preferenceStore.getBoolean("pref_controller_lookup_while_moving", true)

    fun popupScrollPercent() = preferenceStore.getInt("pref_controller_popup_scroll_percent", 75)

    fun holdMs() = preferenceStore.getInt("pref_controller_hold_ms", 400)

    fun holdFireOn() = preferenceStore.getEnum("pref_controller_hold_fire_on", HoldFireOn.THRESHOLD)

    /** Only the situations the user edited; [DefaultBindings] covers the rest. */
    fun bindings() = preferenceStore.getObjectFromString<ControllerBindings>(
        key = "pref_controller_bindings",
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { runCatching { Json.decodeFromString<ControllerBindings>(it) }.getOrDefault(emptyMap()) },
    )
}
