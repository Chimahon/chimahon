package tachiyomi.presentation.core.util

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * True when running inside the Compose Desktop host (`desktop/apprun`).
 * Always false on Android builds.
 */
val LocalIsDesktop = staticCompositionLocalOf { false }

/**
 * Shared layout dimensions and flags tuned per host.
 * Default values match Android's existing layout verbatim so Android stays unchanged.
 */
@Immutable
data class LayoutTokens(
    val chapterRowVerticalPadding: Dp = 12.dp,
    val chapterRowHorizontalPadding: Dp = 16.dp,
    val singleLineChapterRow: Boolean = false,
    val inlineDescriptionCaret: Boolean = false,
    val compactMenus: Boolean = false,
)

val LocalLayoutTokens = staticCompositionLocalOf { LayoutTokens() }

/**
 * Desktop-only focus restoration + Home/End keyboard scrolling for shared [LazyListState] lists.
 * No-op on Android (`LocalIsDesktop.current == false`).
 */
fun Modifier.desktopListNavigation(state: LazyListState): Modifier = composed {
    if (!LocalIsDesktop.current) return@composed this
    val scope = rememberCoroutineScope()
    this
        .focusRestorer()
        .onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || event.isCtrlPressed) return@onKeyEvent false
            when (event.key) {
                Key.MoveHome -> {
                    scope.launch { state.animateScrollToItem(0) }
                    true
                }
                Key.MoveEnd -> {
                    val lastIndex = (state.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                    scope.launch { state.animateScrollToItem(lastIndex) }
                    true
                }
                else -> false
            }
        }
}

/**
 * Desktop-only focus restoration + Home/End keyboard scrolling for shared [LazyGridState] grids.
 * No-op on Android (`LocalIsDesktop.current == false`).
 */
fun Modifier.desktopGridNavigation(state: LazyGridState): Modifier = composed {
    if (!LocalIsDesktop.current) return@composed this
    val scope = rememberCoroutineScope()
    this
        .focusRestorer()
        .onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || event.isCtrlPressed) return@onKeyEvent false
            when (event.key) {
                Key.MoveHome -> {
                    scope.launch { state.animateScrollToItem(0) }
                    true
                }
                Key.MoveEnd -> {
                    val lastIndex = (state.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                    scope.launch { state.animateScrollToItem(lastIndex) }
                    true
                }
                else -> false
            }
        }
}
