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
 * Where the previous or next definition starts, as an entry and a distance from its top. The first
 * definition of an entry counts from the headword. Null at either end.
 *
 * @param definitionTops where the definitions of an entry start
 */
fun definitionStop(
    entry: Int,
    scrolled: Int,
    forward: Boolean,
    entries: Int,
    definitionTops: (entry: Int) -> List<Int>,
): Pair<Int, Int>? {
    fun stops(entry: Int) = listOf(0) + definitionTops(entry).drop(1)
    return if (forward) {
        stops(entry).firstOrNull { it > scrolled + 1 }?.let { entry to it }
            ?: (entry + 1 to 0).takeIf { entry + 1 < entries }
    } else {
        stops(entry).lastOrNull { it < scrolled - 1 }?.let { entry to it }
            ?: if (entry > 0) entry - 1 to stops(entry - 1).last() else null
    }
}
