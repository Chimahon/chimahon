package androidx.compose.material3

import android.content.Context
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme

/**
 * Desktop shims: Android dynamic colour (Material You) is OS-provided. Desktop
 * falls back to the default schemes; production reads the Windows accent colour.
 */
fun dynamicDarkColorScheme(context: Context) = darkColorScheme()

fun dynamicLightColorScheme(context: Context) = lightColorScheme()
