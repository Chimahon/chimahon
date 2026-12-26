package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import chimahon.anki.AnkiProfile
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * What the buttons do on a screen with text to look up: a reader or the player.
 *
 * @param profile the dictionary profile of what is open
 */
abstract class ScreenController(
    protected val activity: ComponentActivity,
    host: Host,
    profile: () -> AnkiProfile,
) {
    protected val preferences: ControllerPreferences = Injekt.get()

    val cursor = LookupCursor(
        scope = activity.lifecycleScope,
        wordFinder = { activity.wordFinder(profile()) },
        charsPerHour = { charsPerHour },
        target = { target },
    )

    /** Null while the popup is not composed. */
    var popupControls: PopupControls? = null

    protected abstract val target: TextCursorTarget?

    /** The measured reading speed, or 0. */
    protected open val charsPerHour get() = 0

    protected abstract val popupVisible: Boolean

    /** Something is in front of the text, so the cursor has to wait. */
    protected abstract val covered: Boolean

    /** The D-pad moves between the buttons of an open menu, where the reader would turn pages. */
    protected open val menuVisible get() = false

    val situation get() = if (popupVisible) popupControls?.situation ?: Situation.DICTIONARY_POPUP else pageSituation

    /** While no popup is open. */
    protected open val pageSituation: Situation
        get() = if (cursor.visible && !covered) Situation.LOOKUP_CURSOR else Situation.READER_PLAYER

    private val input = ControllerInput(
        host = host,
        // The player has a situation of its own for this.
        inMenu = { host == Host.READER && covered },
        situation = { situation.takeUnless { activity.isTyping } },
        perform = ::perform,
    )

    /** Returns null to leave [event] to the screen. */
    open fun dispatch(event: KeyEvent): Boolean? {
        val forMenu = menuVisible && event.isDpad && preferences.enabled().get()
        if ((popupVisible || !forMenu) && input.dispatch(event)) return true
        // Android only moves the focus if the activity returns false.
        return if (forMenu) activity.window.superDispatchKeyEvent(event) else null
    }

    /** A touch can close the popup, which a pending lookup of the cursor would open again. */
    fun onTouch(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) cursor.cancelLookup()
    }

    protected open fun perform(action: ControllerAction, direction: Direction?): Boolean =
        (popupVisible && popupControls.performOrIgnore(action, direction)) ||
            (!covered && cursor.perform(action, direction)) ||
            performOnPage(action, direction)

    /** What neither the popup nor the cursor has a use for. */
    protected abstract fun performOnPage(action: ControllerAction, direction: Direction?): Boolean
}
