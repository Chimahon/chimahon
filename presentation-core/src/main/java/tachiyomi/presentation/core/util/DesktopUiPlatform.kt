package tachiyomi.presentation.core.util

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
