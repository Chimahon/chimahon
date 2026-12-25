package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import eu.kanade.tachiyomi.ui.home.HomeScreen

/** The actions that work the same on every screen. */
fun ComponentActivity.performNavigation(action: ControllerAction): Boolean {
    when (action) {
        ControllerAction.NAV_BACK -> onBackPressedDispatcher.onBackPressed()
        ControllerAction.NAV_ACTIVATE -> {
            // What a D-pad's center sends. Straight to the window, not through the bindings again.
            window.superDispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
            window.superDispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        }
        else -> return false
    }
    return true
}

/** The buttons outside of the readers and the player. */
fun ComponentActivity.appController() = ControllerInput(
    situation = { Situation.APP.takeUnless { isTyping } },
    perform = { action, _ ->
        when (action) {
            ControllerAction.TAB_PREV -> HomeScreen.cycleTab(forward = false)
            ControllerAction.TAB_NEXT -> HomeScreen.cycleTab(forward = true)
            else -> performNavigation(action)
        }
    },
)

/** While typing, all keys belong to the text field. */
val ComponentActivity.isTyping get() = currentFocus?.onCheckIsTextEditor() == true

fun View.boundsInWindow(): Rect {
    val at = IntArray(2).also(::getLocationInWindow)
    return Rect(Offset(at[0].toFloat(), at[1].toFloat()), Size(width.toFloat(), height.toFloat()))
}

val KeyEvent.isDpad get() = keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
