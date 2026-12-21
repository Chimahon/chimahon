package androidx.compose.material3

import android.content.Context
import eu.kanade.presentation.theme.colorscheme.TachiyomiColorScheme

/**
 * Desktop shims: Android dynamic colour (Material You) is OS-provided. Desktop
 * falls back to TachiyomiColorScheme instead of Material3's generic purple.
 */
fun dynamicDarkColorScheme(context: Context) = TachiyomiColorScheme.getColorScheme(
    isDark = true,
    isAmoled = false,
    overrideDarkSurfaceContainers = false,
)

fun dynamicLightColorScheme(context: Context) = TachiyomiColorScheme.getColorScheme(
    isDark = false,
    isAmoled = false,
    overrideDarkSurfaceContainers = false,
)
