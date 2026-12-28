package eu.kanade.tachiyomi.ui.dictionary

import android.content.Context
import chimahon.renderer.DictionaryCore
import eu.kanade.tachiyomi.ui.dictionary.compose.glossaryPrimaryWorker
import eu.kanade.tachiyomi.ui.dictionary.compose.preloadDictionaryBaseCss
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight background warmup for the dictionary renderer: runs on the pinned Card 0 worker
 * (`DictRenderer-0`) so `libdictionary_core.so`, `base.css`, `dictionary_system_fonts`, and
 * `thread_local FontCache` (FreeType/HarfBuzz faces) are already hot before Tap #1.
 */
internal object DictionaryNativeWarmup {
    private val started = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + glossaryPrimaryWorker)

    fun warm(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        scope.launch {
            runCatching {
                val baseCss = preloadDictionaryBaseCss(appContext)
                val density = appContext.resources.displayMetrics.density.coerceAtLeast(1f)
                val ctx = DictionaryCore.openBatch(
                    css = arrayOf(baseCss),
                    fontSize = 16f,
                    dark = false,
                    expandDetails = false,
                    compactGlossary = false,
                    language = "ja",
                    openDetails = null,
                    defaultFontFamily = "sans-serif",
                    eInkMode = false,
                )
                if (ctx != 0L) {
                    try {
                        val drawing = DictionaryCore.prepareDrawing(
                            context = ctx,
                            sources = arrayOf("<span>あA</span>"),
                            typedSources = arrayOf(null),
                            sheets = intArrayOf(0),
                            widths = floatArrayOf(300f),
                            definitionIndices = intArrayOf(0),
                            dictionaryNames = arrayOf(""),
                            foreground = 0xFF000000.toInt(),
                            border = 0xFF888888.toInt(),
                        )
                        if (drawing != 0L) {
                            try {
                                DictionaryCore.measurePortable(drawing, density, emptyArray(), IntArray(0))
                                DictionaryCore.finishDrawing(drawing)
                            } finally {
                                DictionaryCore.closeDrawing(drawing)
                            }
                        }
                    } finally {
                        DictionaryCore.closeContext(ctx)
                    }
                }
            }
        }
    }
}
