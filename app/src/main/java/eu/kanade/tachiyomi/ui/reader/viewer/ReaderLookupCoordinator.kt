package eu.kanade.tachiyomi.ui.reader.viewer

import android.content.Context
import android.graphics.Bitmap
import chimahon.DictionaryPaths
import chimahon.DictionaryRepository
import chimahon.DictionaryStyle
import chimahon.LookupResult
import chimahon.anki.AnkiProfile
import chimahon.diagnostics.LookupProfiler
import eu.kanade.tachiyomi.ui.dictionary.LookupProfilingAndroid
import eu.kanade.tachiyomi.ui.dictionary.compose.DictionaryPlanBuilder
import eu.kanade.tachiyomi.ui.dictionary.compose.DictionaryPlanSlot
import eu.kanade.tachiyomi.ui.dictionary.compose.RenderPlan
import eu.kanade.tachiyomi.ui.dictionary.compose.glossaryLookupDispatcher
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryPaths
import eu.kanade.tachiyomi.ui.dictionary.orderLookupResultsForDisplay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/** Snapshot of popup geometry settings so [ReaderLookupCoordinator] computes exact incoming layout upfront. */
internal data class PopupLayoutConfig(
    val screenWidthPx: Float,
    val screenHeightPx: Float,
    val popupWidthPx: Float,
    val popupHeightPx: Float,
    val popupMode: String,
    val paddingPx: Float,
    val gapPx: Float,
    val minShrinkWidthPx: Float,
    val minShrinkHeightPx: Float,
    val avoidCoveringText: Boolean,
)

/** Complete metadata payload pushed directly to [OcrLookupPopup]'s session with zero Compose recompositions. */
internal data class DirectSessionPayload(
    val generation: Long,
    val frameId: String,
    val query: String,
    val sentence: String,
    val sentenceOffset: Int,
    val orderedResults: List<LookupResult>,
    val styles: List<DictionaryStyle>,
    val profilingId: Long,
    val planSlot: DictionaryPlanSlot,
    val profile: AnkiProfile,
    val layout: PopupLayoutResult?,
    val screenshot: Bitmap?,
    val mediaRequest: chimahon.anki.AnkiMediaRequest?,
)

/**
 * Direct zero-hop UI callback registered by [OcrLookupPopup] so Card 0 binds straight into the
 * attached [NativeDictionaryListView] and updates layout/draw-phase positioning and session
 * metadata on `Main.immediate` with ZERO Compose recompositions.
 */
internal interface DirectPopupPushHandler {
    fun isDirectReady(): Boolean
    fun onDirectPlan(
        payload: DirectSessionPayload,
        plan: RenderPlan,
        isPartial: Boolean,
        firstFrameLatch: CountDownLatch?,
    ): Boolean

    fun onDirectDismiss()
    fun currentDisplayedLayout(): PopupLayoutResult?
}

/**
 * Opaque bridge allowing [OcrLookupPopup] to publish its current layout/plan config and direct
 * view push target to [ReaderLookupCoordinator].
 */
class ReaderPlanBridge {
    internal val planBuilder = AtomicReference<DictionaryPlanBuilder?>(null)
    internal val layoutConfig = AtomicReference<PopupLayoutConfig?>(null)
    internal val directHandler = AtomicReference<DirectPopupPushHandler?>(null)
    internal val pendingIncomingLayout = AtomicReference<PopupLayoutResult?>(null)
    @Volatile
    internal var groupTerms: Boolean = true

    internal fun isDirectReady(): Boolean =
        planBuilder.get() != null &&
            layoutConfig.get() != null &&
            directHandler.get()?.isDirectReady() == true

    internal fun publish(
        builder: DictionaryPlanBuilder,
        groupTerms: Boolean,
        layoutConfig: PopupLayoutConfig? = null,
    ) {
        planBuilder.set(builder)
        this.groupTerms = groupTerms
        if (layoutConfig != null) {
            this.layoutConfig.set(layoutConfig)
        }
    }

    internal fun attachDirectHandler(handler: DirectPopupPushHandler?) {
        directHandler.set(handler)
    }

    internal fun computeIncomingLayout(
        anchorX: Float,
        anchorY: Float,
        anchorWidth: Float,
        anchorHeight: Float,
        isVertical: Boolean,
    ): PopupLayoutResult? {
        val cfg = layoutConfig.get() ?: return null
        if (cfg.screenWidthPx <= 0f || cfg.screenHeightPx <= 0f) return null
        return computePopupLayout(
            anchorX = anchorX,
            anchorY = anchorY,
            anchorWidth = anchorWidth,
            anchorHeight = anchorHeight,
            screenWidthPx = cfg.screenWidthPx,
            screenHeightPx = cfg.screenHeightPx,
            popupWidthPx = cfg.popupWidthPx,
            popupHeightPx = cfg.popupHeightPx,
            isVertical = isVertical,
            popupMode = cfg.popupMode,
            paddingPx = cfg.paddingPx,
            gapPx = cfg.gapPx,
            minShrinkWidthPx = cfg.minShrinkWidthPx,
            minShrinkHeightPx = cfg.minShrinkHeightPx,
            avoidCoveringText = cfg.avoidCoveringText,
            isRecursiveChild = false,
        )
    }

    internal fun overlapsDisplayedPopup(
        left: Float,
        top: Float,
        width: Float,
        height: Float,
    ): Boolean {
        val displayed = directHandler.get()?.currentDisplayedLayout()
            ?: pendingIncomingLayout.get()
            ?: return true
        val right = left + maxOf(width, 1f)
        val bottom = top + maxOf(height, 1f)
        return left < displayed.x + displayed.widthPx &&
            right > displayed.x &&
            top < displayed.y + displayed.heightPx &&
            bottom > displayed.y
    }
}

/**
 * Shared reader lookup orchestrator for Novel ([ChimaReaderActivity]) and Manga/Webtoon
 * ([ReaderActivity]) hosts.
 */
internal class ReaderLookupCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val repository: DictionaryRepository,
    private val resolveProfile: () -> AnkiProfile,
) {
    internal data class StartedLookup(
        val generation: Long,
        val frameId: String,
        val profile: AnkiProfile,
        val deferred: Deferred<DictionaryRepository.LookupResult2>,
        val profilingId: Long,
    )

    @Volatile
    var cachedProfile: AnkiProfile? = null
        private set

    @Volatile
    private var cachedPaths: DictionaryPaths? = null

    @Volatile
    private var cachedRevision: Long = 0L

    /** Opaque bridge populated by [OcrLookupPopup] for immediate off-main Card 0 prep & direct push. */
    val planBridge = ReaderPlanBridge()

    private val generationCounter = AtomicLong(0L)
    private var activeDeferred: Deferred<DictionaryRepository.LookupResult2>? = null
    private var activePlanJob: Job? = null
    private var activePlanSlot: DictionaryPlanSlot? = null

    val currentGeneration: Long
        get() = generationCounter.get()

    fun seed(profile: AnkiProfile, paths: DictionaryPaths) {
        cachedProfile = profile
        cachedPaths = paths
        cachedRevision = paths.revision
    }

    fun invalidate() {
        cachedProfile = null
        cachedPaths = null
        cachedRevision = 0L
    }

    fun getOrRefreshPaths(): Pair<AnkiProfile, DictionaryPaths> {
        val profile = cachedProfile ?: resolveProfile().also { cachedProfile = it }
        val dirRevision = File(context.getExternalFilesDir(null), "dictionaries").lastModified()
        val paths = cachedPaths?.takeIf { cachedRevision == dirRevision }
            ?: getDictionaryPaths(context, profile).also {
                cachedPaths = it
                cachedRevision = dirRevision
            }
        return profile to paths
    }

    fun startLookup(
        lookupString: String,
        sentence: String = "",
        sentenceOffset: Int = 0,
        anchorX: Float = Float.NaN,
        anchorY: Float = Float.NaN,
        anchorWidth: Float = 0f,
        anchorHeight: Float = 0f,
        isVertical: Boolean = false,
        screenshot: Bitmap? = null,
        mediaRequest: chimahon.anki.AnkiMediaRequest? = null,
        onDirectReveal: ((generation: Long, profilingId: Long) -> Unit)? = null,
        onResult: (suspend (generation: Long, result: DictionaryRepository.LookupResult2?) -> Unit)? = null,
    ): StartedLookup {
        cancelInternal(advanceGeneration = false, dismissDirect = false)
        val generation = generationCounter.incrementAndGet()
        val frameId = UUID.randomUUID().toString()

        LookupProfilingAndroid.install(context)
        val profilingId = LookupProfiler.start(lookupString)
        val (profile, termPaths) = LookupProfiler.section(profilingId, "host.paths") {
            getOrRefreshPaths()
        }
        LookupProfiler.mark(profilingId, "repo.queued")

        val incomingLayout = if (!anchorX.isNaN() && !anchorY.isNaN()) {
            planBridge.computeIncomingLayout(anchorX, anchorY, anchorWidth, anchorHeight, isVertical)
        } else {
            null
        }
        planBridge.pendingIncomingLayout.set(incomingLayout)
        val baseBuilder = planBridge.planBuilder.get()
        val planBuilder = if (baseBuilder != null) {
            val targetWidth = incomingLayout?.widthPx?.roundToInt() ?: baseBuilder.layout.viewportWidth
            baseBuilder.withViewportWidth(targetWidth, profile)
        } else {
            null
        }
        val viewportHeightPx = incomingLayout?.heightPx?.roundToInt() ?: 0

        // Run lookups on their own dedicated pool so renderer batches can never starve taps.
        val deferred = scope.async(glossaryLookupDispatcher) {
            repository.lookupWithSearchResolution(
                lookupString,
                termPaths,
                profile,
                profilingId = profilingId,
            )
        }
        activeDeferred = deferred

        // Continue directly on the lookup worker the instant lookup resolves — zero Compose bounce.
        // Card 0 is grouped directly in Kotlin (<0.5ms) inside DictionaryPlanBuilder.prepare, then
        // pushed straight to the attached NativeDictionaryListView; onResult runs in the same job.
        val directReady = planBridge.isDirectReady() && planBuilder != null
        if (directReady || onResult != null) {
            activePlanJob = scope.launch(glossaryLookupDispatcher) {
                val result = try {
                    deferred.await()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (generationCounter.get() == generation) onResult?.invoke(generation, null)
                    return@launch
                }
                if (generationCounter.get() != generation) return@launch
                if (directReady && planBuilder != null) {
                    LookupProfiler.mark(result.profilingId, "results.await")
                    val ordered = LookupProfiler.section(result.profilingId, "results.order") {
                        orderLookupResultsForDisplay(result.results, profile, context)
                    }
                    if (generationCounter.get() != generation) return@launch
                    if (ordered.isNotEmpty()) {
                        var revealed = false
                        val created = DictionaryPlanSlot(scope).also { activePlanSlot = it }
                        val payload = DirectSessionPayload(
                            generation = generation,
                            frameId = frameId,
                            query = ordered.firstOrNull()?.matched ?: lookupString,
                            sentence = sentence,
                            sentenceOffset = sentenceOffset,
                            orderedResults = ordered,
                            styles = result.styles,
                            profilingId = result.profilingId,
                            planSlot = created,
                            profile = profile,
                            layout = incomingLayout,
                            screenshot = screenshot,
                            mediaRequest = mediaRequest,
                        )
                        fun pushDirect(plan: RenderPlan, isPartial: Boolean) {
                            if (generationCounter.get() != generation) return
                            val handler = planBridge.directHandler.get() ?: return
                            val bound = handler.onDirectPlan(
                                payload = payload,
                                plan = plan,
                                isPartial = isPartial,
                                firstFrameLatch = if (isPartial) created.firstFrame else null,
                            )
                            if (bound && !revealed) {
                                revealed = true
                                onDirectReveal?.invoke(generation, result.profilingId)
                            }
                        }
                        created.start(
                            builder = planBuilder,
                            results = ordered,
                            styles = result.styles,
                            id = result.profilingId,
                            entryJsons = null,
                            onPartial = { partial -> pushDirect(partial, isPartial = true) },
                            onComplete = { full -> pushDirect(full, isPartial = false) },
                            viewportHeightPx = viewportHeightPx,
                        )
                    }
                }
                if (generationCounter.get() == generation) {
                    onResult?.invoke(generation, result)
                }
            }
        }

        return StartedLookup(
            generation = generation,
            frameId = frameId,
            profile = profile,
            deferred = deferred,
            profilingId = profilingId,
        )
    }

    fun cancel() {
        cancelInternal(advanceGeneration = true, dismissDirect = true)
    }

    private fun cancelInternal(advanceGeneration: Boolean, dismissDirect: Boolean) {
        if (advanceGeneration) {
            generationCounter.incrementAndGet()
        }
        if (dismissDirect) {
            planBridge.pendingIncomingLayout.set(null)
            planBridge.directHandler.get()?.onDirectDismiss()
        }
        activePlanJob?.cancel()
        activePlanJob = null
        activePlanSlot?.cancel()
        activePlanSlot = null
        activeDeferred?.cancel()
        activeDeferred = null
    }
}
