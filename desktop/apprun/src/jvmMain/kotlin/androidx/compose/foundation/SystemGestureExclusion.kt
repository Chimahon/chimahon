package androidx.compose.foundation

import androidx.compose.ui.Modifier

/** Desktop shim: Android system gesture exclusion (no-op on desktop). */
fun Modifier.systemGestureExclusion(): Modifier = this
