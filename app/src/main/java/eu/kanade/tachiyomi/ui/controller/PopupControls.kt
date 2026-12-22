package eu.kanade.tachiyomi.ui.controller

/** What buttons can do inside a dictionary popup. */
interface PopupControls {
    /** The popup itself, or the cursor or selection inside its definitions. */
    val situation: Situation

    /** Returns false if the action is not the popup's. */
    fun perform(action: ControllerAction, direction: Direction?): Boolean
}

/**
 * Runs [action] in an open popup. Until it has something to show, its actions do nothing, rather than
 * what the page behind it would do with the button.
 */
fun PopupControls?.performOrIgnore(action: ControllerAction, direction: Direction?): Boolean =
    this?.perform(action, direction)
        ?: (
            action != ControllerAction.CURSOR_MOVE_AND_RELOOKUP &&
                action in DefaultBindings.getValue(Situation.DICTIONARY_POPUP)
            )

/**
 * Where the previous or next definition of an entry starts, as a distance from its top. The first definition
 * counts from the headword. Null at either end, as other entries have their own buttons.
 *
 * @param definitionTops where the definitions of the entry start
 */
fun definitionStop(definitionTops: List<Int>, scrolled: Int, forward: Boolean): Int? {
    val stops = listOf(0) + definitionTops.drop(1)
    return if (forward) stops.firstOrNull { it > scrolled + 1 } else stops.lastOrNull { it < scrolled - 1 }
}
