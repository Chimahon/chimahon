package tachiyomi.presentation.core.theme

import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.FloatingActionButtonElevation
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider

/**
 * Global E-Ink display optimization mode provided by `TachiyomiTheme`.
 * When `true`, UI components should eliminate motion/animations, translucent scrims,
 * drop shadows, ripples, and overscroll glow, and use crisp monochrome borders.
 */
val LocalEInkMode = staticCompositionLocalOf { false }

private fun clearDialogWindowDim(view: View) {
    val window = generateSequence(view.parent) { it.parent }
        .filterIsInstance<DialogWindowProvider>()
        .firstOrNull()
        ?.window
        ?: return
    window.setDimAmount(0f)
    window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
}

/**
 * Removes Android dialog window background dimming while [LocalEInkMode] is active so
 * sheets and dialogs do not force a full-screen gray dither refresh on E-Ink panels.
 */
@Composable
fun DisableEInkDialogDim() {
    if (!LocalEInkMode.current) return
    val view = LocalView.current
    SideEffect {
        clearDialogWindowDim(view)
    }
    LaunchedEffect(view) {
        clearDialogWindowDim(view)
    }
}

@Composable
fun eInkBorder(width: Dp = 1.dp): BorderStroke? =
    if (LocalEInkMode.current) BorderStroke(width, MaterialTheme.colorScheme.outline) else null

@Composable
fun Modifier.eInkOutline(
    shape: Shape = RectangleShape,
    width: Dp = 1.dp,
): Modifier = eInkBorder(width)?.let { border(it, shape) } ?: this

@Composable
fun eInkFabElevation(): FloatingActionButtonElevation =
    if (LocalEInkMode.current) {
        FloatingActionButtonDefaults.elevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp,
        )
    } else {
        FloatingActionButtonDefaults.elevation()
    }

@Composable
fun eInkElevatedCardElevation(): CardElevation =
    if (LocalEInkMode.current) {
        CardDefaults.elevatedCardElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp,
            draggedElevation = 0.dp,
            disabledElevation = 0.dp,
        )
    } else {
        CardDefaults.elevatedCardElevation()
    }
