package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import androidx.activity.ComponentActivity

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

val KeyEvent.isDpad get() = keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
