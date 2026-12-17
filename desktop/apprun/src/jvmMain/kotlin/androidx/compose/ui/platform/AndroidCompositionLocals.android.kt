package androidx.compose.ui.platform

import android.content.Context
import android.content.res.Resources
import android.view.View
import androidx.compose.runtime.compositionLocalOf

/**
 * Desktop shims for Android-only CompositionLocals. The file name gives the
 * facade class AndroidCompositionLocals_androidKt, matching the Android
 * Compose UI artifact that Android-variant libraries (Haze) link against.
 * Desktop provides a plain Context implementation at runtime.
 */
val LocalContext = compositionLocalOf<Context> {
    error("LocalContext not provided")
}

val LocalView = compositionLocalOf<View> { error("LocalView not provided on desktop") }

val LocalResources = compositionLocalOf<Resources> { error("LocalResources not provided on desktop") }
