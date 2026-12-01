package eu.kanade.tachiyomi.ui.controller

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp

/**
 * Draws the controller lookup cursor around a glyph given in screen coordinates.
 *
 * A black stroke inside a white stroke stays visible on light, dark, sepia and image
 * backgrounds alike and renders crisply on e-ink without relying on color or transparency.
 *
 * @param screenSpace true when [rect] is in screen pixels, false when it is already local to
 * this overlay (e.g. subtitle geometry measured in the same full-size box).
 */
@Composable
fun LookupCursorOverlay(rect: CursorRect?, modifier: Modifier = Modifier, screenSpace: Boolean = true) {
    val view = LocalView.current
    var originInWindow by remember { mutableStateOf(Offset.Zero) }
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { originInWindow = it.positionInWindow() },
    ) {
        val target = rect ?: return@Canvas
        var dx = 0f
        var dy = 0f
        if (screenSpace) {
            val onScreen = IntArray(2).also(view::getLocationOnScreen)
            val inWindow = IntArray(2).also(view::getLocationInWindow)
            dx = onScreen[0] - inWindow[0] + originInWindow.x
            dy = onScreen[1] - inWindow[1] + originInWindow.y
        }
        val padding = 2.dp.toPx()
        val outer = 4.dp.toPx()
        val inner = 2.dp.toPx()
        val topLeft = Offset(target.left - dx - padding, target.top - dy - padding)
        val size = Size(target.width + padding * 2, target.height + padding * 2)
        drawRect(Color.White, topLeft, size, style = Stroke(width = outer))
        drawRect(Color.Black, topLeft, size, style = Stroke(width = inner))
    }
}
