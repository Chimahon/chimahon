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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Draws the controller lookup cursor (a character or a whole word) given in screen coordinates,
 * in the style chosen in the settings:
 * - box: a black stroke inside a white one, visible on light, dark, sepia and image backgrounds
 *   and crisp on e-ink;
 * - underline: the same two-tone bar under the text (on its left side in vertical text, away from
 *   the furigana on the right);
 * - highlight: a translucent marker fill.
 *
 * @param screenSpace true when [shape] is in screen pixels, false when it is already local to
 * this overlay (e.g. subtitle geometry measured in the same full-size box).
 */
@Composable
fun LookupCursorOverlay(shape: CursorShape?, modifier: Modifier = Modifier, screenSpace: Boolean = true) {
    val view = LocalView.current
    val preferences = remember { Injekt.get<ControllerPreferences>() }
    val style by preferences.cursorStyle().collectAsState()
    var originInWindow by remember { mutableStateOf(Offset.Zero) }
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { originInWindow = it.positionInWindow() },
    ) {
        val target = shape ?: return@Canvas
        var dx = 0f
        var dy = 0f
        if (screenSpace) {
            val onScreen = IntArray(2).also(view::getLocationOnScreen)
            val inWindow = IntArray(2).also(view::getLocationInWindow)
            dx = onScreen[0] - inWindow[0] + originInWindow.x
            dy = onScreen[1] - inWindow[1] + originInWindow.y
        }
        target.rects.forEach { rect ->
            val local = CursorRect(rect.left - dx, rect.top - dy, rect.right - dx, rect.bottom - dy)
            when (style) {
                ControllerPreferences.CURSOR_STYLE_UNDERLINE -> drawUnderline(local, target.vertical)
                ControllerPreferences.CURSOR_STYLE_HIGHLIGHT -> drawRect(
                    color = HIGHLIGHT,
                    topLeft = Offset(local.left, local.top),
                    size = Size(local.width, local.height),
                )
                else -> drawBox(local)
            }
        }
    }
}

private val HIGHLIGHT = Color(0xFFFFD54F).copy(alpha = 0.5f)

private fun DrawScope.drawBox(rect: CursorRect) {
    val padding = 2.dp.toPx()
    val topLeft = Offset(rect.left - padding, rect.top - padding)
    val size = Size(rect.width + padding * 2, rect.height + padding * 2)
    drawRect(Color.White, topLeft, size, style = Stroke(width = 4.dp.toPx()))
    drawRect(Color.Black, topLeft, size, style = Stroke(width = 2.dp.toPx()))
}

/** Two-tone bar: black core with a white rim, so it reads on dark and light pages alike. */
private fun DrawScope.drawUnderline(rect: CursorRect, vertical: Boolean) {
    val gap = 1.dp.toPx()
    val core = 2.5.dp.toPx()
    val rim = 1.dp.toPx()
    val (topLeft, size) = if (vertical) {
        Offset(rect.left - gap - core, rect.top) to Size(core, rect.height)
    } else {
        Offset(rect.left, rect.bottom + gap) to Size(rect.width, core)
    }
    drawRect(Color.White, Offset(topLeft.x - rim, topLeft.y - rim), Size(size.width + rim * 2, size.height + rim * 2))
    drawRect(Color.Black, topLeft, size)
}
