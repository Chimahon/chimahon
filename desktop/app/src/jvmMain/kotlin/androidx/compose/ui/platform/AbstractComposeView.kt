package androidx.compose.ui.platform

import android.content.ClipData
import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.IntSize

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

    /** Size of the composed content, reported by the host that draws it. */
    var contentSize = IntSize.Zero
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    @Composable
    open fun Content() {
        content?.invoke()
    }

    fun setContent(content: @Composable () -> Unit) {
        this.content = content
    }

    fun setViewCompositionStrategy(strategy: ViewCompositionStrategy) {}

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(contentSize.width, widthMeasureSpec),
            resolveSize(contentSize.height, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {}
}

/** Desktop shim: Android clipboard entry wrapper. */
fun ClipData.toClipEntry(): ClipEntry = ClipEntry(this)
