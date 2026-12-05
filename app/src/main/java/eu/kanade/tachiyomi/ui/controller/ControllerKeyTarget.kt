package eu.kanade.tachiyomi.ui.controller

import android.content.Context
import android.content.ContextWrapper
import android.view.KeyEvent

/**
 * Implemented by activities with controller bindings. Focusable dictionary popups (recursive child
 * popups, text selection) are separate windows whose key events never reach
 * `Activity.dispatchKeyEvent`, so the popup forwards them here first.
 */
interface ControllerKeyTarget {
    /** Returns true when a controller binding consumed [event]. */
    fun dispatchControllerKey(event: KeyEvent): Boolean
}

/** The [ControllerKeyTarget] activity behind this context, if any. */
fun Context.controllerKeyTarget(): ControllerKeyTarget? =
    generateSequence(this) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<ControllerKeyTarget>()
        .firstOrNull()
