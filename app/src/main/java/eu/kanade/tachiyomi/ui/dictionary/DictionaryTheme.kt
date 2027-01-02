package eu.kanade.tachiyomi.ui.dictionary

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.materialkolor.PaletteStyle
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.presentation.theme.colorscheme.CustomColorScheme
import eu.kanade.presentation.theme.getThemeColorScheme
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private class DictionaryColorSchemeSnapshot(
    val isDark: Boolean,
    val isAmoled: Boolean,
    val seedColor: Int,
    val scheme: ColorScheme,
) {
    fun matches(dark: Boolean, amoled: Boolean, seed: Int) =
        isDark == dark && isAmoled == amoled && seedColor == seed
}

private val dictionaryColorSchemeLock = Any()
@Volatile private var dictionaryColorSchemeSnapshot: DictionaryColorSchemeSnapshot? = null

fun getDictionaryColorScheme(
    isDark: Boolean,
    isAmoled: Boolean,
    seedColor: Int,
): ColorScheme {
    dictionaryColorSchemeSnapshot?.let { if (it.matches(isDark, isAmoled, seedColor)) return it.scheme }
    return synchronized(dictionaryColorSchemeLock) {
        dictionaryColorSchemeSnapshot?.takeIf { it.matches(isDark, isAmoled, seedColor) }?.scheme ?: run {
            val scheme = CustomColorScheme(Color(seedColor), PaletteStyle.TonalSpot)
                .getColorScheme(isDark, isAmoled, false)
            dictionaryColorSchemeSnapshot = DictionaryColorSchemeSnapshot(isDark, isAmoled, seedColor, scheme)
            scheme
        }
    }
}

fun getAppThemeColorScheme(context: Context, isDark: Boolean, isAmoled: Boolean): ColorScheme {
    return getThemeColorScheme(
        context = context,
        appTheme = Injekt.get<UiPreferences>().appTheme().get(),
        isDark = isDark,
        isAmoled = isAmoled,
    )
}

/**
 * Resolved color settings for dictionary popups and the dictionary tab.
 *
 * Theme mode `"app"` follows Appearance → App theme, but is overridden by:
 * - dictionary custom color
 * - e-ink mode
 * - [forceDefaultTheme]
 */
data class DictionaryThemeResolved(
    val isDark: Boolean,
    val isAmoled: Boolean,
    val seedColor: Int,
    val useAppTheme: Boolean,
)

fun resolveDictionaryTheme(
    themeMode: String,
    customColor: Int,
    eInkMode: Boolean,
    forceDefaultTheme: Boolean,
    systemIsDark: Boolean,
    appThemeMode: ThemeMode,
    appAmoled: Boolean,
    appColorTheme: Int,
): DictionaryThemeResolved {
    val useAppTheme = themeMode == "app" && !eInkMode && !forceDefaultTheme
    val hasCustomColor = customColor != 0 && !forceDefaultTheme && !useAppTheme
    val seedColor = if (hasCustomColor) customColor else appColorTheme
    val appIsDark = when (appThemeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> systemIsDark
    }
    val isAmoled = when {
        useAppTheme -> appAmoled
        themeMode == "pure_black" -> true
        else -> false
    }
    val isDark = when {
        themeMode == "app" && !forceDefaultTheme -> appIsDark
        themeMode == "dark" || themeMode == "pure_black" -> true
        themeMode == "light" -> false
        hasCustomColor && !eInkMode -> Color(seedColor).luminance() < 0.5f
        else -> systemIsDark
    }
    return DictionaryThemeResolved(
        isDark = isDark,
        isAmoled = isAmoled,
        seedColor = seedColor,
        useAppTheme = useAppTheme,
    )
}
