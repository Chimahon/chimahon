package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.milliseconds

/**
 * Controller handling for one reader screen (novel, manga or player): resolves which contexts are
 * active, routes each bound key to the text cursor, the dictionary popup, the definition cursor or
 * the screen itself.
 *
 * @param screen the screen context ([ControllerContext.NOVEL], [ControllerContext.MANGA] or
 * [ControllerContext.PLAYER]).
 * @param screenAction performs screen-specific actions (chapters, playback, back...) and returns
 * false for actions it does not handle, which then go to the text cursor.
 */
class ControllerSession<K>(
    private val scope: CoroutineScope,
    private val screen: ControllerContext,
    val textCursor: LookupCursorController<K>,
    private val textHost: LookupCursorController.Host<K>,
    private val screenAction: (ControllerAction) -> Boolean,
    private val dispatcher: ControllerKeyDispatcher = ControllerKeyDispatcher(),
    private val preferences: ControllerPreferences = Injekt.get(),
) {
    val definitionCursor = LookupCursorController(scope, DefinitionCursorHost(textHost::matchLength))

    val isEnabled: Boolean get() = dispatcher.isEnabled

    /**
     * The one situation whose bindings apply right now: the definition cursor, else an open
     * dictionary popup, else the visible lookup cursor, else the screen itself. Bindings of the
     * other situations never fire; actions needed in several situations are bound in each.
     */
    fun situation(): ControllerContext {
        val popupOpen = textHost.isPopupVisible
        if (!popupOpen && definitionCursor.isCursorVisible) definitionCursor.hideCursor()
        return when {
            popupOpen && definitionCursor.isCursorVisible -> ControllerContext.DEFINITION_CURSOR
            popupOpen -> ControllerContext.POPUP
            textCursor.isCursorVisible -> ControllerContext.TEXT_CURSOR
            else -> screen
        }
    }

    /** Returns true when [event] was consumed by a binding. */
    fun dispatch(event: KeyEvent): Boolean {
        val current = situation()
        val others = (ControllerContext.overlays + screen) - current
        return dispatcher.dispatch(event, current, others, ::handle)
    }

    /**
     * For the screen's own window, after [dispatch] declined [event]: the popup is modal for
     * controllers, so navigation keys bound nowhere must not scroll or turn the page behind it.
     */
    fun blocksScreenKey(event: KeyEvent): Boolean =
        isEnabled && textHost.isPopupVisible && (event.keyCode in POPUP_MODAL_KEYS)

    /** Forget pending key-ups, e.g. when the window loses focus mid-press. */
    fun reset() = dispatcher.reset()

    private fun handle(action: ControllerAction, context: ControllerContext): Boolean = when (context) {
        ControllerContext.DEFINITION_CURSOR -> when (action) {
            ControllerAction.BROWSE_DEFINITION, ControllerAction.CLOSE -> {
                definitionCursor.hideCursor()
                true
            }
            ControllerAction.POPUP_NEXT_ENTRY,
            ControllerAction.POPUP_PREVIOUS_ENTRY,
            ControllerAction.POPUP_SCROLL_DOWN,
            ControllerAction.POPUP_SCROLL_UP,
            ControllerAction.POPUP_BACK,
            ControllerAction.MINE,
            -> handlePopup(action)
            // Playback actions bound here act on the player; the rest moves the definition cursor.
            else -> screenAction(action) || definitionCursor.handle(action)
        }
        ControllerContext.POPUP -> handlePopup(action)
        else -> screenAction(action) || textCursor.handle(action)
    }

    private fun handlePopup(action: ControllerAction): Boolean = when (action) {
        ControllerAction.BROWSE_DEFINITION -> definitionCursor.show()
        ControllerAction.POPUP_BACK -> popupBack()
        ControllerAction.POPUP_NEXT_ENTRY, ControllerAction.POPUP_PREVIOUS_ENTRY ->
            restartingDefinitionCursor { textCursor.handle(action) }
        ControllerAction.POPUP_SCROLL_DOWN, ControllerAction.POPUP_SCROLL_UP -> restartingDefinitionCursor {
            val fraction = preferences.popupScrollPercent().get()
                .coerceIn(ControllerPreferences.POPUP_SCROLL_PERCENT_RANGE) / 100f
            DictionaryPopupControls.scrollPage(if (action == ControllerAction.POPUP_SCROLL_DOWN) 1 else -1, fraction)
        }
        else -> screenAction(action) || textCursor.handle(action)
    }

    /**
     * Runs a popup scroll; a visible definition cursor would be left on characters that moved, so
     * it restarts on the first visible line once the scroll settled.
     */
    private fun restartingDefinitionCursor(scroll: () -> Boolean): Boolean {
        val restart = definitionCursor.isCursorVisible
        if (restart) definitionCursor.hideCursor()
        val handled = scroll()
        if (handled && restart) {
            scope.launch {
                delay(SCROLL_SETTLE)
                definitionCursor.show()
            }
        }
        return handled
    }

    /** One recursive lookup back in the topmost popup, or close the popup when there is none. */
    private fun popupBack(): Boolean {
        definitionCursor.hideCursor()
        return DictionaryPopupControls.back() || textCursor.handle(ControllerAction.CLOSE)
    }

    private companion object {
        val SCROLL_SETTLE = 450.milliseconds

        /** Keys the readers use to scroll or turn the page by default. */
        val POPUP_MODAL_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_MOVE_HOME,
            KeyEvent.KEYCODE_MOVE_END,
        )
    }
}
