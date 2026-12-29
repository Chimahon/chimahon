package androidx.lifecycle

import android.view.View
import java.util.WeakHashMap

object ViewTreeLifecycleOwner {
    private val owners = WeakHashMap<View, LifecycleOwner>()

    @JvmStatic
    fun set(view: View, lifecycleOwner: LifecycleOwner?) {
        if (lifecycleOwner == null) {
            owners.remove(view)
        } else {
            owners[view] = lifecycleOwner
        }
    }

    @JvmStatic
    fun get(view: View): LifecycleOwner? {
        var current: View? = view
        while (current != null) {
            owners[current]?.let { return it }
            current = current.parent as? View
        }
        return null
    }
}

fun View.setViewTreeLifecycleOwner(lifecycleOwner: LifecycleOwner?) {
    ViewTreeLifecycleOwner.set(this, lifecycleOwner)
}

fun View.findViewTreeLifecycleOwner(): LifecycleOwner? = ViewTreeLifecycleOwner.get(this)
