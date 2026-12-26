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

/** For a popup that can have another one on top of it, which gets the buttons then. */
class StackedPopupControls(
    private val close: () -> Unit,
    private val goBack: () -> Boolean,
    private val hasChild: () -> Boolean,
) : PopupControls {
    var entries: PopupControls? = null
    var child: PopupControls? = null
    private val top get() = if (hasChild()) child else entries

    override val situation get() = top?.situation ?: Situation.DICTIONARY_POPUP

    override fun perform(action: ControllerAction, direction: Direction?): Boolean {
        when {
            action == ControllerAction.POPUP_CLOSE || action == ControllerAction.LOOKUP_TOGGLE -> close()
            action == ControllerAction.POPUP_BACK_OR_CLOSE && !hasChild() -> if (!goBack()) close()
            else -> return top.performOrIgnore(action, direction)
        }
        return true
    }
}
