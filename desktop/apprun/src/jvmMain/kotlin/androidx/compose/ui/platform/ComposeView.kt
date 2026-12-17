package androidx.compose.ui.platform

import android.content.Context
import android.view.View
import androidx.compose.runtime.Composable

/**
 * Desktop shim: Android's ComposeView hosts a composition inside a View.
 * Desktop uses Compose directly; this exists for shared utility code.
 */
class ComposeView(context: Context) : View(context) {
    fun setContent(content: @Composable () -> Unit) {}

    fun setViewCompositionStrategy(strategy: ViewCompositionStrategy) {}
}

sealed class ViewCompositionStrategy {
    object DisposeOnDetachedFromWindow : ViewCompositionStrategy()
    object DisposeOnDetachedFromWindowOrReleasedFromPool : ViewCompositionStrategy()
    object DisposeOnLifecycleDestroyed : ViewCompositionStrategy()
    object DisposeOnViewTreeLifecycleDestroyed : ViewCompositionStrategy()
}
