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

    /**
     * Serialized [ControllerBindings]. Empty means "all defaults". (v1 stored one table shared by
     * every screen; it is ignored rather than guessed into per-context bindings.)
     */
    fun bindings() = preferenceStore.getString("pref_controller_bindings_v2", "")

    /** Place a freshly shown cursor where the reader probably is, based on reading speed. */
    fun cursorStartsAtReadingPosition() =
        preferenceStore.getBoolean("pref_controller_cursor_reading_position", true)

    /** While the popup is open, moving the cursor immediately looks up the new position. */
    fun lookupWhileMoving() = preferenceStore.getBoolean("pref_controller_lookup_while_moving", true)

    /** Moving the cursor past the first/last character turns the page (readers only). */
    fun cursorTurnsPages() = preferenceStore.getBoolean("pref_controller_cursor_turns_pages", true)

    /**
     * The cursor covers the whole word under it instead of one character. In text without spaces
     * (Japanese, Chinese) the word is the dictionary match, so every move costs a lookup.
     */
    fun cursorSpansWord() = preferenceStore.getBoolean("pref_controller_cursor_spans_word", false)

    /** How far one controller scroll moves a dictionary popup, in percent of its visible height. */
    fun popupScrollPercent() = preferenceStore.getInt("pref_controller_popup_scroll_percent", 75)

    /** How the cursor is drawn: one of [CURSOR_STYLE_BOX], [CURSOR_STYLE_UNDERLINE], [CURSOR_STYLE_HIGHLIGHT]. */
    fun cursorStyle() = preferenceStore.getString("pref_controller_cursor_style", CURSOR_STYLE_BOX)

    /**
     * Reading speed used when no statistics exist yet, in characters per hour.
     * Stored as a multiple of [READING_SPEED_STEP] for the settings slider.
     */
    fun fallbackReadingSpeedSteps() =
        preferenceStore.getInt("pref_controller_fallback_reading_speed_steps", DEFAULT_READING_SPEED_STEPS)

    fun fallbackReadingSpeed(): Int = fallbackReadingSpeedSteps().get().coerceAtLeast(1) * READING_SPEED_STEP

    fun saveBindings(bindings: ControllerBindings) {
        bindings().set(bindings.serialize())
    }

    companion object {
        const val CURSOR_STYLE_BOX = "box"
        const val CURSOR_STYLE_UNDERLINE = "underline"
        const val CURSOR_STYLE_HIGHLIGHT = "highlight"

        val POPUP_SCROLL_PERCENT_RANGE = 25..100

        const val READING_SPEED_STEP = 500
        const val DEFAULT_READING_SPEED_STEPS = 16 // 8000 characters per hour
        val READING_SPEED_STEP_RANGE = 2..80
    }
}

/** One (context, action) cell of the binding table. */
data class BindingSlot(val context: ControllerContext, val action: ControllerAction)

/**
 * Immutable (context, action) -> key codes table. Every valid slot is present; an empty list means
 * the action is unbound in that context. A key is unique within a context but can be reused freely
 * across contexts.
 */
data class ControllerBindings(val keys: Map<BindingSlot, List<Int>>) {

    /** Reverse lookup per context; first binding wins when a key is (mis)configured twice. */
    private val byKey: Map<ControllerContext, Map<Int, ControllerAction>> =
        ControllerContext.entries.associateWith { context ->
            buildMap {
                ControllerAction.availableIn(context).forEach { action ->
                    keysFor(context, action).forEach { code -> putIfAbsent(code, action) }
                }
            }
        }

    fun actionFor(context: ControllerContext, keyCode: Int): ControllerAction? = byKey[context]?.get(keyCode)

    fun keysFor(context: ControllerContext, action: ControllerAction): List<Int> =
        keys[BindingSlot(context, action)].orEmpty()

    /** Binds [keyCode] to [action] in [context], removing it from other actions of that context. */
    fun withKey(context: ControllerContext, action: ControllerAction, keyCode: Int): ControllerBindings =
        ControllerBindings(
            keys.mapValues { (slot, list) ->
                when {
                    slot.context != context -> list
                    slot.action == action -> list.filter { it != keyCode } + keyCode
                    else -> list.filter { it != keyCode }
                }
            },
        )

    fun withoutKey(context: ControllerContext, action: ControllerAction, keyCode: Int): ControllerBindings =
        ControllerBindings(keys + (BindingSlot(context, action) to keysFor(context, action).filter { it != keyCode }))

    fun reset(context: ControllerContext, action: ControllerAction): ControllerBindings {
        var result = ControllerBindings(keys + (BindingSlot(context, action) to emptyList()))
        action.defaultKeys(context).forEach { result = result.withKey(context, action, it) }
        return result
    }

    /** Restores the defaults of every action in [context]. */
    fun resetContext(context: ControllerContext): ControllerBindings = ControllerBindings(
        keys.mapValues { (slot, list) -> if (slot.context == context) slot.action.defaultKeys(context) else list },
    )

    fun serialize(): String = keys.entries
        .sortedWith(compareBy({ it.key.context.ordinal }, { it.key.action.ordinal }))
        .joinToString(ENTRY_SEPARATOR) { (slot, list) ->
            slot.context.name + CONTEXT_SEPARATOR + slot.action.name + NAME_SEPARATOR + list.joinToString(KEY_SEPARATOR)
        }

    companion object {
        private const val ENTRY_SEPARATOR = "|"
        private const val CONTEXT_SEPARATOR = "."
        private const val NAME_SEPARATOR = ":"
        private const val KEY_SEPARATOR = ","

        val SLOTS: List<BindingSlot> = ControllerContext.entries.flatMap { context ->
            ControllerAction.availableIn(context).map { BindingSlot(context, it) }
        }

        val DEFAULT = ControllerBindings(SLOTS.associateWith { it.action.defaultKeys(it.context) })

        /**
         * Parses the stored format `CONTEXT.ACTION:1,2|CONTEXT.OTHER:3`. Unknown or invalid slots
         * are ignored, and slots missing from the stored value (e.g. added in a later version) fall
         * back to their defaults, unless a default key is already used in that context.
         */
        fun parse(value: String): ControllerBindings {
            if (value.isBlank()) return DEFAULT
            val stored = mutableMapOf<BindingSlot, List<Int>>()
            value.split(ENTRY_SEPARATOR).forEach { entry ->
                val name = entry.substringBefore(NAME_SEPARATOR)
                val context = ControllerContext.entries
                    .firstOrNull { it.name == name.substringBefore(CONTEXT_SEPARATOR) } ?: return@forEach
                val action = ControllerAction.entries
                    .firstOrNull { it.name == name.substringAfter(CONTEXT_SEPARATOR, "") } ?: return@forEach
                if (context !in action.contexts) return@forEach
                stored[BindingSlot(context, action)] = entry.substringAfter(NAME_SEPARATOR, "")
                    .split(KEY_SEPARATOR)
                    .mapNotNull { it.trim().toIntOrNull() }
                    .distinct()
            }
            val used = stored.entries.groupBy({ it.key.context }, { it.value }).mapValues { it.value.flatten().toSet() }
            return ControllerBindings(
                SLOTS.associateWith { slot ->
                    stored[slot] ?: slot.action.defaultKeys(slot.context)
                        .filter { it !in used[slot.context].orEmpty() }
                },
            )
        }
    }
}
