package androidx.compose.foundation.layout

import androidx.compose.ui.unit.dp

/**
 * Desktop shims: Android-only unsafe inset helpers. Desktop windows have no
 * system-bar overlays, so these are empty insets.
 */
val WindowInsets.Companion.statusBarsIgnoringVisibility: WindowInsets
    get() = WindowInsets(0.dp)

val WindowInsets.Companion.navigationBarsIgnoringVisibility: WindowInsets
    get() = WindowInsets(0.dp)

val WindowInsets.Companion.systemBarsIgnoringVisibility: WindowInsets
    get() = WindowInsets(0.dp)

val WindowInsets.Companion.displayCutout: WindowInsets
    get() = WindowInsets(0.dp)
