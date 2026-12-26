package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.core.view.children
import eu.kanade.tachiyomi.ui.home.HomeScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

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

private val isEnabled get() = Injekt.get<ControllerPreferences>().enabled().get()

/** The D-pad would only see this as one big button, not those on it. */
fun Modifier.leaveDpadToContent() = focusProperties { if (isEnabled) canFocus = false }

/** The first D-pad press after a touch would focus a scroll view, which jumps to its start. */
fun ViewGroup.leaveDpadToController() {
    if (isEnabled) children.forEach { it.isFocusable = false }
}

fun View.boundsInWindow(): Rect {
    val at = IntArray(2).also(::getLocationInWindow)
    return Rect(Offset(at[0].toFloat(), at[1].toFloat()), Size(width.toFloat(), height.toFloat()))
}

val KeyEvent.isDpad get() = keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
