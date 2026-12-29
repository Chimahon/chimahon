package androidx.savedstate

import android.view.View
import java.util.WeakHashMap

object ViewTreeSavedStateRegistryOwner {
    private val owners = WeakHashMap<View, SavedStateRegistryOwner>()

    @JvmStatic
    fun set(view: View, owner: SavedStateRegistryOwner?) {
        if (owner == null) {
            owners.remove(view)
        } else {
            owners[view] = owner
        }
    }

    @JvmStatic
    fun get(view: View): SavedStateRegistryOwner? {
        var current: View? = view
        while (current != null) {
            owners[current]?.let { return it }
            current = current.parent as? View
        }
        return null
    }
}

fun View.setViewTreeSavedStateRegistryOwner(owner: SavedStateRegistryOwner?) {
    ViewTreeSavedStateRegistryOwner.set(this, owner)
}

fun View.findViewTreeSavedStateRegistryOwner(): SavedStateRegistryOwner? = ViewTreeSavedStateRegistryOwner.get(this)
