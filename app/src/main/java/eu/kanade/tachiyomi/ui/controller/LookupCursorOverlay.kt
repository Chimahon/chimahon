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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import tachiyomi.presentation.core.util.collectAsState

/**
 * Draws [cursor].
 *
 * @param reading while false, the time does not count towards the estimated position
 * @param boxes the text is in separate boxes, whose order can be shown
 */
@Composable
fun LookupCursorOverlay(
    cursor: LookupCursor,
    reading: Boolean,
    boxes: Boolean = false,
) {
    LifecycleResumeEffect(reading) {
        if (reading) cursor.timer.resume()
        onPauseOrDispose { cursor.timer.pause() }
    }
    if (!cursor.visible) return
    val preferences = cursor.preferences
    val style by preferences.cursorStyle().collectAsState()
    val wholeWord by preferences.cursorWholeWord().collectAsState()
    val markBoxes by preferences.markBoxes().collectAsState()
    val color = MaterialTheme.colorScheme.primary
    var origin by remember { mutableStateOf(Offset.Zero) }
    Spacer(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .onGloballyPositioned { origin = it.positionInWindow() }
            .drawBehind {
                val line = BOX_LINE.toPx()
                if (boxes && markBoxes) {
                    val dashes = PathEffect.dashPathEffect(floatArrayOf(line * DASH, line * GAP))
                    listOf(cursor.nextBox(forward = false) to dashes, cursor.nextBox(forward = true) to null)
                        .forEach { (box, effect) ->
                            val rect = box?.translate(-origin)?.inflate(line * GAP) ?: return@forEach
                            drawRect(color, rect.topLeft, rect.size, style = Stroke(line, pathEffect = effect))
                        }
                }
                cursor.rects(wholeWord).forEach {
                    // In proportion to the characters, with some room so that no line touches them.
                    val room = (if (cursor.vertical) it.width else it.height) * ROOM
                    val thin = room.coerceIn(THINNEST.toPx(), THICKEST.toPx())
                    val text = it.translate(-origin)
                    val rect = text.inflate(room)
                    when (style) {
                        CursorStyle.HIGHLIGHT -> drawRect(color, rect.topLeft, rect.size, alpha = HIGHLIGHT_ALPHA)
                        CursorStyle.BOX -> rect.inflate(thin / 2).let { box ->
                            drawRect(color, box.topLeft, box.size, style = Stroke(thin))
                        }
                        CursorStyle.UNDERLINE -> if (cursor.vertical) {
                            drawRect(color, Offset(rect.left - thin, text.top), Size(thin, text.height))
                        } else {
                            drawRect(color, Offset(text.left, rect.bottom), Size(text.width, thin))
                        }
                    }
                }
            },
    )
}

private const val HIGHLIGHT_ALPHA = 0.35f

/** Around the text, next to the size of its characters. */
private const val ROOM = 0.05f

/** Of an underline or the box around a character. */
private val THINNEST = 1.dp
private val THICKEST = 2.dp

/** Around whole text boxes, with dashes and gaps in proportion. */
private val BOX_LINE = 3.dp
private const val DASH = 3
private const val GAP = 2
