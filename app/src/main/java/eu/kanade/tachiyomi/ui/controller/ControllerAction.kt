package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent

/**
 * Actions that an external controller, gamepad, page-turner or keyboard can trigger in the
 * novel reader, the manga reader and the anime player.
 *
 * Cursor directions are spatial: they follow the writing direction of the text under the cursor,
 * so "down" walks along a vertical (tategaki) line while "right" walks along a horizontal one.
 */
enum class ControllerAction(
    val title: String,
    val description: String,
    /** Whether holding the key keeps firing the action. */
    val repeatable: Boolean,
    val defaultKeys: List<Int>,
) {
    CURSOR_UP(
        title = "Cursor up",
        description = "Previous character in vertical text, previous line in horizontal text",
        repeatable = true,
        defaultKeys = listOf(KeyEvent.KEYCODE_DPAD_UP),
    ),
    CURSOR_DOWN(
        title = "Cursor down",
        description = "Next character in vertical text, next line in horizontal text",
        repeatable = true,
        defaultKeys = listOf(KeyEvent.KEYCODE_DPAD_DOWN),
    ),
    CURSOR_LEFT(
        title = "Cursor left",
        description = "Next line in vertical text, previous character in horizontal text",
        repeatable = true,
        defaultKeys = listOf(KeyEvent.KEYCODE_DPAD_LEFT),
    ),
    CURSOR_RIGHT(
        title = "Cursor right",
        description = "Previous line in vertical text, next character in horizontal text",
        repeatable = true,
        defaultKeys = listOf(KeyEvent.KEYCODE_DPAD_RIGHT),
    ),
    NEXT_WORD(
        title = "Next word",
        description = "Jump past the word under the cursor (uses the dictionary match length)",
        repeatable = true,
        defaultKeys = listOf(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_TAB),
    ),
    PREVIOUS_WORD(
        title = "Previous word",
        description = "Jump back to the start of the previous word",
        repeatable = true,
        defaultKeys = listOf(KeyEvent.KEYCODE_BUTTON_Y),
    ),
    LOOKUP(
        title = "Look up",
        description = "Show the cursor at your estimated reading position, or look up the word under it",
        repeatable = false,
        defaultKeys = listOf(
            KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
        ),
    ),
    CLOSE(
        title = "Close",
        description = "Close the dictionary popup, then hide the cursor",
        repeatable = false,
        defaultKeys = listOf(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE),
    ),
    POPUP_NEXT_ENTRY(
        title = "Next dictionary entry",
        description = "Scroll the popup to the next entry",
        repeatable = true,
        defaultKeys = listOf(KeyEvent.KEYCODE_BUTTON_R2),
    ),
    POPUP_PREVIOUS_ENTRY(
        title = "Previous dictionary entry",
        description = "Scroll the popup to the previous entry",
        repeatable = true,
        defaultKeys = listOf(KeyEvent.KEYCODE_BUTTON_L2),
    ),
    MINE(
        title = "Add to Anki",
        description = "Create an Anki card from the entry at the top of the popup",
        repeatable = false,
        defaultKeys = listOf(KeyEvent.KEYCODE_BUTTON_SELECT),
    ),
    NEXT_PAGE(
        title = "Next page",
        description = "Next page (reader) or next subtitle (player)",
        repeatable = true,
        defaultKeys = listOf(KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_PAGE_DOWN),
    ),
    PREVIOUS_PAGE(
        title = "Previous page",
        description = "Previous page (reader) or previous subtitle (player)",
        repeatable = true,
        defaultKeys = listOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_PAGE_UP),
    ),
    TOGGLE_MENU(
        title = "Toggle menu",
        description = "Show or hide the reader menu / player controls",
        repeatable = false,
        defaultKeys = listOf(KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU),
    ),
    ;

    val isCursorMove: Boolean
        get() = this == CURSOR_UP || this == CURSOR_DOWN || this == CURSOR_LEFT || this == CURSOR_RIGHT ||
            this == NEXT_WORD || this == PREVIOUS_WORD
}

/** Keys that must never be captured because the system or the activity relies on them. */
internal val RESERVED_KEY_CODES = setOf(
    KeyEvent.KEYCODE_BACK,
    KeyEvent.KEYCODE_HOME,
    KeyEvent.KEYCODE_POWER,
    KeyEvent.KEYCODE_APP_SWITCH,
    KeyEvent.KEYCODE_UNKNOWN,
)

/** Human readable label for an Android key code, e.g. `KEYCODE_BUTTON_A` -> `Button A`. */
fun keyCodeLabel(keyCode: Int): String {
    val raw = KeyEvent.keyCodeToString(keyCode)
    if (!raw.startsWith("KEYCODE_")) return "Key $keyCode"
    return raw.removePrefix("KEYCODE_")
        .split('_')
        .joinToString(" ") { part ->
            when (part) {
                "DPAD" -> "D-pad"
                "BUTTON" -> "Button"
                "NUMPAD" -> "Numpad"
                else -> if (part.length <= 2) part else part.lowercase().replaceFirstChar { it.uppercase() }
            }
        }
}
