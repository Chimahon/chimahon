package androidx.compose.foundation.text

import androidx.compose.runtime.compositionLocalOf
import java.util.concurrent.Executor

/** Desktop shim: background text measurement executor (Android-only optimization). */
val LocalBackgroundTextMeasurementExecutor = compositionLocalOf<Executor> {
    Executor { it.run() }
}
