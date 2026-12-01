package eu.kanade.tachiyomi.ui.controller

import tachiyomi.core.common.preference.PreferenceStore

/**
 * Settings for controller / gamepad / keyboard driven reading and dictionary lookups.
 * Shared by the novel reader, the manga reader and the anime player.
 */
class ControllerPreferences(
    private val preferenceStore: PreferenceStore,
) {
    /** Master switch. Off by default so existing D-pad / keyboard page turning is unchanged. */
    fun enabled() = preferenceStore.getBoolean("pref_controller_enabled", false)

    /** Serialized [ControllerBindings]. Empty means "all defaults". */
    fun bindings() = preferenceStore.getString("pref_controller_bindings", "")

    /** Place a freshly shown cursor where the reader probably is, based on reading speed. */
    fun cursorStartsAtReadingPosition() =
        preferenceStore.getBoolean("pref_controller_cursor_reading_position", true)

    /** While the popup is open, moving the cursor immediately looks up the new position. */
    fun lookupWhileMoving() = preferenceStore.getBoolean("pref_controller_lookup_while_moving", true)

    /** Moving the cursor past the first/last character turns the page (readers only). */
    fun cursorTurnsPages() = preferenceStore.getBoolean("pref_controller_cursor_turns_pages", true)

    /**
     * Reading speed used when no statistics exist yet, in characters per hour.
     * Stored as a multiple of [READING_SPEED_STEP] for the settings slider.
     */
    fun fallbackReadingSpeedSteps() =
        preferenceStore.getInt("pref_controller_fallback_reading_speed_steps", DEFAULT_READING_SPEED_STEPS)

    fun fallbackReadingSpeed(): Int = fallbackReadingSpeedSteps().get().coerceAtLeast(1) * READING_SPEED_STEP

    fun currentBindings(): ControllerBindings = ControllerBindings.parse(bindings().get())

    fun saveBindings(bindings: ControllerBindings) {
        bindings().set(bindings.serialize())
    }

    companion object {
        const val READING_SPEED_STEP = 500
        const val DEFAULT_READING_SPEED_STEPS = 16 // 8000 characters per hour
        val READING_SPEED_STEP_RANGE = 2..80
    }
}

/**
 * Immutable action -> key codes table. Every action is always present; an empty list means the
 * action is unbound.
 */
data class ControllerBindings(val keys: Map<ControllerAction, List<Int>>) {

    /** Reverse lookup, first binding wins when a key is (mis)configured twice. */
    private val byKey: Map<Int, ControllerAction> = buildMap {
        ControllerAction.entries.forEach { action ->
            keysFor(action).forEach { code -> putIfAbsent(code, action) }
        }
    }

    fun actionFor(keyCode: Int): ControllerAction? = byKey[keyCode]

    fun keysFor(action: ControllerAction): List<Int> = keys[action].orEmpty()

    /** Binds [keyCode] to [action], removing it from any other action. */
    fun withKey(action: ControllerAction, keyCode: Int): ControllerBindings = ControllerBindings(
        ControllerAction.entries.associateWith { current ->
            val list = keysFor(current).filter { it != keyCode }
            if (current == action) list + keyCode else list
        },
    )

    fun withoutKey(action: ControllerAction, keyCode: Int): ControllerBindings = ControllerBindings(
        keys + (action to keysFor(action).filter { it != keyCode }),
    )

    fun reset(action: ControllerAction): ControllerBindings {
        var result = ControllerBindings(keys + (action to emptyList()))
        action.defaultKeys.forEach { result = result.withKey(action, it) }
        return result
    }

    fun serialize(): String = ControllerAction.entries.joinToString(ENTRY_SEPARATOR) { action ->
        action.name + NAME_SEPARATOR + keysFor(action).joinToString(KEY_SEPARATOR)
    }

    companion object {
        private const val ENTRY_SEPARATOR = "|"
        private const val NAME_SEPARATOR = ":"
        private const val KEY_SEPARATOR = ","

        val DEFAULT = ControllerBindings(ControllerAction.entries.associateWith { it.defaultKeys })

        /**
         * Parses the stored format `ACTION:1,2|OTHER:3`. Unknown actions are ignored and actions
         * missing from the stored value (e.g. added in a later version) fall back to defaults,
         * unless one of their default keys is already used by another action.
         */
        fun parse(value: String): ControllerBindings {
            if (value.isBlank()) return DEFAULT
            val stored = mutableMapOf<ControllerAction, List<Int>>()
            value.split(ENTRY_SEPARATOR).forEach { entry ->
                val name = entry.substringBefore(NAME_SEPARATOR)
                val action = ControllerAction.entries.firstOrNull { it.name == name } ?: return@forEach
                stored[action] = entry.substringAfter(NAME_SEPARATOR, "")
                    .split(KEY_SEPARATOR)
                    .mapNotNull { it.trim().toIntOrNull() }
                    .distinct()
            }
            val used = stored.values.flatten().toSet()
            return ControllerBindings(
                ControllerAction.entries.associateWith { action ->
                    stored[action] ?: action.defaultKeys.filter { it !in used }
                },
            )
        }
    }
}
