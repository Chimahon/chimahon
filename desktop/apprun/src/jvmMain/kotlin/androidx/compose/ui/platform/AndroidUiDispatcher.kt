package androidx.compose.ui.platform

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers

/**
 * Desktop shim: AndroidUiDispatcher.Main (Android-only Compose UI class the
 * Android paging-compose variant references). Desktop Main is the Swing
 * dispatcher.
 */
class AndroidUiDispatcher private constructor() {
    companion object {
        val Main: CoroutineContext
            get() = Dispatchers.Main
    }
}
