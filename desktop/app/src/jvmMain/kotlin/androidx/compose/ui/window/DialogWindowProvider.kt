package androidx.compose.ui.window

import android.view.Window

/** Desktop shim: Android dialog-to-window bridge. */
interface DialogWindowProvider {
    val window: Window
}
