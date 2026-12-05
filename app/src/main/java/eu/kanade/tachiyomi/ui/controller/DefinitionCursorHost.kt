package eu.kanade.tachiyomi.ui.controller

import android.webkit.WebView
import eu.kanade.tachiyomi.ui.dictionary.compose.NativeGlossaryView
import eu.kanade.tachiyomi.ui.dictionary.compose.NativeGlossaryViews
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

/**
 * Lookup cursor over the definitions shown in the topmost dictionary popup, for recursive
 * lookups with a controller.
 *
 * Works with both renderers: native glossary views expose their character geometry directly,
 * the WebView renderer through `DictionaryRenderer.collectCursorGlyphs()`. A lookup is a
 * synthetic tap on the character, so it behaves exactly like touching it (stack, tabs or child
 * popup recursive modes, links, kanji...).
 */
class DefinitionCursorHost(
    private val matchLengthOf: suspend (String) -> Int?,
) : LookupCursorController.Host<Any> {

    private sealed interface Target {
        data class Native(val view: NativeGlossaryView, val x: Float, val y: Float) : Target
        data class Web(val webView: WebView, val index: Int) : Target
    }

    private data class Snapshot(val remote: PopupRemote, val viewport: CursorRect?, val targets: List<Target>)

    private var snapshot: Snapshot? = null

    override fun hasText(): Boolean {
        val remote = DictionaryPopupControls.top() ?: return false
        return (remote.webView?.isShown == true) || nativeViews(remote).isNotEmpty()
    }

    override val rebuildOnEveryAction: Boolean = true
    override val scrollsInPlace: Boolean = true
    override val hideAfterLookup: Boolean = true

    override suspend fun loadModel(): LookupCursorModel<Any>? {
        val remote = DictionaryPopupControls.top() ?: return null
        val webView = remote.webView?.takeIf { it.isShown }
        val (flow, targets, viewport) = if (webView != null) {
            loadWeb(webView) ?: return null
        } else {
            loadNative(remote)
        }
        snapshot = Snapshot(remote, viewport ?: remote.contentBounds, targets)
        return LookupCursorModel(buildKeyedFlowLines(flow))
    }

    private fun nativeViews(remote: PopupRemote): List<NativeGlossaryView> {
        val root = remote.rootView ?: return emptyList()
        val bounds = remote.contentBounds
        return NativeGlossaryViews.attachedViews().filter { view ->
            if (view.rootView !== root || !view.isShown) return@filter false
            if (bounds == null) return@filter true
            val location = IntArray(2).also(view::getLocationOnScreen)
            // Inline (non-window) popups share the activity root with their parent; keep the views
            // horizontally inside this popup's content.
            location[0] < bounds.right && location[0] + view.width > bounds.left
        }
    }

    private fun loadNative(remote: PopupRemote): Triple<List<FlowGlyph>, List<Target>, CursorRect?> {
        val flow = ArrayList<FlowGlyph>()
        val targets = ArrayList<Target>()
        val views = nativeViews(remote).asSequence()
            .map { it to IntArray(2).also(it::getLocationOnScreen) }
            .sortedWith(compareBy({ (_, location) -> location[1] }, { (_, location) -> location[0] }))
        val viewport = remote.contentBounds
        views.forEach { (view, location) ->
            val document = view.documentIdentity
            view.controllerGlyphs().forEach { glyph ->
                val rect = CursorRect(
                    left = location[0] + glyph.left,
                    top = location[1] + glyph.top,
                    right = location[0] + glyph.right,
                    bottom = location[1] + glyph.bottom,
                )
                flow += FlowGlyph(
                    glyph = CursorGlyph(glyph.text, rect, lookupable = isLookupable(glyph.text)),
                    vertical = false,
                    group = document * 31 + glyph.surface,
                    id = NativeGlyphId(document, glyph.surface, glyph.offset),
                )
                targets += Target.Native(view, (glyph.left + glyph.right) / 2f, (glyph.top + glyph.bottom) / 2f)
            }
        }
        return Triple(flow, targets, viewport)
    }

    private suspend fun loadWeb(webView: WebView): Triple<List<FlowGlyph>, List<Target>, CursorRect?>? {
        val raw = suspendCancellableCoroutine<String?> { continuation ->
            webView.evaluateJavascript(
                "window.DictionaryRenderer && window.DictionaryRenderer.collectCursorGlyphs ? " +
                    "JSON.stringify(window.DictionaryRenderer.collectCursorGlyphs()) : null",
            ) { result -> if (continuation.isActive) continuation.resume(result) }
        }
        val json = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return null
        val payload = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val location = IntArray(2).also(webView::getLocationOnScreen)
        val scale = payload.optDouble("dpr", 1.0).toFloat()
        val glyphs = payload.optJSONArray("glyphs") ?: return null
        val flow = ArrayList<FlowGlyph>(glyphs.length())
        val targets = ArrayList<Target>(glyphs.length())
        for (index in 0 until glyphs.length()) {
            val glyph = glyphs.optJSONArray(index) ?: continue
            val left = location[0] + glyph.optDouble(1).toFloat() * scale
            val top = location[1] + glyph.optDouble(2).toFloat() * scale
            val rect = CursorRect(left, top, left + glyph.optDouble(3).toFloat() * scale, top + glyph.optDouble(4).toFloat() * scale)
            flow += FlowGlyph(
                glyph = CursorGlyph(glyph.optString(0), rect, lookupable = glyph.optInt(5) == 1),
                vertical = false,
                group = glyph.optInt(6),
                id = glyph.optString(7),
            )
            targets += Target.Web(webView, index)
        }
        val top = location[1] + payload.optDouble("top", 0.0).toFloat() * scale
        val viewport = CursorRect(
            left = location[0].toFloat(),
            top = top,
            right = (location[0] + webView.width).toFloat(),
            bottom = (location[1] + webView.height).toFloat(),
        )
        return Triple(flow, targets, viewport)
    }

    override fun lookupAt(model: LookupCursorModel<Any>, position: CursorPosition) {
        val target = targetAt(model, position) ?: return
        when (target) {
            is Target.Native -> target.view.controllerTap(target.x, target.y)
            is Target.Web -> target.webView.evaluateJavascript(
                "window.DictionaryRenderer && window.DictionaryRenderer.cursorLookup(${target.index});",
                null,
            )
        }
    }

    private fun targetAt(model: LookupCursorModel<Any>, position: CursorPosition): Target? {
        val targets = snapshot?.targets ?: return null
        var flat = position.index
        for (line in 0 until position.line) flat += model.lines[line].glyphs.size
        return targets.getOrNull(flat)
    }

    // The definition cursor never opens a popup of its own; popup actions fall through to the
    // popup bindings.
    override val isPopupVisible: Boolean = false
    override fun dismissPopup() = Unit
    override fun navigatePopup(delta: Int) = Unit
    override fun mineFromPopup() = Unit
    override fun estimateCharsRead(model: LookupCursorModel<Any>): Int? = firstVisibleIndex(model)

    /** Starts on the first character inside the visible part of the popup. */
    private fun firstVisibleIndex(model: LookupCursorModel<Any>): Int? {
        val viewport = snapshot?.viewport ?: return null
        var readable = 0
        model.lines.forEach { line ->
            line.glyphs.forEach { glyph ->
                if (!glyph.lookupable) return@forEach
                if (glyph.rect.top >= viewport.top && glyph.rect.bottom <= viewport.bottom) return readable
                readable++
            }
        }
        return 0
    }

    override fun turnPage(forward: Boolean): Boolean {
        val viewport = snapshot?.viewport ?: return false
        return scrollBy((viewport.height * PAGE_FRACTION) * if (forward) 1 else -1)
    }

    override fun toggleMenu(): Boolean = false

    override suspend fun matchLength(text: String): Int? = matchLengthOf(text)

    override fun ensureVisible(rect: CursorRect): Boolean {
        val viewport = snapshot?.viewport ?: return false
        val margin = rect.height * 1.5f
        val delta = when {
            rect.top < viewport.top + margin -> rect.top - (viewport.top + margin)
            rect.bottom > viewport.bottom - margin -> rect.bottom - (viewport.bottom - margin)
            else -> return false
        }
        // Never scroll past the glyph: a line taller than the viewport scrolls to its top.
        val bounded = if (delta > 0) min(delta, max(0f, rect.top - viewport.top)) else delta
        return bounded != 0f && scrollBy(bounded)
    }

    private fun scrollBy(px: Float): Boolean {
        val remote = snapshot?.remote ?: return false
        val webView = remote.webView?.takeIf { it.isShown }
        if (webView != null) {
            val scale = webView.resources.displayMetrics.density
            webView.evaluateJavascript("window.DictionaryRenderer && window.DictionaryRenderer.scrollByPx(${px / scale});", null)
            return true
        }
        val scroll = remote.scrollBy ?: return false
        scroll(px)
        return true
    }

    override fun onCursorShape(shape: CursorShape?) {
        DictionaryPopupControls.definitionCursorShape = shape
    }

    private data class NativeGlyphId(val document: Int, val surface: Int, val offset: Int)

    private companion object {
        const val PAGE_FRACTION = 0.6f

        fun isLookupable(text: String): Boolean {
            if (text.isEmpty()) return false
            val cp = text.codePointAt(0)
            return Character.isLetterOrDigit(cp) || Character.getType(cp) == Character.MODIFIER_LETTER.toInt()
        }
    }
}
