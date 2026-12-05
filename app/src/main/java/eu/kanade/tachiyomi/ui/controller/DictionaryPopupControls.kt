package eu.kanade.tachiyomi.ui.controller

import android.view.View
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Remote control for one visible dictionary popup, filled in by `OcrLookupPopup`.
 * Recursive child popups register their own remote on top of their parent's.
 */
class PopupRemote {
    /** Popup WebView when the WebView renderer is active, else null. */
    var webView: WebView? = null

    /** Root view of the window the popup content lives in (native glossary views are below it). */
    var rootView: View? = null

    /** Screen bounds of the scrollable dictionary content, below the popup chrome. */
    var contentBounds: CursorRect? = null

    var navigate: ((Int) -> Unit)? = null
    var mine: (() -> Unit)? = null

    /** Scrolls the native result list by pixels (positive = down). */
    var scrollBy: ((Float) -> Unit)? = null

    /** Goes back one recursive lookup; false when there is nothing to go back to. */
    var back: (() -> Boolean)? = null
}

/**
 * Registry of the open dictionary popups, topmost last. Main thread only.
 *
 * Controller hosts drive the topmost popup through it (entry navigation, mining, back, the
 * definition cursor), so the controls follow recursive child popups without every host having to
 * wire them up.
 */
object DictionaryPopupControls {
    private val remotes = mutableStateListOf<PopupRemote>()

    /** The definition cursor, in screen pixels, drawn by the topmost popup. */
    var definitionCursorShape by mutableStateOf<CursorShape?>(null)

    fun register(remote: PopupRemote) {
        remotes.remove(remote)
        remotes.add(remote)
    }

    fun unregister(remote: PopupRemote) {
        remotes.remove(remote)
    }

    fun top(): PopupRemote? = remotes.lastOrNull()

    /** Snapshot-aware: recomposes callers when popups open or close. */
    fun isTop(remote: PopupRemote): Boolean = remotes.lastOrNull() === remote

    /** Goes back one recursive lookup in the topmost popup. */
    fun back(): Boolean = top()?.back?.invoke() == true

    /**
     * Scrolls the topmost popup by [fraction] of its visible height, down for a positive
     * [direction]. Returns false when no popup can scroll.
     */
    fun scrollPage(direction: Int, fraction: Float): Boolean {
        val remote = top() ?: return false
        val delta = fraction * direction
        remote.webView?.let { webView ->
            webView.evaluateJavascript(
                "window.DictionaryRenderer && window.DictionaryRenderer.scrollByPx(window.innerHeight * $delta);",
                null,
            )
            return true
        }
        val scroll = remote.scrollBy ?: return false
        val height = remote.contentBounds?.height?.takeIf { it > 0f } ?: return false
        scroll(height * delta)
        return true
    }
}
