package androidx.lifecycle

import android.view.View
import java.util.WeakHashMap

object ViewTreeViewModelStoreOwner {
    private val owners = WeakHashMap<View, ViewModelStoreOwner>()

    @JvmStatic
    fun set(view: View, viewModelStoreOwner: ViewModelStoreOwner?) {
        if (viewModelStoreOwner == null) {
            owners.remove(view)
        } else {
            owners[view] = viewModelStoreOwner
        }
    }

    @JvmStatic
    fun get(view: View): ViewModelStoreOwner? {
        var current: View? = view
        while (current != null) {
            owners[current]?.let { return it }
            current = current.parent as? View
        }
        return null
    }
}

fun View.setViewTreeViewModelStoreOwner(viewModelStoreOwner: ViewModelStoreOwner?) {
    ViewTreeViewModelStoreOwner.set(this, viewModelStoreOwner)
}

fun View.findViewTreeViewModelStoreOwner(): ViewModelStoreOwner? = ViewTreeViewModelStoreOwner.get(this)
