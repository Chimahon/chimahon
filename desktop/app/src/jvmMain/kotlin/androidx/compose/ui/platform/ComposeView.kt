package androidx.compose.ui.platform

import android.content.Context

/** Desktop shim: hosts a composition inside a View; the AndroidView leaf composes it. */
class ComposeView(context: Context) : AbstractComposeView(context)

sealed class ViewCompositionStrategy {
    object DisposeOnDetachedFromWindow : ViewCompositionStrategy()
    object DisposeOnDetachedFromWindowOrReleasedFromPool : ViewCompositionStrategy()
    object DisposeOnLifecycleDestroyed : ViewCompositionStrategy()
    object DisposeOnViewTreeLifecycleDestroyed : ViewCompositionStrategy()
}
