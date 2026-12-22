package eu.kanade.tachiyomi.ui.controller

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import tachiyomi.presentation.core.util.collectAsState

/** Draws [cursor]. While [reading] is false, the time does not count towards the estimated position. */
@Composable
fun LookupCursorOverlay(cursor: LookupCursor, preferences: ControllerPreferences, reading: Boolean) {
    LifecycleResumeEffect(reading) {
        if (reading) cursor.timer.resume()
        onPauseOrDispose { cursor.timer.pause() }
    }
    if (!cursor.visible) return
    val style by preferences.cursorStyle().collectAsState()
    val wholeWord by preferences.cursorWholeWord().collectAsState()
    val color = MaterialTheme.colorScheme.primary
    var origin by remember { mutableStateOf(Offset.Zero) }
    Spacer(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .onGloballyPositioned { origin = it.positionInWindow() }
            .drawBehind {
                val line = 3.dp.toPx()
                cursor.rects(wholeWord).forEach {
                    val rect = it.translate(-origin)
                    when (style) {
                        CursorStyle.HIGHLIGHT -> drawRect(color, rect.topLeft, rect.size, alpha = 0.35f)
                        CursorStyle.BOX -> drawRect(color, rect.topLeft, rect.size, style = Stroke(line))
                        CursorStyle.UNDERLINE -> if (cursor.vertical) {
                            drawRect(color, rect.topLeft, Size(line, rect.height))
                        } else {
                            drawRect(color, Offset(rect.left, rect.bottom - line), Size(rect.width, line))
                        }
                    }
                }
            },
    )
}
