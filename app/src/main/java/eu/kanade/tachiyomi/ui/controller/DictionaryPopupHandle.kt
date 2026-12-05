package eu.kanade.tachiyomi.ui.controller

import android.webkit.WebView
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Remote control for an open dictionary popup, independent of the active renderer.
 * Hosts fill it from `OcrLookupPopup(onNativeNavigateReady, onNativeMineReady)` and their popup
 * WebView. The topmost registered popup (e.g. a recursive child) wins over these fields.
 */
class DictionaryPopupHandle {
    var nativeNavigate: ((Int) -> Unit)? = null
    var nativeMine: (() -> Unit)? = null
    var webView: WebView? = null

    private val usesWebView: Boolean
        get() = Injekt.get<DictionaryPreferences>().renderer().get() == DictionaryPreferences.RENDERER_WEBVIEW

    fun navigate(delta: Int) {
        val top = DictionaryPopupControls.top()
        if (usesWebView) {
            (top?.webView ?: webView)
                ?.evaluateJavascript("window.DictionaryRenderer && window.DictionaryRenderer.navigate($delta);", null)
        } else {
            (top?.navigate ?: nativeNavigate)?.invoke(delta)
        }
    }

    fun mineCurrent() {
        val top = DictionaryPopupControls.top()
        if (usesWebView) {
            (top?.webView ?: webView)?.evaluateJavascript(MINE_CURRENT_ENTRY_JS, null)
        } else {
            (top?.mine ?: nativeMine)?.invoke()
        }
    }

    private companion object {
        /** Same "current entry" heuristic as `DictionaryRenderer.navigate`: closest to the top. */
        const val MINE_CURRENT_ENTRY_JS = """
            (function() {
                var entries = document.querySelectorAll('.entry');
                var best = null, bestDiff = Infinity;
                for (var i = 0; i < entries.length; i++) {
                    var diff = Math.abs(entries[i].getBoundingClientRect().top);
                    if (diff < bestDiff) { bestDiff = diff; best = entries[i]; }
                }
                var button = best && best.querySelector('.anki-add-btn');
                if (!button) button = document.querySelector('.anki-add-btn');
                if (button && button.style.display !== 'none') button.click();
            })();
        """
    }
}
