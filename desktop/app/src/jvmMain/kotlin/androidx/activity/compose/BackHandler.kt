package androidx.activity.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState

/**
 * Desktop back handling: [BackHandler] registrations are dispatched by
 * `desktop.input.DesktopKeyRouting` when Escape is pressed. The most recently
 * registered enabled handler wins, mirroring OnBackPressedDispatcher ordering
 * closely enough for modal/selection cases.
 */
object DesktopBackDispatcher {

    class Entry(
        val isEnabled: () -> Boolean,
        val onBack: () -> Unit,
    )

    private val entries = mutableListOf<Entry>()

    @Synchronized
    fun register(entry: Entry) {
        entries += entry
    }

    @Synchronized
    fun unregister(entry: Entry) {
        entries -= entry
    }

    /** Returns true when an enabled handler consumed the back press. */
    fun dispatch(): Boolean {
        val snapshot: List<Entry>
        synchronized(this) {
            snapshot = entries.toList()
        }
        for (entry in snapshot.asReversed()) {
            if (entry.isEnabled()) {
                entry.onBack()
                return true
            }
        }
        return false
    }
}

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val currentEnabled = rememberUpdatedState(enabled)
    val currentOnBack = rememberUpdatedState(onBack)
    DisposableEffect(Unit) {
        val entry = DesktopBackDispatcher.Entry(
            isEnabled = { currentEnabled.value },
            onBack = { currentOnBack.value() },
        )
        DesktopBackDispatcher.register(entry)
        onDispose { DesktopBackDispatcher.unregister(entry) }
    }
}
