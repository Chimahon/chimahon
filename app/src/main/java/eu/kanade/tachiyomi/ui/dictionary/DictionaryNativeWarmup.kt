package eu.kanade.tachiyomi.ui.dictionary

import android.content.Context
import chimahon.renderer.DictionaryCore
import eu.kanade.tachiyomi.ui.dictionary.compose.preloadDictionaryBaseCss
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight background warmup for the native dictionary renderer: loads `libdictionary_core.so`
 * and caches `dictionary/base.css` off the main thread before the first lookup.
 */
internal object DictionaryNativeWarmup {
    private val started = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun warm(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        scope.launch {
            runCatching { DictionaryCore.toString() }
            runCatching { preloadDictionaryBaseCss(appContext) }
        }
    }
}
