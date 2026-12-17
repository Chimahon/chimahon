package androidx.compose.ui.platform

import android.content.ClipData
import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup
import androidx.compose.runtime.Composable

/**
 * Desktop shim: Android's base for hosting Compose inside a View. `Content()` is
 * open here (Android subclasses may just call setContent in init).
 */
abstract class AbstractComposeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : ViewGroup(context, attrs) {

    private var content: (@Composable () -> Unit)? = null

    @Composable
    open fun Content() {
        content?.invoke()
    }

    fun setContent(content: @Composable () -> Unit) {
        this.content = content
    }

    fun setViewCompositionStrategy(strategy: ViewCompositionStrategy) {}

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {}
}

/** Desktop shim: Android clipboard entry wrapper. */
fun ClipData.toClipEntry(): ClipEntry = ClipEntry(this)
