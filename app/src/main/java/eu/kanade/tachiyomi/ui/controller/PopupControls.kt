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
        ?: (action != ControllerAction.CURSOR_MOVE_AND_RELOOKUP && action in Situation.DICTIONARY_POPUP.ownActions)
