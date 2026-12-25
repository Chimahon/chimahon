package eu.kanade.tachiyomi.ui.dictionary.compose

import android.content.Context

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import chimahon.novel.data.FontManager
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import java.util.IdentityHashMap
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chimahon.DictionaryStyle
import chimahon.FrequencyEntry
import chimahon.GlossaryEntry
import chimahon.LookupResult
import chimahon.PitchEntry
import chimahon.anki.AnkiProfile
import chimahon.diagnostics.LookupProfiler
import chimahon.renderer.DictionaryCore
import eu.kanade.tachiyomi.ui.controller.ControllerAction
import eu.kanade.tachiyomi.ui.controller.ControllerPreferences
import eu.kanade.tachiyomi.ui.controller.Direction
import eu.kanade.tachiyomi.ui.controller.PopupControls
import eu.kanade.tachiyomi.ui.controller.wordFinder
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryColorScheme
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryTitle
import eu.kanade.tachiyomi.ui.dictionary.orderLookupResultsForDisplay
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.toImmutableMap
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.abs
import kotlin.math.roundToInt

private val WHITESPACE_REGEX = Regex("\\s+")

@Immutable
internal data class TermCard(
    val expression: String,
    val reading: String,
    val matched: String,
    val deinflected: String,
    val termTags: String,
    val rules: String,
    val process: List<ProcessStep>,
    val dictGroups: List<DictionaryGroup>,
    val frequencies: List<FrequencyEntry>,
    val pitches: List<PitchEntry>,
    /**
     * Index of the lookup result this card was built from. Cards group matching results, so the
     * card position is not the result position; Anki export must use the same result the WebView
     * entry would have used.
     */
    val resultIndex: Int = -1,
)

@Immutable
internal data class ProcessStep(val name: String, val description: String)

@Immutable
internal data class DictionaryGroup(
    val dictName: String,
    val title: String,
    val glosses: List<GlossaryEntry>,
    /**
     * Opaque glossary source identities, aligned with [glosses]. C++ parses each source
     * on the preparation worker; card placement reuses the finished fragments.
     */
    val parsedGlosses: List<List<StructuredNode>> = emptyList(),
)

/** A parsed kanji result, mirroring the WebView's `kanji-renderer.js` model. */
@Immutable
internal data class KanjiCard(
    val character: String,
    val dictName: String,
    val onyomi: List<String>,
    val kunyomi: List<String>,
    val tags: List<String>,
    val definitions: List<String>,
    val stats: List<Pair<String, String>>,
)

/**
 * Parse a kanji entry JSON string (the same `buildKanjiEntryJson` payload the
 * WebView consumes) into a [KanjiCard] for native rendering.
 */
internal fun parseKanjiEntryJson(json: String): KanjiCard? {
    val kanji: JSONObject = runCatching {
        JSONObject(json).optJSONObject("kanji")
    }.getOrNull() ?: return null
    return runCatching {
        val onyomi = kanji.optJSONArray("onyomi")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        } ?: emptyList()
        val kunyomi = kanji.optJSONArray("kunyomi")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        } ?: emptyList()
        val definitions = kanji.optJSONArray("definitions")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        } ?: emptyList()
        val stats = mutableListOf<Pair<String, String>>()
        kanji.optJSONObject("stats")?.let { obj ->
            obj.keys().forEach { key ->
                val v = obj.optString(key)
                if (v.isNotBlank()) stats.add(key to v)
            }
        }
        KanjiCard(
            character = kanji.optString("character", ""),
            dictName = kanji.optString("dictName", ""),
            onyomi = onyomi,
            kunyomi = kunyomi,
            tags = kanji.optString("tags", "").split(" ").filter { it.isNotBlank() },
            definitions = definitions,
            stats = stats,
        )
    }.getOrNull()
}

/** One entry in the recursive-lookup tab strip. */
data class GlossTab(val label: String, val active: Boolean)

// Four, not one per core: the phone measured 289 ms for 289 documents with the old four
// workers and 343 ms for the same count with eight, so the extra workers only contend.
internal val glossaryWorkerCount: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

internal val glossaryPreparationDispatcher = Dispatchers.Default.limitedParallelism(glossaryWorkerCount)

internal class GlossaryLayoutWork(
    val nodes: List<StructuredNode>,
    val dictionary: String,
    val sourceLength: Int,
    val css: ParsedCss,
    val width: Int,
    val index: Int,
    val definitionIndex: Int = 0,
)


@Immutable
internal class GlossaryPresentation(
    val css: ParsedCss,
    val width: Int,
    val initiallyExpanded: Boolean,
    val definitionTags: List<List<String>>,
)

@Immutable
internal class TermCardPresentation(
    val customOpenNames: Set<String>,
    val groups: List<GlossaryPresentation>,
)

/**
 * Prepares glosses drawn from the shared queue on the calling worker.
 *
 * Owns its native compiler so font and style resources are never touched by two
 * threads at once. `checkCancellation` is bound to the caller's
 * coroutine context so a cancelled lookup stops the work in flight.
 */
internal suspend fun prepareGlossaryBatch(profilingId: Long, nextWork: () -> GlossaryLayoutWork?,
    layout: NativeGlossaryLayoutContext, planId: Long = 0L, workerId: Int = 0): IdentityHashMap<List<StructuredNode>, NativeGlossaryDocument> {
    val caller = currentCoroutineContext()
    return NativeRenderDiagnostics.section(profilingId, planId, "plan.batch.prepare", "worker=$workerId") {
        val pending = ArrayList<GlossaryLayoutWork>()
        while (true) { caller.ensureActive(); pending.add(nextWork() ?: break) }
        val stats = layout.createResources()
        val out = IdentityHashMap<List<StructuredNode>, NativeGlossaryDocument>()
        NativeCoreCompiler(layout.density, layout.direction, layout.resolver, layout.secondary, layout.border, stats,
            profilingId, planId, workerId, layout.fontFiles, layout.language, layout.compactGlossary,
            defaultFontFamily = layout.defaultFontFamily, eInkMode = layout.eInk).use { core ->
            val documents = core.prepareBatch(pending.map { item ->
                NativeDrawingInput(nativeCoreRaw(item.nodes), item.css.nativeSourceCss, item.width, item.nodes, item.css, item.definitionIndex, item.dictionary)
            }, layout.style, dark = layout.style.color.luminance() > 0.5f, checkCancellation = { caller.ensureActive() })
            documents.forEachIndexed { index, document -> out[pending[index].nodes] = document }
            if (profilingId != 0L) NativeRenderDiagnostics.mark(profilingId, planId, "plan.native.batch",
                "worker=$workerId documents=${pending.size} paragraphs=${stats.paragraphs} ruby=${stats.rubyPairs} " +
                    "inputMs=${core.lastTiming.inputMs} parseMs=${core.lastTiming.parseMs} styleMs=${core.lastTiming.styleMs} beginMs=${core.lastTiming.beginMs} measureMs=${core.lastTiming.measureMs} finishMs=${core.lastTiming.finishMs} transferMs=${core.lastTiming.transferMs} releaseMs=${core.lastTiming.releaseMs} configurationMs=${core.lastTiming.configurationMs}")
        }
        out
    }
}

/**
 * Native Compose dictionary renderer for the reader popup and dictionary tab. Renders the
 * [chimahon.LookupResult] model directly without a WebView round-trip.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DictionaryEntryCompose(
    results: List<LookupResult>,
    styles: List<DictionaryStyle>,
    mediaDataUris: Map<String, String>,
    placeholder: String,
    fontSize: Int = 16,
    showFrequencyHarmonic: Boolean = false,
    showFrequencyAverage: Boolean = false,
    groupTerms: Boolean = true,
    activeProfile: AnkiProfile,
    existingExpressions: Set<String> = emptySet(),
    pendingAnkiExpressions: Set<String> = emptySet(),
    showPitchDiagram: Boolean = true,
    showPitchNumber: Boolean = true,
    showPitchText: Boolean = true,
    /**
     * How recursive lookups are presented: `tabs` (a tab strip), `stack` (a back chip), or `popup`
     * (the host opens a child popup, so this renderer draws no chrome). Mirrors the
     * `recursiveLookupMode` preference.
     */
    recursiveNavMode: String = "tabs",
    wordAudioEnabled: Boolean = true,
    wordAudioAutoplayOverride: Boolean? = null,
    customCss: String = "",
    groupPitches: Boolean = false,
    entryJsons: List<String>? = null,
    eInkMode: Boolean = false,
    /** Recursive-lookup stack. Inactive tabs switch entries; the active tab is inert. */
    tabs: List<GlossTab> = emptyList(),
    historyScrollState: androidx.compose.foundation.lazy.LazyListState? = null,
    historyCardStates: MutableMap<Int, NativeCardUiState>? = null,
    modifier: Modifier = Modifier,
    onAnkiLookup: ((Int, Int?, String?, String?, Boolean) -> Unit)? = null,
    onRecursiveLookup: ((String, String?, Int?, Float?, Float?, String?) -> Unit)? = null,
    onTabSelect: ((Int) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onContentReadyChange: ((Boolean) -> Unit)? = null,
    /**
     * Fired once the [RenderPlan] exists, i.e. after the gloss parse, stylesheet parse and card
     * build have finished. Distinct from [onContentReadyChange], which only reports that the
     * composable ran and so fires while the plan is still being built.
     */
    onPlanReady: (() -> Unit)? = null,
    /**
     * True when the caller already ran [orderLookupResultsForDisplay] with the same profile and
     * context. Ordering is idempotent, so this only skips redundant work; callers passing true must
     * not hand the renderer a differently sorted list.
     */
    resultsAreOrdered: Boolean = false,
    isLoading: Boolean = false,
    profilingId: Long = 0,
    /** Actual bounded content width supplied by a host that already calculated its geometry. */
    viewportWidthPx: Int? = null,
    cardPreparation: DictionaryCardPreparation? = null,
    renderPreparation: DictionaryPlanPreparation? = null,
    planSlot: DictionaryPlanSlot? = null,
    compactGlossary: Boolean = false,
    /** Show repeated grammar and usage tags once per dictionary, like Yomitan's compact tags. */
    compactTags: Boolean = false,
    /** Mirrors the WebView's `data-chima-paginated-scrolling` gate. */
    paginatedScrolling: Boolean = false,
    /** Page step as a percentage of the viewport height, clamped to 50..100 like the WebView. */
    paginatedScrollStep: Int = 90,
    /** `smooth` or `instant`, matching the WebView's `data-chima-scroll-behavior`. */
    scrollBehavior: String = DictionaryPreferences.SCROLL_SMOOTH,
    /** Mirrors the WebView's `showNavigationButtons` payload gate. */
    showNavigationButtons: Boolean = true,
    /** Receives the controls so hosts can route volume keys and controller buttons here. */
    onControlsReady: ((PopupControls?) -> Unit)? = null,
    /** Requests focus when mounted so hardware/volume keys reach the popup navigation handler. */
    requestFocusOnMount: Boolean = false,
    onTextSelectionActiveChange: ((Boolean) -> Unit)? = null,
    onSelectionControllerChanged: ((NativeSelectionController?) -> Unit)? = null,
) {
    val context = LocalContext.current
    val appearance = rememberDictionaryRenderAppearance(eInkMode)
    val resolvedChrome = rememberResolvedNativeChromeStyle(
        appearance = appearance,
        customCss = customCss,
        fontSize = fontSize,
        compactGlossary = compactGlossary,
    )
    val bgColor = if (eInkMode) appearance.bg else resolvedChrome.bgColor
    val onBg = if (eInkMode) appearance.onBg else resolvedChrome.textColor
    val accent = appearance.accent
    val secondary = appearance.secondary
    val border = appearance.border
    val hoverBg = appearance.hover
    var activeSelectionCards by remember { mutableStateOf<Set<Int>>(emptySet()) }
    LaunchedEffect(results, entryJsons) {
        activeSelectionCards = emptySet()
    }
    val textSelectionActive = activeSelectionCards.isNotEmpty()
    val textSelectionActiveCallback = rememberUpdatedState(onTextSelectionActiveChange)
    DisposableEffect(textSelectionActive) {
        textSelectionActiveCallback.value?.invoke(textSelectionActive)
        onDispose {
            if (textSelectionActive) {
                textSelectionActiveCallback.value?.invoke(false)
            }
        }
    }
    // The WebView's `window.innerHeight` is the whole renderer area, including its fixed tab bar,
    // while the native list viewport starts below RecursiveNavBar. Paging uses this outer height.
    var contentViewportHeightPx by remember { mutableIntStateOf(0) }
    val dictionaryPreferences = remember { Injekt.get<DictionaryPreferences>() }

    LaunchedEffect(results, isLoading) {
        onContentReadyChange?.invoke(!isLoading)
    }

    // Theme variable values for CSS `var()` resolution. Remembered: the map is rebuilt only when
    // the theme actually changes, and it joins the plan keys below for the same reason.
    val themeVars = appearance.variables
    DictionaryViewport(modifier, viewportWidthPx) { popupWidthPx ->
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val fontResolver = LocalFontFamilyResolver.current
    val builder = rememberDictionaryPlanBuilder(popupWidthPx, fontSize, eInkMode, customCss, activeProfile, groupTerms,
        NativeCardOptions(showFrequencyHarmonic, showFrequencyAverage, showPitchDiagram, showPitchNumber, showPitchText, groupPitches), appearance,
        compactGlossary, compactTags)
    val providedPlan = planSlot?.matching(builder, results, styles, entryJsons) ?: renderPreparation
    val suppliedPlan = providedPlan?.takeIf { resultsAreOrdered && it.matches(builder, results, styles, entryJsons) }
    // produceState retains its outgoing value when its keys change. A fresh state
    // owner makes it impossible to present another frame's plan during the handoff.
    val planState = remember(builder, results, styles, entryJsons, resultsAreOrdered, isLoading,
        profilingId, planSlot, if (planSlot == null) suppliedPlan else null) {
        mutableStateOf(if (isLoading) RenderPlan.Empty else suppliedPlan?.ready())
    }
    val plan by planState
    val planReadyCallback = rememberUpdatedState(onPlanReady)
    /* Keyed on the inputs rather than on the plan state: publishing a partial plan must not cancel
       the coroutine that is still waiting for the finished one. */
    val preparationFinished = remember(builder, results, styles, entryJsons, resultsAreOrdered, isLoading,
        profilingId, planSlot) { java.util.concurrent.atomic.AtomicBoolean(false) }
    /* Counted down once the first card has had two frames to reach the screen, so preparation can
       hold the remaining work back instead of competing with that frame. */
    val firstFrame = remember(builder, results, styles, entryJsons, isLoading, profilingId, planSlot) {
        java.util.concurrent.CountDownLatch(1)
    }
    /* A plan prepared by the host publishes its first card before it is complete; show that card
       while the popup waits for the finished plan. */
    LaunchedEffect(planSlot?.partial?.value) {
        val partial = planSlot?.partial?.value ?: return@LaunchedEffect
        if (!preparationFinished.get()) planState.value = partial
    }
    LaunchedEffect(builder, results, styles, entryJsons, resultsAreOrdered, isLoading, profilingId, planSlot) {
        if (isLoading) {
            return@LaunchedEffect
        }
        if (preparationFinished.get()) return@LaunchedEffect
        val snapshotCardPreparation = cardPreparation?.takeIf {
            resultsAreOrdered && it.matches(results, groupTerms, activeProfile.dictionaryOrder)
        }
        chimahon.diagnostics.LookupProfiler.mark(profilingId, "plan.ui.await", "supplied=${suppliedPlan != null}")
        val publishPartial: (RenderPlan) -> Unit = { partial ->
            if (!preparationFinished.get()) {
                NativeRenderDiagnostics.mark(profilingId, partial.profilingPlanId, "plan.ui.partial",
                    "cards=${partial.nativeCards.size}")
                planState.value = partial
            }
        }
        val preparedPlan = try {
            suppliedPlan?.await() ?: if (planSlot != null && resultsAreOrdered) {
                planSlot.start(builder, results, styles, profilingId, snapshotCardPreparation, entryJsons,
                    onPartial = publishPartial, firstFrame = firstFrame).await()
            } else withContext(Dispatchers.Default) {
                val planId = NativeRenderDiagnostics.nextPlanId()
                NativeRenderDiagnostics.mark(profilingId, planId, "plan.queued", "origin=renderer")
                val shown = if (resultsAreOrdered) results else orderLookupResultsForDisplay(results, activeProfile, context)
                builder.prepare(shown, styles, profilingId, snapshotCardPreparation, entryJsons, planId,
                    onPartial = publishPartial, firstFrame = firstFrame)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("DictionaryEntryCompose", "Failed to prepare dictionary render plan", e)
            RenderPlan.Empty
        }
        NativeRenderDiagnostics.mark(profilingId, preparedPlan.profilingPlanId, "plan.ui.resume")
        preparationFinished.set(true)
        planState.value = preparedPlan
        NativeRenderDiagnostics.mark(profilingId, preparedPlan.profilingPlanId, "plan.ui.publish")
    }
    LaunchedEffect(planState, plan) {
        if (plan != null && plan !== RenderPlan.Empty) planReadyCallback.value?.invoke()
        else onContentReadyChange?.invoke(false)
        val current = plan
        if (current != null && current !== RenderPlan.Empty && current.nativeCards.isNotEmpty() && firstFrame.count > 0) {
            androidx.compose.runtime.withFrameNanos { }
            androidx.compose.runtime.withFrameNanos { }
            firstFrame.countDown()
        }
    }
    val effectivePlan = plan ?: RenderPlan.Empty
    val listFocusRequester = remember { FocusRequester() }
    val hasEntryList = effectivePlan.kanjiCards.isNotEmpty() || effectivePlan.nativeCards.isNotEmpty()
    LaunchedEffect(requestFocusOnMount, hasEntryList, effectivePlan.kanjiCards.isNotEmpty()) {
        if (requestFocusOnMount && hasEntryList) listFocusRequester.requestFocus()
    }
    val diagnostics = remember { DictionaryPlanDiagnostics() }
    if (LookupProfiler.sink?.enabled == true) {
        remember(plan, profilingId) {
            plan?.takeUnless { it === RenderPlan.Empty }?.let {
                NativeRenderDiagnostics.mark(profilingId, it.profilingPlanId, "plan.compose.observe", "composition_not_yet_committed")
            }
            Unit
        }
        val inputs = remember(profilingId, results, styles, customCss, activeProfile, groupTerms, isLoading,
            entryJsons, resultsAreOrdered, themeVars, onBg, secondary, border, fontSize, density, layoutDirection,
            fontResolver, popupWidthPx, suppliedPlan) {
            linkedMapOf<String, Any?>(
                "request" to profilingId, "results" to results, "resultsIdentity" to System.identityHashCode(results),
                "styles" to styles, "customCss" to customCss, "profile" to activeProfile, "groupTerms" to groupTerms,
                "loading" to isLoading, "entryJsons" to entryJsons, "ordered" to resultsAreOrdered,
                "themeVariables" to themeVars, "foreground" to onBg, "secondary" to secondary, "border" to border,
                "fontSize" to fontSize, "density" to density, "direction" to layoutDirection,
                "fontResolver" to fontResolver, "width" to popupWidthPx, "suppliedPlan" to suppliedPlan,
            )
        }
        SideEffect {
            val rejection = when {
                !resultsAreOrdered -> listOf("resultsNotOrdered")
                providedPlan == null -> listOf("noSuppliedPlan")
                else -> providedPlan.mismatchReasons(builder, results, styles, entryJsons)
            }
            diagnostics.committed(profilingId, inputs, providedPlan, rejection, plan)
        }
    }

    // Structural-equality maps for the card subtree. Plain Map parameters are unstable-typed, so
    // under strong skipping they compare by instance: every plan rebuild or media commit (new
    // instance, often equal content) would recompose the whole card tree. ImmutableMap compares
    // structurally, so equal-content passes skip. Recomputed only when the source instance
    // changes, i.e. exactly when content may have changed.
    val stableMedia = remember(mediaDataUris) { mediaDataUris.toImmutableMap() }

    // `popup` is handled by the host, which opens a child popup instead of pushing a frame here.
    val activeTabIndex = tabs.indexOfFirst { it.active }.takeIf { it >= 0 } ?: 0
    val showTabStrip = recursiveNavMode == "tabs" && tabs.size > 1
    val showBackChip = recursiveNavMode == "stack" && activeTabIndex > 0

    CompositionLocalProvider(
        LocalLookupProfilingId provides profilingId,
        // Phase 3b: decoded media, read ONLY by the image leaf (StructuredImage) and the table
        // intrinsic memo key. Providing it here (not threading it as a param) means a late media
        // arrival recomposes just the images, not every card - same idea as LocalExistingExpressions.
        LocalMediaDataUris provides stableMedia,
        // Complete worker-prepared document geometry; the glossary host only paints and handles taps.
        // Read ONLY by the per-card Anki button leaf ([TermCardAnkiActions]). Providing the set
        // here instead of threading it through TermCardView means an Anki add (which swaps the
        // set instance) recomposes just the two IconButtons: every card body skips, because none
        // of TermCardView's parameters changed.
        LocalExistingExpressions provides existingExpressions,
        LocalPendingAnkiExpressions provides pendingAnkiExpressions,
        LocalContentColor provides onBg,
        LocalPopupActionHoverBg provides (
            if (eInkMode) {
                onBg.copy(alpha = 0.18f)
            } else if (appearance.isAmoled && appearance.isDark) {
                Color.White.copy(alpha = 0.14f)
            } else {
                hoverBg
            }
            ),
    ) {
    Column(modifier = Modifier.background(bgColor).onSizeChanged { contentViewportHeightPx = it.height }) {
        if (showTabStrip || showBackChip) {
            RecursiveNavBar(
                tabs = tabs,
                showTabs = showTabStrip,
                onBg = onBg,
                secondary = secondary,
                border = border,
                hoverBg = hoverBg,
                accent = accent,
                fontSize = fontSize,
                fontFamily = builder.layout.fontFamily,
                chromeStyle = if (eInkMode) null else resolvedChrome,
                onTabSelect = onTabSelect,
                onBack = onBack,
            )
        }
        // Bounded popup, opens at top: no item ahead to prefetch. Zero window removes the 2.1-2.3s
        // of off-screen card composition the default did on open (compose:lazy:prefetch:idle_frame).
        val popupListState = historyScrollState ?: androidx.compose.runtime.key(results, entryJsons) {
            rememberLazyListState(cacheWindow = LazyLayoutCacheWindow(ahead = 0.dp, behind = 0.dp))
        }
        val recursiveSelection = LocalNativeRecursiveSelection.current
        if (recursiveSelection != null) {
            LaunchedEffect(popupListState, recursiveSelection) {
                snapshotFlow { popupListState.isScrollInProgress }.collect { scrolling ->
                    if (scrolling) recursiveSelection.onParentScroll?.invoke()
                }
            }
        }

        /* Mirrors renderer.js `_scrollByPopupHeight`: step = viewport - round(viewport * (1 - pct)),
           clamped to the scrollable range by the list itself. */
        val scrollScope = rememberCoroutineScope()
        val pageStepPercent = paginatedScrollStep.coerceIn(50, 100)
        val outerViewportHeight = rememberUpdatedState(contentViewportHeightPx)
        val scrollByPage: (Int) -> Unit = remember(popupListState, scrollScope, pageStepPercent, outerViewportHeight) {
            { direction ->
                val viewportHeight = outerViewportHeight.value
                    .takeIf { it > 0 }
                    ?: popupListState.layoutInfo.viewportSize.height
                if (viewportHeight > 0) {
                    val overlap = (viewportHeight * (1f - pageStepPercent / 100f)).roundToInt()
                    val step = viewportHeight - overlap
                    if (step > 0) scrollScope.launch { popupListState.scrollBy(step * direction.toFloat()) }
                }
            }
        }
        /* Mirrors `DictionaryRenderer.navigate`: the entry closest to the viewport top is current,
           then the target entry is aligned to the viewport start with the configured behavior. */
        val latestPlan = rememberUpdatedState(effectivePlan)
        val latestWordFinder = rememberUpdatedState { context.wordFinder(activeProfile) }
        val controllerPreferences = remember { Injekt.get<ControllerPreferences>() }
        val usesButtons = onControlsReady != null && controllerPreferences.enabled().get()
        val definitions = remember(popupListState) {
            DefinitionCursor(controllerPreferences, scrollScope, { latestWordFinder.value() }, popupListState) {
                latestPlan.value.nativeCards
            }
        }
        fun currentEntry(): Int? = definitions.entry
            ?: popupListState.layoutInfo.visibleItemsInfo.minByOrNull { abs(it.offset) }?.index
        val instant = scrollBehavior == DictionaryPreferences.SCROLL_INSTANT
        suspend fun scrollTo(entry: Int, offset: Int = 0) = if (instant) {
            popupListState.scrollToItem(entry, offset)
        } else {
            popupListState.animateScrollToItem(entry, offset)
        }
        val entryNavigator: (Int) -> Unit = remember(popupListState, scrollScope, scrollBehavior) {
            { delta ->
                scrollScope.launch {
                    val count = popupListState.layoutInfo.totalItemsCount
                    val target = currentEntry()?.plus(delta)?.coerceIn(0, count - 1) ?: return@launch
                    definitions.follow(target)
                    scrollTo(target)
                }
            }
        }
        val controls = object : PopupControls {
            override val situation get() = definitions.situation

            override fun perform(action: ControllerAction, direction: Direction?): Boolean {
                fun scrollScreen(direction: Int) = scrollScope.launch {
                    val percent = controllerPreferences.popupScrollPercent().get()
                    val step = direction * popupListState.layoutInfo.viewportSize.height * percent / 100f
                    if (instant) popupListState.scrollBy(step) else popupListState.animateScrollBy(step)
                    definitions.followScroll()
                }
                // Stays within the entry, as the others have their own buttons.
                fun goToDefinition(forward: Boolean) = scrollScope.launch {
                    val entry = popupListState.firstVisibleItemIndex
                    val scrolled = popupListState.firstVisibleItemScrollOffset
                    // The first definition counts from the headword.
                    val tops = listOf(0) + definitions.document(entry)?.definitionTops.orEmpty().drop(1)
                    val top =
                        if (forward) tops.firstOrNull { it > scrolled + 1 } else tops.lastOrNull { it < scrolled - 1 }
                    scrollTo(entry, top ?: return@launch)
                    definitions.followScroll()
                }
                when (action) {
                    ControllerAction.POPUP_SCROLL_UP -> scrollScreen(-1)
                    ControllerAction.POPUP_SCROLL_DOWN -> scrollScreen(1)
                    ControllerAction.ENTRY_PREV -> entryNavigator(-1)
                    ControllerAction.ENTRY_NEXT -> entryNavigator(1)
                    ControllerAction.DEFINITION_PREV -> goToDefinition(forward = false)
                    ControllerAction.DEFINITION_NEXT -> goToDefinition(forward = true)
                    ControllerAction.ANKI_ADD, ControllerAction.DEF_SELECTION_CONFIRM_ANKI -> {
                        val card = currentEntry()?.let(effectivePlan.nativeCards::getOrNull)
                        // The same limits as for the card's own button.
                        when (card?.card?.expression) {
                            null, in pendingAnkiExpressions -> Unit
                            in existingExpressions if activeProfile.ankiDupAction == "prevent" ->
                                context.toast(MR.strings.anki_card_exists)
                            else -> onAnkiLookup?.invoke(
                                card.card.resultIndex,
                                null,
                                historyCardStates?.get(card.index)?.selected,
                                definitions.views[card.index]?.selectedText,
                                false,
                            ) ?: context.toast(MR.strings.anki_not_configured)
                        }
                        definitions.cancelSelection()
                    }
                    else -> return definitions.perform(action, direction)
                }
                return true
            }
        }
        SideEffect { onControlsReady?.invoke(controls) }
        DisposableEffect(Unit) { onDispose { onControlsReady?.invoke(null) } }
        /* renderer.js: while paginated, touchmove is cancelled (no free drag) and wheel events
           turn one page each; a swipe shorter than 15px is a tap and does nothing. */
        val pagingModifier = if (!paginatedScrolling) {
            Modifier
        } else {
            Modifier
                .pointerInput(scrollByPage) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Scroll) {
                                val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                event.changes.forEach { it.consume() }
                                scrollByPage(if (delta > 0f) 1 else -1)
                            }
                        }
                    }
                }
                .pointerInput(scrollByPage) {
                    val pageTurnThreshold = 15.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startY = down.position.y
                        var endY = startY
                        var multiTouch = false
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } > 1) multiTouch = true
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            endY = change.position.y
                            if (!change.pressed) break
                            if (abs(endY - startY) >= pageTurnThreshold) {
                                event.changes.forEach { it.consume() }
                            }
                        }
                        if (multiTouch) return@awaitEachGesture
                        val delta = startY - endY
                        if (abs(delta) >= pageTurnThreshold) scrollByPage(if (delta > 0f) 1 else -1)
                    }
                }
        }
        /* Mirrors DictionaryEntryWebView's setOnKeyListener: volume keys navigate when enabled. */
        val volumeKeyModifier = Modifier
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    (event.key == Key.VolumeUp || event.key == Key.VolumeDown) &&
                    dictionaryPreferences.volumeKeyNavigation().get()
                ) {
                    entryNavigator(if (event.key == Key.VolumeUp) -1 else 1)
                    true
                } else {
                    false
                }
            }
            .focusRequester(listFocusRequester)
            .focusable()
        val listInputModifier = volumeKeyModifier.then(pagingModifier)
        // renderer.js shows the buttons when `results.length > 1`; kanji lookups carry their
        // entries in `entryJsons`, where each kanji card is one WebView entry.
        val navTargetCount = when {
            effectivePlan.kanjiCards.isNotEmpty() -> effectivePlan.kanjiCards.size
            effectivePlan.nativeCards.isNotEmpty() -> results.size
            else -> 0
        }
        val showNavButtons = showNavigationButtons && !isLoading && navTargetCount > 1
        Box(Modifier.fillMaxSize()) {
            when {
                isLoading || effectivePlan == RenderPlan.Empty -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.MenuBook, contentDescription = null, tint = secondary, modifier = Modifier.size(32.dp))
                    }
                }
                effectivePlan.kanjiCards.isNotEmpty() -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().then(listInputModifier),
                        state = popupListState,
                        userScrollEnabled = !paginatedScrolling,
                        contentPadding = PaddingValues(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                    ) {
                        itemsIndexed(effectivePlan.kanjiCards, key = { i, kanji -> "kanji-${kanji.character}-$i" }, contentType = { _, _ -> "kanji" }) { i, kanji ->
                            KanjiEntryCard(
                                kanji = kanji,
                                fontSize = fontSize,
                                accent = accent,
                                secondary = secondary,
                                border = border,
                                onBg = onBg,
                                eInkMode = eInkMode,
                                textFontFamily = builder.layout.fontFamily,
                                onRecursiveLookup = onRecursiveLookup,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                effectivePlan.cards.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (placeholder.isBlank()) {
                            Icon(Icons.Outlined.MenuBook, contentDescription = null, tint = secondary, modifier = Modifier.size(32.dp))
                        } else {
                            Text(placeholder, color = onBg.copy(alpha = 0.7f), fontSize = (fontSize - 2).sp)
                        }
                    }
                }
                else -> {
                    val activeChrome = effectivePlan.chromeStyle ?: resolvedChrome
                    val listPadding = PaddingValues(
                        start = (activeChrome.entriesPadLeftDp ?: 4f).dp,
                        end = (activeChrome.entriesPadRightDp ?: 12f).dp,
                        top = (activeChrome.entriesPadTopDp ?: 4f).dp,
                        bottom = (activeChrome.entriesPadBottomDp ?: 12f).dp,
                    )
                    val listLeft = with(LocalDensity.current) {
                        listPadding.calculateLeftPadding(LocalLayoutDirection.current).toPx()
                    }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { definitions.origin = it.positionInWindow() + Offset(listLeft, 0f) }
                            .then(listInputModifier),
                        state = popupListState,
                        userScrollEnabled = !paginatedScrolling,
                        contentPadding = listPadding,
                    ) {
                        items(count = effectivePlan.nativeCards.size, key = { "native-card-$it" },
                            contentType = { "native-card" }) { index ->
                            Box {
                                // Buttons act on the entry at the top, so a short last one needs room to get there.
                                if (usesButtons && index == effectivePlan.nativeCards.lastIndex) {
                                    Spacer(Modifier.fillParentMaxHeight())
                                }
                                NativeTermCardContent(effectivePlan.nativeCards[index], activeProfile,
                                    onAnkiLookup, onRecursiveLookup, wordAudioEnabled,
                                    wordAudioAutoplayOverride == true, accent, onBg,
                                    onTextSelectionActiveChange = { active ->
                                        activeSelectionCards = if (active) {
                                            activeSelectionCards + index
                                        } else {
                                            activeSelectionCards - index
                                        }
                                    },
                                    onSelectionControllerChanged = onSelectionControllerChanged,
                                    cardStates = historyCardStates,
                                    definitions = definitions)
                            }
                        }
                    }
                    if (usesButtons) definitions.Overlay()
                }
        }
            // renderer.js `renderFloatingNav`: fixed bottom-right, 40dp circles 12dp apart.
            if (showNavButtons) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FloatingNavButton(up = true, bgColor = bgColor, contentColor = onBg, eInkMode = eInkMode) {
                        entryNavigator(-1)
                    }
                    FloatingNavButton(up = false, bgColor = bgColor, contentColor = onBg, eInkMode = eInkMode) {
                        entryNavigator(1)
                    }
                }
            }
        }
    }
    }
    }
}

@Composable
private fun DictionaryViewport(modifier: Modifier, widthPx: Int?, content: @Composable (Int) -> Unit) {
    if (widthPx != null) {
        require(widthPx >= 0 && widthPx != androidx.compose.ui.unit.Constraints.Infinity)
        Box(modifier) { content(widthPx) }
    } else {
        BoxWithConstraints(modifier) {
            if (constraints.maxWidth > 0 && constraints.maxWidth != androidx.compose.ui.unit.Constraints.Infinity) {
                content(constraints.maxWidth)
            }
        }
    }
}

/** One WebView floating navigation button: 40dp, opacity .4 (.9 on press/hover), 24dp arrow. */
@Composable
private fun FloatingNavButton(
    up: Boolean,
    bgColor: Color,
    contentColor: Color,
    eInkMode: Boolean,
    onClick: () -> Unit,
) {
    val shape = if (eInkMode) RectangleShape else CircleShape
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    var tapNonce by remember { mutableIntStateOf(0) }
    var tapFlash by remember { mutableStateOf(false) }
    LaunchedEffect(tapNonce) {
        if (tapNonce > 0) {
            tapFlash = true
            delay(180L)
            tapFlash = false
        }
    }
    val active = pressed || hovered || tapFlash
    val animatedScale by animateFloatAsState(if (pressed) 0.90f else 1f, tween(durationMillis = 90), label = "floatingNavScale")
    val animatedAlpha by animateFloatAsState(if (active) 0.92f else 0.4f, tween(durationMillis = 140), label = "floatingNavAlpha")
    // base.css disables all transitions and :active transforms in E-Ink mode.
    val scale = if (eInkMode) 1f else animatedScale
    val alpha = if (eInkMode) { if (active) 0.92f else 0.4f } else animatedAlpha
    Box(
        modifier = Modifier
            .size(40.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .then(
                if (eInkMode) {
                    if (active) Modifier.border(1.dp, contentColor, shape) else Modifier
                } else {
                    Modifier.shadow(
                        elevation = 4.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.15f),
                        spotColor = Color.Black.copy(alpha = 0.15f),
                    )
                },
            )
            .clip(shape)
            .background(bgColor)
            .clickable(
                interactionSource = interactionSource,
                indication = if (eInkMode) null else ripple(bounded = true, color = contentColor),
                onClick = {
                    tapNonce++
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (up) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(24.dp),
        )
    }
}

/**
 * Everything the renderer needs, derived off the composition thread. Building this in one
 * background pass keeps JSON, CSS and native layout work out of composition and
 * gives every downstream `remember` a stable identity to hit.
 */
@Immutable
internal class RenderPlan(
    val kanjiCards: List<KanjiCard>,
    val parsedCssMap: Map<String, ParsedCss>,
    val cards: List<TermCard>,
    val documents: Map<List<StructuredNode>, NativeGlossaryDocument> = emptyMap(),
    val presentation: List<TermCardPresentation> = emptyList(),
    val layoutContext: NativeGlossaryLayoutContext? = null,
    val nativeCards: List<NativeTermCard> = emptyList(),
    val profilingPlanId: Long = 0L,
    val chromeStyle: NativeChromeStyle? = null,
) {
    companion object {
        val Empty = RenderPlan(emptyList(), emptyMap(), emptyList())
    }
}

@Composable
fun rememberResolvedNativeChromeStyle(
    customCss: String,
    fontSize: Int,
    eInkMode: Boolean,
    compactGlossary: Boolean = false,
): NativeChromeStyle {
    val appearance = rememberDictionaryRenderAppearance(eInkMode)
    return rememberResolvedNativeChromeStyle(appearance, customCss, fontSize, compactGlossary)
}

@Composable
internal fun rememberResolvedNativeChromeStyle(
    appearance: DictionaryRenderAppearance,
    customCss: String,
    fontSize: Int,
    compactGlossary: Boolean = false,
): NativeChromeStyle {
    val context = LocalContext.current
    val density = LocalDensity.current
    val fontScale = density.fontScale
    return remember(context, appearance, customCss, fontSize, fontScale, compactGlossary) {
        if (customCss.isBlank()) {
            NativeChromeStyle.defaults(
                appearance.onBg, appearance.bg, appearance.border,
                appearance.accent, appearance.colorScheme.onPrimary,
            )
        } else {
            val base = preloadDictionaryBaseCss(context)
            val fullCss = nativeCoreStylesheet(base, customCss, appearance.variables)
            NativeChromeStyle.resolve(
                css = fullCss,
                fontSize = fontSize * fontScale,
                dark = appearance.isDark,
                eInk = appearance.eInk,
                compactGlossary = compactGlossary,
                defaultFg = appearance.onBg,
                defaultBg = appearance.bg,
                defaultBorder = appearance.border,
                defaultAccent = appearance.accent,
                defaultOnAccent = appearance.colorScheme.onPrimary,
            )
        }
    }
}

/**
 * Theme-driven CSS variable values for `var()` resolution from the active Material color scheme
 * across light, dark, and AMOLED themes. Keys omit the `--` prefix, matching [parseCssVariables].
 * 8-digit hexes are RRGGBBAA order, which is what [parseCssColor2] reads.
 */
internal fun dictionaryThemeVars(
    colorScheme: ColorScheme,
    isDark: Boolean,
    isAmoled: Boolean,
): Map<String, String> {
    // `#RRGGBB` from float channels (avoids `Color.toArgb`, which the render harness's
    // desktop Compose build does not resolve).
    fun hex(color: Color): String {
        fun v(f: Float) = (f.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return "#%06X".format((v(color.red) shl 16) or (v(color.green) shl 8) or v(color.blue))
    }
    // RRGGBBAA order, matching what [parseCssColor2] reads; 0.10 -> 0x1A, 0.07 -> 0x12.
    val fgHex = hex(colorScheme.onSurface)
    return mapOf(
        "accent" to hex(colorScheme.primary),
        "on-accent" to hex(colorScheme.onPrimary),
        "fg" to fgHex,
        "bg" to if (isAmoled && isDark) "#000000" else hex(colorScheme.surface),
        "secondary" to hex(colorScheme.onSurfaceVariant),
        "border" to if (isAmoled && isDark) "#FFFFFF1A" else hex(colorScheme.outlineVariant),
        "hover-bg" to if (isAmoled && isDark) "#FFFFFF12" else hex(colorScheme.surfaceVariant),
        "tab-bg" to if (isAmoled && isDark) "#0d0d0d" else hex(colorScheme.surfaceContainer),
        "pronunciation-annotation-color" to fgHex,
    )
}
/** Parses dictionary styles with theme variables and the user's custom CSS. */
internal fun buildParsedCssMap(styles: List<DictionaryStyle>, customCss: String, context: Context,
    themeVars: Map<String, String> = emptyMap()): Map<String, ParsedCss> {
    // Rebuilding ~19 dictionary sheets from base.css costs ~9 ms on every popup and is a pure
    // function of (styles, customCss, themeVars), so keep the last result.
    synchronized(parsedCssCache) {
        val cached = parsedCssCache.map
        if (cached != null && parsedCssCache.styles == styles &&
            parsedCssCache.customCss == customCss && parsedCssCache.themeVars == themeVars) return cached
    }
    val base = preloadDictionaryBaseCss(context)
    val result = mutableMapOf("" to ParsedCss(nativeCoreStylesheet(base, customCss, themeVars)))
    for (sheet in styles) {
        val css = ParsedCss(nativeCoreStylesheet(base, sheet.styles + "\n" + customCss, themeVars))
        for (name in listOf(sheet.dictName, getDictionaryTitle(context, sheet.dictName))) {
            result[name] = css
            result[name.lowercase()] = css
        }
    }
    synchronized(parsedCssCache) {
        parsedCssCache.styles = styles
        parsedCssCache.customCss = customCss
        parsedCssCache.themeVars = themeVars
        parsedCssCache.map = result
    }
    return result
}

internal fun preloadDictionaryBaseCss(context: Context): String {
    synchronized(parsedCssCache) {
        parsedCssCache.base?.let { return it }
    }
    val text = context.assets.open("dictionary/base.css").bufferedReader().use { it.readText() }
    synchronized(parsedCssCache) {
        parsedCssCache.base = text
    }
    return text
}

private object parsedCssCache {
    var styles: List<DictionaryStyle>? = null
    var customCss: String? = null
    var themeVars: Map<String, String>? = null
    var map: Map<String, ParsedCss>? = null
    var base: String? = null
}

internal suspend fun buildCards(
    results: List<LookupResult>,
    groupTerms: Boolean,
    resolveTitle: (String) -> String,
    priority: Map<String, Int>,
    profilingId: Long = 0,
    checkCancellation: () -> Unit = {},
): List<TermCard> {
    if (results.isEmpty()) return emptyList()

    fun rank(dictName: String): Int = priority[dictName] ?: Int.MAX_VALUE
    val titles = HashMap<String, String>()
    val parsed = HashMap<Triple<String, String, Boolean>, List<StructuredNode>>()

    class Acc {
        var resultIndex = -1
        var expression = ""
        var reading = ""
        var matched = ""
        var deinflected = ""
        var termTags = ""
        var rules = ""
        val process = LinkedHashSet<ProcessStep>()
        val glosses = LinkedHashMap<String, DictionaryGroup>()
        val seenGlosses = HashMap<String, MutableSet<Pair<String, String>>>()
        val frequencies = LinkedHashMap<String, FrequencyEntry>()
        val pitches = LinkedHashMap<String, PitchEntry>()

        fun finish(): TermCard {
            val groups = glosses.values.sortedBy { rank(it.dictName) }.map { group ->
                group.copy(parsedGlosses = group.glosses.map { gloss ->
                    checkCancellation()
                    parsed.getOrPut(Triple(group.dictName, gloss.glossary, group.glosses.size == 1)) {
                        nativeCoreSource(gloss.glossary)
                    }
                })
            }
            return TermCard(
                expression = expression,
                reading = reading,
                matched = matched,
                deinflected = deinflected,
                termTags = termTags,
                rules = rules,
                process = process.toList(),
                dictGroups = groups,
                frequencies = frequencies.values.toList(),
                pitches = pitches.values.toList(),
                resultIndex = resultIndex,
            )
        }
    }

    val out = mutableListOf<Acc>()
    for ((resultIndex, result) in results.withIndex()) {
        checkCancellation()
        val acc: Acc
        val last = out.lastOrNull()
        if (groupTerms && last != null &&
            last.expression == result.term.expression &&
            last.reading == result.term.reading
        ) {
            acc = last
        } else {
            acc = Acc().apply {
                this.resultIndex = resultIndex
                expression = result.term.expression
                reading = result.term.reading
                matched = result.matched
                deinflected = result.deinflected
                termTags = result.term.glossaries.firstOrNull()?.termTags ?: ""
                rules = result.term.rules
            }
            out.add(acc)
        }
        if (acc.termTags.isBlank()) acc.termTags = result.term.glossaries.firstOrNull()?.termTags ?: ""
        if (acc.rules.isBlank()) acc.rules = result.term.rules
        if (acc.matched.isBlank()) acc.matched = result.matched
        for (p in result.process) acc.process.add(ProcessStep(p.name, p.description))
        for (g in result.term.glossaries) {
            val group = acc.glosses.getOrPut(g.dictName) {
                DictionaryGroup(g.dictName, titles.getOrPut(g.dictName) { resolveTitle(g.dictName) }, mutableListOf())
            }
            @Suppress("UNCHECKED_CAST")
            val list = group.glosses as MutableList<GlossaryEntry>
            if (acc.seenGlosses.getOrPut(g.dictName) { HashSet() }.add(g.glossary to g.definitionTags)) {
                list.add(g)
            }
        }
        for (f in result.term.frequencies) {
            val existing = acc.frequencies[f.dictName]
            acc.frequencies[f.dictName] = if (existing != null) f.copy(frequencies = existing.frequencies + f.frequencies) else f
        }
        for (p in result.term.pitches) acc.pitches[p.dictName] = p
    }
    return out.map { it.finish() }
}


/**
 * Expressions already in Anki, provided at the [DictionaryEntryCompose] root and read ONLY by
 * [TermCardAnkiActions]. See the provider for why this is a local instead of a parameter.
 */
private val LocalExistingExpressions = compositionLocalOf { emptySet<String>() }
private val LocalPendingAnkiExpressions = compositionLocalOf { emptySet<String>() }
private val LocalPopupActionHoverBg = compositionLocalOf { Color.Unspecified }

@Composable
private fun PopupActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    onBg: Color,
    content: @Composable (highlighted: Boolean) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    var tapNonce by remember { mutableIntStateOf(0) }
    var tapFlash by remember { mutableStateOf(false) }
    LaunchedEffect(tapNonce) {
        if (tapNonce > 0) {
            tapFlash = true
            delay(220L)
            tapFlash = false
        }
    }
    val highlighted = isPressed || tapFlash || active
    val hoverBg = LocalPopupActionHoverBg.current.let {
        if (it == Color.Unspecified) onBg.copy(alpha = 0.12f) else it
    }
    val containerColor by animateColorAsState(
        targetValue = if (highlighted) hoverBg else Color.Transparent,
        animationSpec = tween(durationMillis = 180),
        label = "popupActionBg",
    )
    Box(
        modifier = modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(containerColor)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = onBg),
                enabled = enabled,
                onClick = {
                    tapNonce++
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        content(highlighted)
    }
}

/**
 * The per-card Anki add/view buttons in their own recomposition scope.
 *
 * `alreadyAdded` is read here, not by the native document host, so when an Anki add swaps the
 * `existingExpressions` set, only these two buttons recompose. The card body (gloss, ruby,
 * tables) keeps identical parameters and is skipped. [selectedDict] stays owned by the card (the
 * group headers write it on long-press); it is only *passed* here. It is the raw dictionary name
 * from [DictionaryGroup.dictName], not the display title, matching the WebView's export key.
 */
@Composable
internal fun TermCardAnkiActions(
    resultIndex: Int,
    expression: String,
    selectedDict: String?,
    dupAction: String,
    onAnkiLookup: (Int, Int?, String?, String?, Boolean) -> Unit,
    onBg: Color,
    popupSelection: String? = null,
    hideAdd: Boolean = false,
    hideOpen: Boolean = false,
    buttonSize: androidx.compose.ui.unit.Dp = 28.dp,
    iconSize: androidx.compose.ui.unit.Dp = 20.dp,
    buttonColor: Color? = null,
) {
    val alreadyAdded = expression in LocalExistingExpressions.current
    val pending = expression in LocalPendingAnkiExpressions.current
    val showAdd = !hideAdd && (!alreadyAdded || dupAction != "prevent")
    val addAction = rememberUpdatedState { onAnkiLookup(resultIndex, null, selectedDict, popupSelection, false) }
    val openAction = rememberUpdatedState { onAnkiLookup(resultIndex, null, selectedDict, popupSelection, true) }
    val onAdd = remember { { addAction.value() } }
    val onOpen = remember { { openAction.value() } }
    val restingTint = buttonColor ?: onBg.copy(alpha = 0.6f)
    if (showAdd) {
        PopupActionButton(
            onClick = onAdd,
            enabled = !pending,
            active = pending,
            onBg = onBg,
            modifier = Modifier.size(buttonSize),
        ) { highlighted ->
            val iconTint by animateColorAsState(
                targetValue = when {
                    alreadyAdded -> Color(0xFF4CAF50)
                    highlighted -> onBg
                    else -> restingTint
                },
                animationSpec = tween(durationMillis = 180),
                label = "ankiAddTint",
            )
            val pulseAlpha = if (pending) {
                val transition = rememberInfiniteTransition(label = "ankiPendingPulse")
                transition.animateFloat(
                    initialValue = 1f,
                    targetValue = 0.45f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 550),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "ankiPendingAlpha",
                ).value
            } else {
                1f
            }
            Icon(
                imageVector = if (alreadyAdded) Icons.Outlined.Check else Icons.Outlined.Add,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier
                    .size(iconSize)
                    .alpha(pulseAlpha),
            )
        }
    }
    if (alreadyAdded && !hideOpen) {
        PopupActionButton(
            onClick = onOpen,
            onBg = onBg,
            modifier = Modifier.size(buttonSize),
        ) { highlighted ->
            val iconTint by animateColorAsState(
                targetValue = if (highlighted) onBg else restingTint,
                animationSpec = tween(durationMillis = 180),
                label = "ankiOpenTint",
            )
            Icon(
                imageVector = Icons.Outlined.MenuBook,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}


internal fun dictionaryInitiallyExpanded(group: DictionaryGroup, index: Int, mode: String, custom: Set<String>) =
    when (mode) {
        AnkiProfile.DICTIONARY_COLLAPSE_EXPAND_ALL -> true
        AnkiProfile.DICTIONARY_COLLAPSE_EXPAND_FIRST_AVAILABLE -> index == 0
        AnkiProfile.DICTIONARY_COLLAPSE_CUSTOM -> group.dictName in custom
        else -> false
    }

private val DICT_REVISION_SUFFIX_REGEX =
    Regex("""\s*(?:\[[^]]+]|\(\d{4}[-/.]\d{2}[-/.]\d{2}[^)]*\)|\d{4}[-/.]\d{2}[-/.]\d{2})\s*$""")

private fun normalizeDictNameForCollapse(name: String): String =
    name.trim().replace(DICT_REVISION_SUFFIX_REGEX, "").lowercase()

internal fun customOpenDictionaryNames(
    card: TermCard,
    profile: AnkiProfile,
    resolveTitle: (String) -> String = { it },
): Set<String> {
    if (profile.dictionaryCollapseMode != AnkiProfile.DICTIONARY_COLLAPSE_CUSTOM) return emptySet()
    val modesByExact = LinkedHashMap<String, String>()
    val modesByNormalized = LinkedHashMap<String, String>()
    for ((dirName, mode) in profile.dictionaryDisplayModes) {
        modesByExact.putIfAbsent(dirName, mode)
        modesByNormalized.putIfAbsent(normalizeDictNameForCollapse(dirName), mode)
        val resolved = resolveTitle(dirName).takeIf { it.isNotBlank() && it != dirName }
        if (resolved != null) {
            modesByExact.putIfAbsent(resolved, mode)
            modesByNormalized.putIfAbsent(normalizeDictNameForCollapse(resolved), mode)
        }
    }
    val open = mutableSetOf<String>()
    var contentOpened = false
    for (group in card.dictGroups) {
        val mode = modesByExact[group.dictName]
            ?: modesByNormalized[normalizeDictNameForCollapse(group.dictName)]
            ?: "fallback"
        if (mode == "always_collapsed") continue
        if (mode == "always_expanded" || !contentOpened) { open.add(group.dictName); contentOpened = true }
    }
    return open
}


@Immutable
internal data class FrequencyChip(val label: String, val body: String?)

internal fun buildFrequencyChips(
    frequencies: List<FrequencyEntry>,
    showHarmonic: Boolean,
    showAverage: Boolean,
    resolveTitle: (String) -> String = { it },
): List<FrequencyChip> {
    if (frequencies.isEmpty()) return emptyList()

    fun collectNumbers(): List<Int> {
        val out = mutableListOf<Int>()
        val seen = mutableSetOf<String>()
        for (group in frequencies) {
            if (!seen.add(group.dictName)) continue
            group.frequencies.firstOrNull { it.value > 0 }?.value?.let(out::add)
        }
        return out
    }

    fun harmonic(): Int? {
        val numbers = collectNumbers()
        if (numbers.isEmpty()) return null
        val n = numbers.size
        val reciprocalSum = numbers.sumOf { 1.0 / it }
        return if (reciprocalSum == 0.0) null else (n / reciprocalSum).toInt()
    }

    fun averageRank(): Double? {
        val numbers = collectNumbers()
        if (numbers.isEmpty()) return null
        return numbers.sum() / numbers.size.toDouble()
    }

    fun formatRank(v: Double): String? {
        if (!v.isFinite() || v <= 0) return null
        val rounded = (v * 10).roundToInt() / 10.0
        return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString() else rounded.toString()
    }

    val chips = mutableListOf<FrequencyChip>()

    if (showHarmonic) {
        harmonic()?.let { chips.add(FrequencyChip("freq", "harmonic: $it")) }
        if (showAverage) {
            averageRank()?.let { avg -> formatRank(avg)?.let { chips.add(FrequencyChip("avg", it)) } }
        }
        return chips
    }

    if (showAverage) {
        averageRank()?.let { avg -> formatRank(avg)?.let { chips.add(FrequencyChip("avg", it)) } }
    }

    // Default: compact per-dictionary chips like Yomitan frequency groups.
    for (group in frequencies) {
        val dictName = resolveTitle(group.dictName).trim()
        val values = group.frequencies
            .mapNotNull { freq ->
                freq.displayValue.takeIf { it.isNotBlank() } ?: freq.value.takeIf { it > 0 }?.toString()
            }
            .distinct()
            .joinToString(", ")
        if (dictName.isNotBlank() && values.isNotBlank()) {
            chips.add(FrequencyChip(dictName, values))
        }
    }
    return chips
}

@Composable
internal fun WordAudioButton(
    expression: String,
    reading: String,
    accent: Color,
    onBg: Color,
    autoplay: Boolean,
    modifier: Modifier = Modifier,
    iconSize: androidx.compose.ui.unit.Dp = 20.dp,
    buttonColor: Color? = null,
) {
    val scope = rememberCoroutineScope()
    var playing by remember(expression, reading) { mutableStateOf(false) }
    var error by remember(expression, reading) { mutableStateOf(false) }
    var playbackRequest by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    DisposableEffect(expression, reading) {
        onDispose { playbackRequest?.cancel() }
    }

    LaunchedEffect(error) {
        if (error) {
            delay(1000L)
            error = false
        }
    }

    LaunchedEffect(expression, reading, autoplay) {
        if (!autoplay) return@LaunchedEffect
        val url = WordAudioPlayer.findAudio(expression, reading)
        if (url != null) WordAudioPlayer.playUrl(url)
    }

    val restingTint = buttonColor ?: onBg.copy(alpha = 0.6f)
    PopupActionButton(
        onClick = {
            playbackRequest?.cancel()
            playbackRequest = scope.launch {
                playing = true
                error = false
                try {
                    val url = WordAudioPlayer.findAudio(expression, reading)
                    if (url != null) {
                        if (!WordAudioPlayer.playUrlAndAwait(url)) {
                            error = true
                        }
                    } else {
                        error = true
                    }
                } finally {
                    playing = false
                }
            }
        },
        active = playing,
        onBg = onBg,
        modifier = modifier,
    ) { highlighted ->
        val iconTint by animateColorAsState(
            targetValue = when {
                error -> Color(0xFFE57373)
                playing -> accent
                highlighted -> onBg
                else -> restingTint
            },
            animationSpec = tween(durationMillis = 180),
            label = "wordAudioTint",
        )
        Icon(
            imageVector = Icons.Outlined.VolumeUp,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun KanjiEntryCard(
    kanji: KanjiCard,
    fontSize: Int,
    accent: Color,
    secondary: Color,
    border: Color,
    onBg: Color,
    eInkMode: Boolean,
    /** Imported dictionary font; entry text follows it like the WebView's HoshiCustomFont. */
    textFontFamily: FontFamily? = null,
    onRecursiveLookup: ((String, String?, Int?, Float?, Float?, String?) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val strokeFont = remember(context) { FontManager.getKanjiStrokeFontFile(context) }
    val glyphFamily = remember(strokeFont) {
        strokeFont?.let { runCatching { FontFamily(Font(it)) }.getOrNull() }
    }
    Column(modifier = modifier.padding(start = 10.dp, end = 0.dp, top = 12.dp, bottom = 6.dp)) {
        // Glyph
        Text(
            text = kanji.character,
            color = onBg,
            fontSize = (fontSize * 7).sp,
            fontWeight = FontWeight.Normal,
            fontFamily = glyphFamily,
            modifier = Modifier.padding(bottom = 6.dp),
        )

        // Dictionary tag
        if (kanji.dictName.isNotBlank()) {
            dictionaryTag(
                label = kanji.dictName,
                secondary = secondary,
                eInk = eInkMode,
                category = "dictionary",
                fontSize = fontSize,
                fontFamily = textFontFamily,
                modifier = Modifier.padding(top = 2.dp),
            )
        }

        // Meanings
        if (kanji.definitions.isNotEmpty()) {
            KanjiSectionHeader("Meanings", secondary, baseFontSize = fontSize, fontFamily = textFontFamily)
            // WebView renders these as <ol class="kanji-gloss-list"> with padding-left:1.2em,
            // so keep the numbered markers instead of a plain text column.
            SelectionContainer {
                Column(Modifier.padding(start = (fontSize * 1.2).dp)) {
                    kanji.definitions.forEachIndexed { i, def ->
                        var textLayout by remember(def) { mutableStateOf<TextLayoutResult?>(null) }
                        val defModifier = if (onRecursiveLookup != null && def.isNotBlank()) {
                            Modifier
                                .padding(vertical = 1.dp)
                                .pointerInput(def, onRecursiveLookup) {
                                    detectTapGestures { position ->
                                        val layout = textLayout ?: return@detectTapGestures
                                        val offset = layout.getOffsetForPosition(position)
                                        if (offset !in def.indices) return@detectTapGestures
                                        val word = DictionaryCore.lookupWordAt(def, offset)
                                        if (!word.isNullOrBlank()) {
                                            onRecursiveLookup(word, null, null, null, null, "term")
                                        }
                                    }
                                }
                        } else {
                            Modifier
                        }
                        Row(Modifier.padding(bottom = 4.dp)) {
                            Text(
                                text = "${i + 1}.",
                                color = onBg,
                                fontSize = (fontSize - 1).sp,
                                lineHeight = (fontSize + 3).sp,
                            fontFamily = textFontFamily,
                            // Wide enough for "2." in serif custom fonts; a narrower box
                            // wrapped the period onto its own line.
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.width((fontSize * 1.2).dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = def,
                            color = onBg,
                            fontSize = (fontSize - 1).sp,
                            lineHeight = (fontSize + 3).sp,
                            fontFamily = textFontFamily,
                            onTextLayout = { textLayout = it },
                            modifier = defModifier.weight(1f),
                        )
                    }
                }
            }
            }
        }

        // Readings
        if (kanji.onyomi.isNotEmpty() || kanji.kunyomi.isNotEmpty()) {
            KanjiSectionHeader("Readings", secondary, baseFontSize = fontSize, fontFamily = textFontFamily,
                modifier = Modifier.padding(top = 8.dp))
            // base.css: .kanji-readings is a wrapping flex list with gap 8px and 1em readings,
            // so the on'yomi and kun'yomi blocks sit on their own lines.
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                if (kanji.onyomi.isNotEmpty()) {
                    Text(
                        text = kanji.onyomi.joinToString(", "),
                        color = accent,
                        fontSize = fontSize.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = textFontFamily,
                    )
                }
                if (kanji.kunyomi.isNotEmpty()) {
                    Text(
                        text = kanji.kunyomi.joinToString(", "),
                        color = onBg,
                        fontSize = fontSize.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = textFontFamily,
                    )
                }
            }
        }

        // Statistics
        if (kanji.stats.isNotEmpty()) {
            KanjiSectionHeader("Statistics", secondary, baseFontSize = fontSize, fontFamily = textFontFamily,
                modifier = Modifier.padding(top = 8.dp))
            Column(Modifier.padding(top = 2.dp)) {
                kanji.stats.forEach { (label, value) ->
                    Row(
                        verticalAlignment = Alignment.Top,
                        // border-collapse: 0.5.dp avoids doubled 1dp lines between stacked rows
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(width = 0.5.dp, color = border, shape = RectangleShape),
                    ) {
                        Text(
                            text = label,
                            color = secondary,
                            fontSize = (fontSize * 0.9).sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = textFontFamily,
                            modifier = Modifier
                                // base.css: .kanji-info-table-item-header { width: 40% }
                                .weight(0.4f)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            maxLines = 1,
                        )
                        Text(
                            text = value,
                            color = onBg,
                            fontSize = (fontSize * 0.9).sp,
                            fontFamily = textFontFamily,
                            modifier = Modifier
                                .weight(0.6f)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KanjiSectionHeader(
    title: String,
    accent: Color,
    fontScale: Float = 0.85f,
    baseFontSize: Int = 14,
    fontFamily: FontFamily? = null,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title.uppercase(),
        color = accent,
        fontSize = (baseFontSize * fontScale).sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (baseFontSize * 0.05f).sp,
        fontFamily = fontFamily,
        modifier = modifier,
    )
}

/**
 * Recursive-lookup chrome. In `tabs` mode it shows one chip per open frame; in `stack` mode a single
 * back chip. Tapping the active tab pops the stack, matching the WebView renderer.
 */
@Composable
private fun RecursiveNavBar(
    tabs: List<GlossTab>,
    showTabs: Boolean,
    onBg: Color,
    secondary: Color,
    border: Color,
    hoverBg: Color,
    accent: Color,
    fontSize: Int,
    fontFamily: FontFamily? = null,
    chromeStyle: NativeChromeStyle? = null,
    onTabSelect: ((Int) -> Unit)?,
    onBack: (() -> Unit)?,
) {
    val activeIndex = tabs.indexOfFirst { it.active }.takeIf { it >= 0 } ?: 0
    val barBg = chromeStyle?.tabsBg ?: hoverBg
    val barBorder = chromeStyle?.tabsBorderColor ?: border
    val barGap = (chromeStyle?.tabsGapDp ?: 6f).dp
    val barPadH = (chromeStyle?.tabsPadHDp ?: 10f).dp
    val barPadV = (chromeStyle?.tabsPadVDp ?: 6f).dp
    val chipRadius = (chromeStyle?.tabRadiusDp ?: 6f).dp
    val chipPadH = (chromeStyle?.tabPadHDp ?: 10f).dp
    val chipPadV = (chromeStyle?.tabPadVDp ?: 4f).dp
    val chipShape = RoundedCornerShape(chipRadius)
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(barBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = barPadH, vertical = barPadV),
            horizontalArrangement = Arrangement.spacedBy(barGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showTabs) {
                tabs.forEachIndexed { index, tab ->
                    val selected = index == activeIndex
                    val chipBg = if (selected) (chromeStyle?.tabActiveBg ?: onBg.copy(alpha = 0.10f))
                    else (chromeStyle?.tabBg ?: Color.Transparent)
                    val chipBorder = if (selected) (chromeStyle?.tabActiveBorderColor ?: Color.Transparent)
                    else (chromeStyle?.tabBorderColor ?: Color.Transparent)
                    val chipText = if (selected) (chromeStyle?.tabActiveColor ?: accent)
                    else (chromeStyle?.tabColor ?: secondary)
                    val chipWeight = if (selected || chromeStyle?.tabBold == true) FontWeight.Bold else FontWeight.Normal
                    Text(
                        text = tab.label,
                        color = chipText,
                        fontSize = (fontSize - 3).sp,
                        fontWeight = chipWeight,
                        fontFamily = fontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(chipShape)
                            .background(chipBg)
                            .then(if (chipBorder.alpha > 0f) Modifier.border(1.dp, chipBorder, chipShape) else Modifier)
                            .clickable(enabled = !selected) { onTabSelect?.invoke(index) }
                            .padding(horizontal = chipPadH, vertical = chipPadV),
                    )
                }
            } else {
                val previous = tabs.getOrNull(activeIndex - 1) ?: tabs.first()
                Text(
                    text = "← " + previous.label,
                    color = chromeStyle?.tabColor ?: accent,
                    fontSize = (fontSize - 3).sp,
                    fontWeight = if (chromeStyle?.tabBold == true) FontWeight.Bold else FontWeight.Normal,
                    fontFamily = fontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(chipShape)
                        .background(chromeStyle?.tabBg ?: Color.Transparent)
                        .clickable { onBack?.invoke() }
                        .padding(horizontal = chipPadH, vertical = chipPadV),
                )
            }
        }
        HorizontalDivider(color = barBorder)
    }
}
