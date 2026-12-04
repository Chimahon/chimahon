package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent

/**
 * Situations a key can be bound in. Each has its own bindings, so one key can mean different
 * things depending on what is on screen (e.g. A plays the video, but looks up the word under the
 * cursor once the cursor is shown).
 *
 * A key press is resolved through the active contexts, most specific first (see
 * [ControllerContext.overlays]); when the first match does not apply right now, the next active
 * context gets the key, and finally the app's default key handling.
 */
enum class ControllerContext(
    val title: String,
    val description: String,
) {
    DEFINITION_CURSOR(
        title = "Definition cursor",
        description = "While moving through a dictionary definition for a recursive lookup. Keys not " +
            "bound here use the dictionary popup bindings; the lookup cursor ones are ignored",
    ),
    POPUP(
        title = "Dictionary popup",
        description = "While a dictionary popup is open, in any reader or the player. Keys not bound " +
            "here use the lookup cursor bindings; the reader and player ones are ignored",
    ),
    TEXT_CURSOR(
        title = "Lookup cursor",
        description = "While the lookup cursor is shown over novel text, manga text or subtitles",
    ),
    NOVEL(
        title = "Novel reader",
        description = "Reading a novel, cursor hidden",
    ),
    MANGA(
        title = "Manga reader",
        description = "Reading manga, cursor hidden. Cursor actions use the OCR text",
    ),
    PLAYER(
        title = "Video player",
        description = "Watching a video, cursor hidden. Cursor actions use the subtitles",
    ),
    APP(
        title = "App navigation",
        description = "Library, browse, updates, settings and every other screen outside the readers",
    ),
    ;

    companion object {
        /** Contexts layered over a screen, most specific first. */
        val overlays = listOf(DEFINITION_CURSOR, POPUP, TEXT_CURSOR)
        val screens = listOf(NOVEL, MANGA, PLAYER, APP)
        val readers = setOf(NOVEL, MANGA, PLAYER)
    }
}

private val READERS = ControllerContext.readers
private val CURSORS = setOf(ControllerContext.TEXT_CURSOR, ControllerContext.DEFINITION_CURSOR)
private val POPUPS = setOf(ControllerContext.POPUP, ControllerContext.DEFINITION_CURSOR)

/**
 * Actions that an external controller, gamepad, page-turner or keyboard can trigger.
 *
 * Cursor directions are spatial: they follow the writing direction of the text under the cursor,
 * so "down" walks along a vertical (tategaki) line while "right" walks along a horizontal one.
 *
 * @param contexts where the action can be bound.
 * @param defaults default keys per context; contexts missing here start unbound.
 */
enum class ControllerAction(
    val title: String,
    val description: String,
    /** Whether holding the key keeps firing the action. */
    val repeatable: Boolean,
    val contexts: Set<ControllerContext>,
    val defaults: Map<ControllerContext, List<Int>> = emptyMap(),
) {
    // ── Cursor ────────────────────────────────────────────────────────────────
    CURSOR_UP(
        title = "Cursor up",
        description = "Previous character in vertical text, previous line in horizontal text",
        repeatable = true,
        contexts = READERS + CURSORS,
        defaults = (READERS + CURSORS).associateWith { listOf(KeyEvent.KEYCODE_DPAD_UP) },
    ),
    CURSOR_DOWN(
        title = "Cursor down",
        description = "Next character in vertical text, next line in horizontal text",
        repeatable = true,
        contexts = READERS + CURSORS,
        defaults = (READERS + CURSORS).associateWith { listOf(KeyEvent.KEYCODE_DPAD_DOWN) },
    ),
    CURSOR_LEFT(
        title = "Cursor left",
        description = "Next line in vertical text, previous character in horizontal text",
        repeatable = true,
        contexts = READERS + CURSORS,
        defaults = (READERS + CURSORS).associateWith { listOf(KeyEvent.KEYCODE_DPAD_LEFT) },
    ),
    CURSOR_RIGHT(
        title = "Cursor right",
        description = "Previous line in vertical text, next character in horizontal text",
        repeatable = true,
        contexts = READERS + CURSORS,
        defaults = (READERS + CURSORS).associateWith { listOf(KeyEvent.KEYCODE_DPAD_RIGHT) },
    ),
    NEXT_WORD(
        title = "Next word",
        description = "Jump past the word under the cursor (uses the dictionary match length)",
        repeatable = true,
        contexts = CURSORS,
        defaults = CURSORS.associateWith { listOf(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_TAB) },
    ),
    PREVIOUS_WORD(
        title = "Previous word",
        description = "Jump back to the start of the previous word",
        repeatable = true,
        contexts = CURSORS,
        defaults = CURSORS.associateWith { listOf(KeyEvent.KEYCODE_BUTTON_Y) },
    ),
    LOOKUP(
        title = "Look up",
        description = "Show the cursor at your estimated reading position, or look up the word under it. " +
            "In a definition, opens a recursive lookup",
        repeatable = false,
        contexts = READERS + CURSORS,
        defaults = mapOf(
            ControllerContext.NOVEL to ENTER_KEYS,
            ControllerContext.MANGA to ENTER_KEYS,
            ControllerContext.PLAYER to listOf(KeyEvent.KEYCODE_BUTTON_Y),
            ControllerContext.TEXT_CURSOR to ENTER_KEYS,
            ControllerContext.DEFINITION_CURSOR to ENTER_KEYS,
        ),
    ),
    CLOSE(
        title = "Close",
        description = "Hide the cursor, close every dictionary popup, or leave the definition cursor",
        repeatable = false,
        contexts = setOf(ControllerContext.TEXT_CURSOR, ControllerContext.POPUP, ControllerContext.DEFINITION_CURSOR),
        defaults = mapOf(
            ControllerContext.TEXT_CURSOR to listOf(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE),
            ControllerContext.POPUP to listOf(KeyEvent.KEYCODE_ESCAPE),
            ControllerContext.DEFINITION_CURSOR to listOf(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE),
        ),
    ),

    // ── Dictionary popup ──────────────────────────────────────────────────────
    POPUP_BACK(
        title = "Back",
        description = "Go back to the previous recursive lookup, or close the popup",
        repeatable = false,
        contexts = POPUPS,
        defaults = mapOf(ControllerContext.POPUP to listOf(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_DEL)),
    ),
    BROWSE_DEFINITION(
        title = "Definition cursor",
        description = "Move a cursor through the definitions to look up words inside them. Press again to leave",
        repeatable = false,
        contexts = POPUPS,
        defaults = POPUPS.associateWith { listOf(KeyEvent.KEYCODE_BUTTON_START) },
    ),
    POPUP_SCROLL_DOWN(
        title = "Scroll down",
        description = "Scroll the popup down by the configured part of its height",
        repeatable = true,
        contexts = POPUPS,
        defaults = POPUPS.associateWith { listOf(KeyEvent.KEYCODE_BUTTON_R1) },
    ),
    POPUP_SCROLL_UP(
        title = "Scroll up",
        description = "Scroll the popup up by the configured part of its height",
        repeatable = true,
        contexts = POPUPS,
        defaults = POPUPS.associateWith { listOf(KeyEvent.KEYCODE_BUTTON_L1) },
    ),
    POPUP_NEXT_ENTRY(
        title = "Next dictionary entry",
        description = "Scroll the popup to the next entry",
        repeatable = true,
        contexts = POPUPS,
        defaults = POPUPS.associateWith { listOf(KeyEvent.KEYCODE_BUTTON_R2) },
    ),
    POPUP_PREVIOUS_ENTRY(
        title = "Previous dictionary entry",
        description = "Scroll the popup to the previous entry",
        repeatable = true,
        contexts = POPUPS,
        defaults = POPUPS.associateWith { listOf(KeyEvent.KEYCODE_BUTTON_L2) },
    ),
    MINE(
        title = "Add to Anki",
        description = "Create an Anki card from the entry at the top of the popup",
        repeatable = false,
        contexts = POPUPS,
        defaults = POPUPS.associateWith { listOf(KeyEvent.KEYCODE_BUTTON_SELECT) },
    ),

    // ── Readers ───────────────────────────────────────────────────────────────
    NEXT_PAGE(
        title = "Next page",
        description = "Turn the page. With the cursor shown, it moves to the start of the new page",
        repeatable = true,
        contexts = setOf(ControllerContext.NOVEL, ControllerContext.MANGA, ControllerContext.TEXT_CURSOR),
        defaults = setOf(ControllerContext.NOVEL, ControllerContext.MANGA)
            .associateWith { listOf(KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_PAGE_DOWN) },
    ),
    PREVIOUS_PAGE(
        title = "Previous page",
        description = "Turn back a page",
        repeatable = true,
        contexts = setOf(ControllerContext.NOVEL, ControllerContext.MANGA, ControllerContext.TEXT_CURSOR),
        defaults = setOf(ControllerContext.NOVEL, ControllerContext.MANGA)
            .associateWith { listOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_PAGE_UP) },
    ),
    NEXT_CHAPTER(
        title = "Next chapter",
        description = "Open the next chapter",
        repeatable = false,
        contexts = setOf(ControllerContext.NOVEL, ControllerContext.MANGA),
        defaults = setOf(ControllerContext.NOVEL, ControllerContext.MANGA)
            .associateWith { listOf(KeyEvent.KEYCODE_BUTTON_R2) },
    ),
    PREVIOUS_CHAPTER(
        title = "Previous chapter",
        description = "Open the previous chapter",
        repeatable = false,
        contexts = setOf(ControllerContext.NOVEL, ControllerContext.MANGA),
        defaults = setOf(ControllerContext.NOVEL, ControllerContext.MANGA)
            .associateWith { listOf(KeyEvent.KEYCODE_BUTTON_L2) },
    ),
    TOGGLE_MENU(
        title = "Toggle menu",
        description = "Show or hide the reader menu or the player controls",
        repeatable = false,
        contexts = READERS + ControllerContext.TEXT_CURSOR,
        defaults = READERS.associateWith { listOf(KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU) },
    ),

    // ── Player ────────────────────────────────────────────────────────────────
    PLAY_PAUSE(
        title = "Play / pause",
        description = "Toggle playback",
        repeatable = false,
        contexts = setOf(ControllerContext.PLAYER, ControllerContext.TEXT_CURSOR, ControllerContext.POPUP),
        defaults = mapOf(ControllerContext.PLAYER to listOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_SPACE)),
    ),
    NEXT_SUBTITLE(
        title = "Next subtitle",
        description = "Seek to the next subtitle line. With the cursor shown, it follows to the new line",
        repeatable = true,
        contexts = setOf(ControllerContext.PLAYER, ControllerContext.TEXT_CURSOR, ControllerContext.POPUP),
        defaults = mapOf(ControllerContext.PLAYER to listOf(KeyEvent.KEYCODE_BUTTON_R1)),
    ),
    PREVIOUS_SUBTITLE(
        title = "Previous subtitle",
        description = "Seek to the previous subtitle line",
        repeatable = true,
        contexts = setOf(ControllerContext.PLAYER, ControllerContext.TEXT_CURSOR, ControllerContext.POPUP),
        defaults = mapOf(ControllerContext.PLAYER to listOf(KeyEvent.KEYCODE_BUTTON_L1)),
    ),
    REPLAY_SUBTITLE(
        title = "Replay subtitle",
        description = "Seek to the start of the current subtitle line and play it",
        repeatable = false,
        contexts = setOf(ControllerContext.PLAYER, ControllerContext.TEXT_CURSOR, ControllerContext.POPUP),
        defaults = mapOf(ControllerContext.PLAYER to listOf(KeyEvent.KEYCODE_BUTTON_X)),
    ),
    SEEK_FORWARD(
        title = "Seek forward",
        description = "Skip ahead by the double-tap seek duration",
        repeatable = true,
        contexts = setOf(ControllerContext.PLAYER, ControllerContext.TEXT_CURSOR),
        defaults = mapOf(ControllerContext.PLAYER to listOf(KeyEvent.KEYCODE_BUTTON_R2)),
    ),
    SEEK_BACKWARD(
        title = "Seek backward",
        description = "Skip back by the double-tap seek duration",
        repeatable = true,
        contexts = setOf(ControllerContext.PLAYER, ControllerContext.TEXT_CURSOR),
        defaults = mapOf(ControllerContext.PLAYER to listOf(KeyEvent.KEYCODE_BUTTON_L2)),
    ),
    NEXT_EPISODE(
        title = "Next episode",
        description = "Play the next episode",
        repeatable = false,
        contexts = setOf(ControllerContext.PLAYER),
    ),
    PREVIOUS_EPISODE(
        title = "Previous episode",
        description = "Play the previous episode",
        repeatable = false,
        contexts = setOf(ControllerContext.PLAYER),
    ),
    TOGGLE_SUBTITLES(
        title = "Show / hide subtitles",
        description = "Toggle subtitle visibility",
        repeatable = false,
        contexts = setOf(ControllerContext.PLAYER),
    ),

    // ── App navigation ────────────────────────────────────────────────────────
    GO_BACK(
        title = "Back",
        description = "Go back, like the system back button. In a reader or the player, exits it",
        repeatable = false,
        contexts = setOf(ControllerContext.APP) + READERS,
        defaults = mapOf(ControllerContext.APP to listOf(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE)),
    ),
    NEXT_TAB(
        title = "Next tab",
        description = "Switch to the next tab of the bottom bar",
        repeatable = false,
        contexts = setOf(ControllerContext.APP),
        defaults = mapOf(ControllerContext.APP to listOf(KeyEvent.KEYCODE_BUTTON_R1)),
    ),
    PREVIOUS_TAB(
        title = "Previous tab",
        description = "Switch to the previous tab of the bottom bar",
        repeatable = false,
        contexts = setOf(ControllerContext.APP),
        defaults = mapOf(ControllerContext.APP to listOf(KeyEvent.KEYCODE_BUTTON_L1)),
    ),
    ACTIVATE(
        title = "Select",
        description = "Activate the focused item, like the D-pad center button",
        repeatable = false,
        contexts = setOf(ControllerContext.APP),
        defaults = mapOf(ControllerContext.APP to listOf(KeyEvent.KEYCODE_BUTTON_A)),
    ),
    FOCUS_UP(
        title = "Move focus up",
        description = "Move the focus highlight, like the D-pad (the D-pad itself always works)",
        repeatable = true,
        contexts = setOf(ControllerContext.APP),
    ),
    FOCUS_DOWN(
        title = "Move focus down",
        description = "Move the focus highlight down",
        repeatable = true,
        contexts = setOf(ControllerContext.APP),
    ),
    FOCUS_LEFT(
        title = "Move focus left",
        description = "Move the focus highlight left",
        repeatable = true,
        contexts = setOf(ControllerContext.APP),
    ),
    FOCUS_RIGHT(
        title = "Move focus right",
        description = "Move the focus highlight right",
        repeatable = true,
        contexts = setOf(ControllerContext.APP),
    ),
    ;

    fun defaultKeys(context: ControllerContext): List<Int> = defaults[context].orEmpty()

    companion object {
        fun availableIn(context: ControllerContext): List<ControllerAction> = entries.filter { context in it.contexts }
    }
}

private val ENTER_KEYS = listOf(
    KeyEvent.KEYCODE_BUTTON_A,
    KeyEvent.KEYCODE_DPAD_CENTER,
    KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_NUMPAD_ENTER,
)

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
