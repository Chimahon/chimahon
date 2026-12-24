package desktop.view

import android.webkit.WebView
import androidx.compose.foundation.focusable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Passes mouse and keyboard events on to a page. Unlike touch events, they keep hovering, the
 * mouse buttons and text input. Escape stays the back button.
 */
fun Modifier.webViewInput(view: WebView): Modifier = composed {
    val focusRequester = remember { FocusRequester() }
    this
        .pointerInput(view) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val awtEvent = event.awtEventOrNull ?: continue
                    if (event.type == PointerEventType.Press) focusRequester.requestFocus()
                    val change = event.changes.first()
                    awtEvent.translatePoint(
                        (change.position.x / density).toInt() - awtEvent.x,
                        (change.position.y / density).toInt() - awtEvent.y,
                    )
                    view.dispatchMouseEvent(awtEvent)
                    change.consume()
                }
            }
        }
        .focusRequester(focusRequester)
        .onKeyEvent { event ->
            val awtEvent = event.awtEventOrNull
            if (awtEvent == null || event.key == Key.Escape) return@onKeyEvent false
            view.dispatchKeyEvent(awtEvent)
            true
        }
        .focusable()
}
