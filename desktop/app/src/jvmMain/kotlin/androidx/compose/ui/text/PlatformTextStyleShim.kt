package androidx.compose.ui.text

/**
 * Desktop shim: Android's PlatformTextStyle has `includeFontPadding`
 * (Android-only text metric). Desktop ignores it.
 */
fun PlatformTextStyle(
    includeFontPadding: Boolean? = null,
    lineHeightStyle: Any? = null,
): PlatformTextStyle = PlatformTextStyle(
    spanStyle = null,
    paragraphStyle = null,
)
