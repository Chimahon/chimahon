package androidx.compose.ui.platform

import android.content.res.Configuration
import androidx.compose.runtime.compositionLocalOf

/**
 * Desktop shim: Android-only CompositionLocal. Desktop supplies a default
 * portrait configuration; window size adapters can override it.
 */
val LocalConfiguration = compositionLocalOf { Configuration() }
