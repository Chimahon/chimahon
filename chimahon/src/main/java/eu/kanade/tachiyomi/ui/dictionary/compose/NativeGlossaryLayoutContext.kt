package eu.kanade.tachiyomi.ui.dictionary.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Immutable popup facts shared by preparation and mounting, never mutable worker resources. */
public fun nativeLanguageTag(code: String): String {
    val trimmed = code.trim()
    return when {
        trimmed.isEmpty() -> "ja"
        trimmed.startsWith("zh", ignoreCase = true) -> if (trimmed.contains("TW", ignoreCase = true) ||
            trimmed.contains("HK", ignoreCase = true) || trimmed.contains("MO", ignoreCase = true) ||
            trimmed.contains("Hant", ignoreCase = true)) "zh-Hant" else "zh-Hans"
        trimmed.startsWith("ko", ignoreCase = true) -> "ko"
        trimmed.startsWith("ja", ignoreCase = true) -> "ja"
        else -> trimmed
    }
}

public class NativeGlossaryLayoutContext(
    val style: TextStyle,
    val density: Density,
    val direction: LayoutDirection,
    val resolver: FontFamily.Resolver,
    val secondary: Color,
    val border: Color,
    val viewportWidth: Int,
    val fontFiles: List<Pair<String, Int>> = emptyList(),
    val language: String = "ja",
    /** The imported dictionary font, so Compose-drawn entry text uses it like the WebView. */
    val fontFamily: FontFamily? = null,
    /** Show senses inline with compact separators, mirroring the WebView layout mode. */
    val compactGlossary: Boolean = false,
    /** Show each definition tag once per dictionary, mirroring the WebView compact tags mode. */
    val compactTags: Boolean = false,
    /** Generic platform font family ("sans-serif" or "serif") matching the WebView base font. */
    val defaultFontFamily: String = "sans-serif",
    /** E-Ink mode flag mirrored onto html[data-chima-eink-mode="true"]. */
    val eInk: Boolean = false,
) {
    init { require(viewportWidth >= 0 && viewportWidth != Constraints.Infinity) }

    private val singleWidth = with(density) {
        // LazyColumn already supplies the 4dp/12dp content padding.
        (viewportWidth - 4.dp.roundToPx() - 12.dp.roundToPx()).coerceAtLeast(1)
    }
    private val multipleWidth = with(density) { (singleWidth - 16.dp.roundToPx()).coerceAtLeast(1) }

    fun glossaryWidth(multiple: Boolean): Int = if (multiple) multipleWidth else singleWidth

    fun createResources(): NativePreparationStats = NativePreparationStats()

}
