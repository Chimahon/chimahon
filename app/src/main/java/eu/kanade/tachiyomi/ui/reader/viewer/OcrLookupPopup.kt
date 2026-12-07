package eu.kanade.tachiyomi.ui.reader.viewer

import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import android.webkit.WebView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import eu.kanade.tachiyomi.ui.dictionary.compose.NativeSelectionController
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.style.TextOverflow
import eu.kanade.domain.ui.UiPreferences
import chimahon.DictionaryRepository
import chimahon.anki.Marker
import org.json.JSONObject
import chimahon.KanjiEntry
import chimahon.KanjiResult
import chimahon.LookupResult
import chimahon.MediaInfo
import chimahon.anki.AnkiCardCreator
import chimahon.anki.AnkiMediaRequest
import chimahon.anki.AnkiMediaWarning
import chimahon.anki.AnkiResult
import chimahon.util.ImageEncoder
import eu.kanade.tachiyomi.ui.dictionary.buildKanjiEntryJson
import eu.kanade.tachiyomi.ui.dictionary.DictionaryEntryWebView
import eu.kanade.tachiyomi.ui.dictionary.compose.DictionaryEntryCompose
import eu.kanade.tachiyomi.ui.dictionary.compose.DictionaryCardPreparation
import eu.kanade.tachiyomi.ui.dictionary.compose.prepareDictionaryCards
import eu.kanade.tachiyomi.ui.dictionary.compose.DictionaryPlanPreparation
import eu.kanade.tachiyomi.ui.dictionary.compose.DictionaryPlanSlot
import eu.kanade.tachiyomi.ui.dictionary.compose.DictionaryPlanBuilder
import eu.kanade.tachiyomi.ui.dictionary.compose.rememberDictionaryPlanBuilder
import eu.kanade.tachiyomi.ui.dictionary.compose.GlossTab
import eu.kanade.tachiyomi.ui.dictionary.compose.LocalNativeRecursiveSelection
import eu.kanade.tachiyomi.ui.dictionary.compose.NativeRecursiveSelection
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryColorScheme
import eu.kanade.tachiyomi.ui.dictionary.resolveDictionaryTheme
import eu.kanade.tachiyomi.ui.dictionary.TabInfo
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryPaths
import eu.kanade.tachiyomi.ui.dictionary.getDictionarySourceTitle
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryTitle
import eu.kanade.tachiyomi.ui.dictionary.orderLookupResultsForDisplay
import eu.kanade.tachiyomi.ui.dictionary.stopDictionaryAudio
import eu.kanade.tachiyomi.util.system.toast
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.UUID
import kotlin.math.roundToInt

/** Fire-and-forget scope for Anki mining jobs — survives popup dismissals */
private val miningScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

/** One entry in the recursive-lookup history stack. */
private data class LookupFrame(
    val id: String = UUID.randomUUID().toString(),
    val query: String,
    val sentence: String,
    val sentenceOffset: Int,
    val results: List<LookupResult>,
    val styles: List<chimahon.DictionaryStyle>,
    val mediaDataUris: Map<String, String>,
    val existingExpressions: Set<String>,
    val existingCardIds: Map<String, Long> = emptyMap(),
    val entryJsons: List<String>? = null,
    val profilingId: Long = 0,
    val planSlot: DictionaryPlanSlot? = null,
)

private data class RecursivePopupRequest(
    val id: String = UUID.randomUUID().toString(),
    val query: String,
    val sentence: String,
    val sentenceOffset: Int,
    val tapX: Float? = null,
    val tapY: Float? = null,
    val anchorWidth: Float = 0f,
    val anchorHeight: Float = 0f,
    val screenAnchor: Boolean = false,
    val deferredResult: kotlinx.coroutines.Deferred<chimahon.DictionaryRepository.LookupResult2>,
    val entryJsons: List<String>? = null,
)


@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun OcrLookupPopup(
    visible: Boolean = true,
    lookupString: String,
    fullText: String,
    charOffset: Int,
    onDismiss: () -> Unit,
    webView: WebView?,
    repository: DictionaryRepository,
    anchorX: Float,
    anchorY: Float,
    anchorWidth: Float = 0f,
    anchorHeight: Float = 0f,
    isVertical: Boolean,
    activeProfile: chimahon.anki.AnkiProfile,
    type: String = "manga",
    mediaInfo: MediaInfo? = null,
    screenshot: Bitmap? = null,
    onRequestScreenshot: (suspend () -> Bitmap?)? = null,
    onRequestCover: (suspend () -> ByteArray?)? = null,
    onRequestAnimatedScene: (suspend () -> ByteArray?)? = null,
    onRequestSentenceAudio: (suspend () -> ByteArray?)? = null,
    mediaRequest: AnkiMediaRequest? = null,
    onAnkiMediaWarnings: (List<AnkiMediaWarning>) -> Unit = {},
    onCropTriggered: ((Long, Int?) -> Unit)? = null,
    initialLookupDeferred: kotlinx.coroutines.Deferred<chimahon.DictionaryRepository.LookupResult2>? = null,
    initialEntryJsons: List<String>? = null,
    usePopup: Boolean = true,
    onTermMatched: ((Int, Int) -> Unit)? = null,
    onContentReadyChange: ((Boolean) -> Unit)? = null,
    dismissOnOutsideTap: Boolean = false,
    isRecursiveChild: Boolean = false,
    /** Registers the native entry navigator so hosts can route volume keys like the WebView key listener. */
    onNativeNavigateReady: (((Int) -> Unit)?) -> Unit = {},
    modifier: Modifier = Modifier,
    titleId: String? = null,
) {
    chimahon.diagnostics.LookupProfiler.mark(chimahon.diagnostics.LookupProfiler.latestRequestId, "popup.compose.begin")
    val context = LocalContext.current
    remember(context) { eu.kanade.tachiyomi.ui.dictionary.LookupProfilingAndroid.install(context) }
    val scope = rememberCoroutineScope()
    val dictionaryPrefs = remember { Injekt.get<DictionaryPreferences>() }
    val rendererMode by dictionaryPrefs.renderer().collectAsState()
    val rendererLabel = when (rendererMode) {
        DictionaryPreferences.RENDERER_COMPOSE -> "native"
        DictionaryPreferences.RENDERER_WEBVIEW -> "webview"
        else -> "plain-text"
    }
    LaunchedEffect(rendererMode) {
        if (eu.kanade.tachiyomi.BuildConfig.DEBUG) {
            Log.i("DictProfile", org.json.JSONObject().put("phase", "popup.renderer.selected")
                .put("renderer", rendererLabel)
                .put("source_sha256", eu.kanade.tachiyomi.BuildConfig.DICTIONARY_RENDERER_SOURCE_SHA256)
                .put("start_ns", android.os.SystemClock.elapsedRealtimeNanos()).toString())
        }
    }
    // A missing deferred means "nothing is in flight": the popup starts hidden and reveals on the
    // plan-ready edge (composePlanReady / webContentReady). Reading null as "still loading" made
    // every reader open start in the loading state and reveal a spinner instead of the content.
    var isLoading by remember {
        mutableStateOf(initialLookupDeferred != null && !initialLookupDeferred.isCompleted)
    }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // ── Lookup history stack (single state to batch updates) ──────────────
    data class LookupStackState(
        val stack: List<LookupFrame> = emptyList(),
        val activeIndex: Int = 0,
    ) {
        val currentFrame: LookupFrame? get() = stack.getOrNull(activeIndex)
        fun buildTabs(): List<TabInfo> = stack.mapIndexed { i, frame ->
            TabInfo(label = frame.query.take(16), active = i == activeIndex)
        }
    }
    var lookupStackState by remember { mutableStateOf(LookupStackState()) }
    val currentFrame = lookupStackState.currentFrame
    // Owned by the history, not the temporarily unmounted renderer subtree.
    val historyScrollStates = remember { mutableMapOf<String, androidx.compose.foundation.lazy.LazyListState>() }
    androidx.compose.runtime.SideEffect { historyScrollStates.keys.retainAll(lookupStackState.stack.map { it.id }.toSet()) }
    val historyScrollState = if (rendererMode != DictionaryPreferences.RENDERER_COMPOSE) null else currentFrame?.id?.let { id ->
        historyScrollStates.getOrPut(id) {
            androidx.compose.foundation.lazy.LazyListState(cacheWindow =
                androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow(ahead = 0.dp, behind = 0.dp))
        }
    }
    val results = currentFrame?.results ?: emptyList()
    val styles = currentFrame?.styles ?: emptyList()
    val mediaDataUris = currentFrame?.mediaDataUris ?: emptyMap()
    val existingExpressions = currentFrame?.existingExpressions ?: emptySet()
    var pendingAnkiExpressions by remember { mutableStateOf(emptySet<String>()) }
    val entryJsons = currentFrame?.entryJsons
    var childPopupRequest by remember { mutableStateOf<RecursivePopupRequest?>(null) }
    val nativeRecursiveSelection = remember { NativeRecursiveSelection() }
    nativeRecursiveSelection.onParentScroll = {
        childPopupRequest = null
        nativeRecursiveSelection.clear()
    }
    var contentReady by remember { mutableStateOf(false) }
    var nativeTextSelectionActive by remember { mutableStateOf(false) }
    var activeSelectionController by remember { mutableStateOf<NativeSelectionController?>(null) }
    LaunchedEffect(visible, lookupString) {
        if (!visible) {
            nativeTextSelectionActive = false
            activeSelectionController = null
        } else {
            activeSelectionController = null
        }
    }
    var readyNativeFrameId by remember(visible) { mutableStateOf<String?>(null) }
    // Tracks the lookupGeneration value at the time content was last painted.
    // Used to distinguish a fresh lookup (hide stale content) from a same-lookup
    // invalidation like an Anki-status patch (keep content visible).
    var lastRenderedLookupGeneration by remember { mutableIntStateOf(-1) }
    var lookupGeneration by remember { mutableIntStateOf(0) }
    val lookupInput = remember(lookupString, visible, initialLookupDeferred) { Any() }
    val lookupInputRef = rememberUpdatedState(lookupInput)
    data class LookupPublication(val generation: Int, val input: Any)
    var lookupPublication by remember { mutableStateOf<LookupPublication?>(null) }
    val frameCurrent = lookupPublication?.let { it.generation == lookupGeneration && it.input === lookupInput } == true
    val nativeFrameCurrent = rendererMode != DictionaryPreferences.RENDERER_COMPOSE || frameCurrent
    // The lookup this popup started itself, so a newer keystroke can abandon it instead of letting a
    // stale query run to completion. Caller-supplied deferreds are never cancelled - the caller may
    // still want that result.
    var ownedLookup by remember { mutableStateOf<kotlinx.coroutines.Deferred<chimahon.DictionaryRepository.LookupResult2>?>(null) }
    var cardPreparation by remember { mutableStateOf<DictionaryCardPreparation?>(null) }
    var renderPreparation by remember { mutableStateOf<DictionaryPlanPreparation?>(null) }
    var resultPreparation by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val nativePlanBuilder = remember { java.util.concurrent.atomic.AtomicReference<DictionaryPlanBuilder>() }
    val visibleRef = rememberUpdatedState(visible)

    fun dismissPopup() {
        nativeRecursiveSelection.clear()
        if (!isRecursiveChild) {
            childPopupRequest = null
            webView?.evaluateJavascript(
                "window.DictionaryRenderer && window.DictionaryRenderer.clearRecursiveSelection();",
                null,
            )
        }
        onDismiss()
    }

    androidx.compose.runtime.DisposableEffect(webView, childPopupRequest) {
        if (childPopupRequest != null) {
            webView?.setOnScrollChangeListener { _, _, _, _, _ ->
                childPopupRequest = null
                webView?.evaluateJavascript(
                    "window.DictionaryRenderer && window.DictionaryRenderer.clearRecursiveSelection();",
                    null,
                )
            }
        }
        onDispose { webView?.setOnScrollChangeListener(null) }
    }


    val density = LocalDensity.current

    val dictionaryPreferences = remember { Injekt.get<DictionaryPreferences>() }
    val popupWidthPref by dictionaryPreferences.popupWidth().collectAsState()
    val popupHeightPref by dictionaryPreferences.popupHeight().collectAsState()
    val popupModePref by dictionaryPreferences.popupMode().collectAsState()
    val popupGapPref by dictionaryPreferences.popupGap().collectAsState()
    val avoidCoveringText by dictionaryPreferences.popupAvoidCoveringText().collectAsState()
    val popupFontSizePref by dictionaryPreferences.fontSize().collectAsState()
    val compactGlossary by dictionaryPreferences.compactGlossary().collectAsState()
    val compactTags by dictionaryPreferences.compactTags().collectAsState()
    val eInkMode by dictionaryPreferences.eInkMode().collectAsState()
    val popupSwipeToDismissPref by dictionaryPreferences.popupSwipeToDismiss().collectAsState()
    val popupSwipeThresholdPref by dictionaryPreferences.popupSwipeThreshold().collectAsState()

    val ankiEnabled = activeProfile.ankiEnabled
    val ankiDeck = activeProfile.ankiDeck
    val ankiModel = activeProfile.ankiModel
    val ankiFieldMap = activeProfile.ankiFieldMap
    val ankiDupCheck = activeProfile.ankiDupCheck
    val ankiDupScope = activeProfile.ankiDupScope
    val ankiDupAction = activeProfile.ankiDupAction
    val ankiTags = activeProfile.ankiTags
    val cropMode = activeProfile.ankiCropMode
    val ankiSyncOnCreate = activeProfile.ankiSyncOnCreate

    val showFreqHarmonic by dictionaryPreferences.showFrequencyHarmonic().collectAsState()
    val showFreqAverage by dictionaryPreferences.showFrequencyAverage().collectAsState()
    val groupTerms by dictionaryPreferences.groupTerms().collectAsState()
    val showPitchDiagram by dictionaryPreferences.showPitchDiagram().collectAsState()
    val showPitchNumber by dictionaryPreferences.showPitchNumber().collectAsState()
    val showPitchText by dictionaryPreferences.showPitchText().collectAsState()
    val customCss by dictionaryPreferences.customCss().collectAsState()
    val wordAudioEnabled by dictionaryPreferences.wordAudioEnabled().collectAsState()
    val wordAudioAutoplay by dictionaryPreferences.wordAudioAutoplay().collectAsState()
    val groupPitches by dictionaryPreferences.groupPitches().collectAsState()
    val paginatedScrolling by dictionaryPreferences.paginatedScrolling().collectAsState()
    val paginatedScrollStepSize by dictionaryPreferences.paginatedScrollStepSize().collectAsState()
    val scrollBehavior by dictionaryPreferences.scrollBehavior().collectAsState()
    val showNavigationButtons by dictionaryPreferences.showNavigationButtons().collectAsState()

    val systemIsDark = isSystemInDarkTheme()
    val themeMode by dictionaryPreferences.themeMode().collectAsState()
    val customColor by dictionaryPreferences.customColor().collectAsState()

    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    val appAmoled by uiPreferences.themeDarkAmoled().collectAsState()
    val appThemeMode by uiPreferences.themeMode().collectAsState()
    val appColorTheme by uiPreferences.colorTheme().collectAsState()
    val resolvedTheme = remember(
        themeMode,
        customColor,
        eInkMode,
        systemIsDark,
        appThemeMode,
        appAmoled,
        appColorTheme,
    ) {
        resolveDictionaryTheme(
            themeMode = themeMode,
            customColor = customColor,
            eInkMode = eInkMode,
            forceDefaultTheme = false,
            systemIsDark = systemIsDark,
            appThemeMode = appThemeMode,
            appAmoled = appAmoled,
            appColorTheme = appColorTheme,
        )
    }
    val isDark = resolvedTheme.isDark
    val isAmoled = resolvedTheme.isAmoled
    val seedColor = resolvedTheme.seedColor
    val colorScheme = if (resolvedTheme.useAppTheme) {
        MaterialTheme.colorScheme
    } else {
        remember(isDark, isAmoled, seedColor) {
            getDictionaryColorScheme(isDark, isAmoled, seedColor)
        }
    }
    val BgColor = remember(isDark, isAmoled, seedColor, colorScheme) {
        if (isAmoled && isDark) Color.Black else colorScheme.surface
    }

    /** Perform a dictionary lookup and push a new frame onto the stack. */
    fun pushLookup(
        query: String,
        isRecursive: Boolean = false,
        sentenceContext: String = fullText,
        sentenceOffsetContext: Int = charOffset,
        deferredResult: kotlinx.coroutines.Deferred<chimahon.DictionaryRepository.LookupResult2>? = null,
        entryJsons: List<String>? = null,
    ) {
        chimahon.diagnostics.LookupProfiler.mark(chimahon.diagnostics.LookupProfiler.latestRequestId, "popup.lookup.begin")
        val requestInput = lookupInput
        if (entryJsons != null) {
            if (rendererMode == DictionaryPreferences.RENDERER_COMPOSE) {
                lookupGeneration++
                resultPreparation?.cancel()
                resultPreparation = null
                cardPreparation?.cancel()
                cardPreparation = null
                renderPreparation?.cancel()
                renderPreparation = null
                contentReady = false
            }
            val frame = LookupFrame(
                id = UUID.randomUUID().toString(),
                query = query,
                sentence = sentenceContext,
                sentenceOffset = sentenceOffsetContext,
                results = emptyList(),
                styles = emptyList(),
                mediaDataUris = emptyMap(),
                existingExpressions = emptySet(),
                entryJsons = entryJsons,
                planSlot = if (rendererMode == DictionaryPreferences.RENDERER_COMPOSE) DictionaryPlanSlot(scope) else null,
            )
            val retained = lookupStackState.stack.take(lookupStackState.activeIndex + 1)
            lookupStackState.stack.drop(retained.size).forEach { it.planSlot?.cancel() }
            val truncated = retained + frame
            lookupStackState = LookupStackState(stack = truncated, activeIndex = truncated.size - 1)
            lookupPublication = LookupPublication(lookupGeneration, requestInput)
            errorMessage = null
            isLoading = false
            return
        }

        val cleanQuery = if (isRecursive) {
            cleanRecursivePopupQuery(query, activeProfile.languageCode)
        } else {
            query.trim()
        }

        if (isRecursive && cleanQuery.isBlank()) return

        val finalQuery = if (isRecursive) cleanQuery else query
        val nativeLookup = rendererMode == DictionaryPreferences.RENDERER_COMPOSE
        val previousContentReady = contentReady
        nativeRecursiveSelection.clear()
        val generation = ++lookupGeneration
        resultPreparation?.cancel()
        resultPreparation = null
        cardPreparation?.cancel()
        cardPreparation = null
        renderPreparation?.cancel()
        renderPreparation = null
        contentReady = false

        fun handleResult(result: chimahon.DictionaryRepository.LookupResult2, orderedResults: List<LookupResult>, lookupStart: Long,
            preparedCards: DictionaryCardPreparation? = null, preparedSlot: DictionaryPlanSlot? = null) {
            chimahon.diagnostics.LookupProfiler.mark(result.profilingId, "popup.main.resume")
            chimahon.diagnostics.LookupProfiler.mark(result.profilingId, "popup.renderer",
                "renderer=$rendererLabel generation=$generation recursive=$isRecursive")
            if (generation != lookupGeneration || nativeLookup && (!visibleRef.value || requestInput !== lookupInputRef.value)) {
                preparedCards?.cancel()
                preparedSlot?.cancel()
                return
            }
            if (isRecursive && result.results.isEmpty()) {
                preparedCards?.cancel()
                preparedSlot?.cancel()
                // A miss leaves the parent frame active, including its freshness gate.
                lookupPublication = LookupPublication(generation, requestInput)
                lastRenderedLookupGeneration = generation
                contentReady = previousContentReady
                return
            }

            // Create frame and push immediately — popup shows NOW
            val frame = LookupFrame(
                id = UUID.randomUUID().toString(),
                query = finalQuery,
                sentence = sentenceContext,
                sentenceOffset = sentenceOffsetContext,
                results = orderedResults,
                styles = result.styles,
                mediaDataUris = result.mediaDataUris,
                existingExpressions = emptySet(),
                profilingId = result.profilingId,
                planSlot = if (nativeLookup) preparedSlot else null,
            )

            // Truncate any forward history past the current index, then push
            val retained = if (nativeLookup && !isRecursive) emptyList()
                else lookupStackState.stack.take(lookupStackState.activeIndex + 1)
            lookupStackState.stack.drop(retained.size).forEach { it.planSlot?.cancel() }
            val truncated = retained + frame
            cardPreparation = preparedCards
            renderPreparation = preparedSlot?.current()
            lookupStackState = LookupStackState(stack = truncated, activeIndex = truncated.size - 1)
            lookupPublication = LookupPublication(generation, requestInput)
            chimahon.diagnostics.LookupProfiler.mark(result.profilingId, "results.publish")
            errorMessage = result.error

            isLoading = false

            if (!isRecursive && orderedResults.isNotEmpty()) {
                val firstMatched = orderedResults.firstOrNull()?.matched
                if (firstMatched != null) {
                    val charCount = firstMatched.codePointCount(0, firstMatched.length)
                    val matchOffset = finalQuery.indexOf(firstMatched).coerceAtLeast(0)
                    scope.launch(Dispatchers.Main) {
                        onTermMatched?.invoke(charCount, matchOffset)
                    }
                }
            }

            // Anki duplicate check runs in background, doesn't block UI
            if (ankiEnabled && orderedResults.isNotEmpty()) {
                val uniqueExpressions = orderedResults.map { it.term.expression }.distinct()
                scope.launch(Dispatchers.IO) {
                    val existingCardIds = chimahon.diagnostics.LookupProfiler.elapsedSection(result.profilingId, "work.popup.anki.check") {
                        AnkiCardCreator.checkExistingCardIds(
                            context = context,
                            expressions = uniqueExpressions,
                            deckName = ankiDeck,
                            dupScope = ankiDupScope,
                        )
                    }
                    withContext(Dispatchers.Main) {
                        val stack = lookupStackState.stack.toMutableList()
                        val frameIndex = stack.indexOfFirst { it.id == frame.id }
                        if (frameIndex >= 0) {
                            stack[frameIndex] = stack[frameIndex].copy(
                                existingExpressions = existingCardIds.keys,
                                existingCardIds = existingCardIds,
                            )
                            lookupStackState = lookupStackState.copy(stack = stack)
                        }
                    }
                }
            }

            // Load media in background
            scope.launch(Dispatchers.IO) {
                val media = chimahon.diagnostics.LookupProfiler.operation("popup.media.load") {
                    chimahon.diagnostics.LookupProfiler.section(result.profilingId, "media.load") { repository.loadMediaAsync(orderedResults) }
                }
                if (media.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        val stack = lookupStackState.stack.toMutableList()
                        val frameIndex = stack.indexOfFirst { it.id == frame.id }
                        if (frameIndex >= 0) {
                            stack[frameIndex] = stack[frameIndex].copy(mediaDataUris = media)
                            lookupStackState = lookupStackState.copy(stack = stack)
                        }
                    }
                }
            }
        }

        // Every lookup now goes through Dispatchers.IO, recursive ones included. This used to run
        // inline on the calling thread - a click handler, so the native lookup AND
        // orderLookupResultsForDisplay executed on the main thread, blocking on the
        // DictionaryRepository monitor whenever a background lookup already held it. The "skip the
        // dispatch, it only costs ~5-20ms" comment described the uncontended case; contended, it
        // meant a frozen UI on every word tap.
        val lookupStart = android.os.SystemClock.elapsedRealtime()
        // Abandon the previous popup-owned lookup. Cancelling cannot interrupt an in-flight JNI
        // call, so this does not cut short the native query itself - it does stop the deinflection
        // loop, skips result handling, and prevents a backlog of stale queries piling up while the
        // user types.
        ownedLookup?.cancel()
        val profilingId = if (deferredResult == null) chimahon.diagnostics.LookupProfiler.start(finalQuery) else 0L
        chimahon.diagnostics.LookupProfiler.mark(profilingId, "repo.queued")
        val deferred = deferredResult ?: scope.async(Dispatchers.IO) {
            val termPaths = chimahon.diagnostics.LookupProfiler.section(profilingId, "popup.paths") { getDictionaryPaths(context, activeProfile) }
            repository.lookupWithSearchResolution(finalQuery, termPaths, activeProfile, profilingId)
        }.also { if (deferredResult == null) ownedLookup = it }

        if (!deferred.isCompleted || nativeLookup) {
            // Await and start renderer work without a trip through Main. Publishing still
            // belongs to Main, but popup composition/animation cannot delay preparation.
            val planBuilder = if (nativeLookup) nativePlanBuilder.get() else null
            val preparing = scope.async(Dispatchers.Default) {
                var preparation: DictionaryCardPreparation? = null
                try {
                    chimahon.diagnostics.LookupProfiler.mark(profilingId, "results.prepare.enter")
                    val result = deferred.await()
                    chimahon.diagnostics.LookupProfiler.mark(result.profilingId, "results.await")
                    val ordered = chimahon.diagnostics.LookupProfiler.section(result.profilingId, "results.order") {
                        orderLookupResultsForDisplay(result.results, activeProfile, context)
                    }
                    val canPrepare = nativeLookup && generation == lookupGeneration && visibleRef.value && requestInput === lookupInputRef.value
                    preparation = if (canPrepare && result.session != 0L) {
                        scope.prepareDictionaryCards(
                            results = ordered,
                            session = result.session,
                            groupTerms = groupTerms,
                            dictionaryOrder = activeProfile.dictionaryOrder,
                            profilingId = result.profilingId,
                            resolveTitle = { getDictionaryTitle(context, it) },
                            resolveSourceTitle = { getDictionarySourceTitle(context, it) },
                        )
                    } else null
                    val slot = if (canPrepare && ordered.isNotEmpty() && planBuilder != null) {
                        /* Started through a slot so its first card can be published to the popup
                           before the whole plan is ready. */
                        DictionaryPlanSlot(scope).also { created ->
                            created.start(planBuilder, ordered, result.styles,
                                result.profilingId, preparation, entryJsons)
                        }
                    } else null
                    Result.success(result to Triple(ordered, preparation, slot))
                } catch (error: Exception) {
                    preparation?.cancel()
                    if (error is CancellationException) throw error
                    Result.failure(error)
                }
            }
            resultPreparation = preparing
            // Must await in a coroutine
            scope.launch {
                errorMessage = null
                try {
                    val (result, prepared) = preparing.await().getOrThrow()
                    val (orderedResults, preparedCards, preparedPlanSlot) = prepared
                    if (generation == lookupGeneration) ownedLookup = null
                    handleResult(result, orderedResults, lookupStart, preparedCards, preparedPlanSlot)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (generation != lookupGeneration) return@launch
                    errorMessage = e.message ?: "Lookup failed"
                    isLoading = false
                } finally {
                    if (resultPreparation === preparing) resultPreparation = null
                }
            }
        } else {
            // Deferred already finished, so there is nothing to wait for and no blocking risk. Kept
            // synchronous deliberately: this is the WebView main path, and routing it through a
            // launch would add a dispatch before handleResult updates state - a frame of extra
            // latency on the hot initial-load path for no benefit.
            errorMessage = null
            try {
                @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
                val result = deferred.getCompleted()
                val orderedResults = chimahon.diagnostics.LookupProfiler.section(result.profilingId, "results.order") { orderLookupResultsForDisplay(result.results, activeProfile, context) }
                if (generation == lookupGeneration) ownedLookup = null
                handleResult(result, orderedResults, lookupStart)
            } catch (e: Exception) {
                if (generation != lookupGeneration) return
                errorMessage = e.message ?: "Lookup failed"
                isLoading = false
            }
        }
    }
    val recursiveNavMode by dictionaryPreferences.recursiveLookupMode().collectAsState()

    val windowManager = context.getSystemService(android.view.WindowManager::class.java)!!
    val (screenWidthPx, screenHeightPx) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bounds = windowManager.currentWindowMetrics.bounds
        Pair(bounds.width().toFloat(), bounds.height().toFloat())
    } else {
        @Suppress("DEPRECATION")
        val point = android.graphics.Point()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealSize(point)
        Pair(point.x.toFloat(), point.y.toFloat())
    }

    val (maxWidthDp, maxHeightDp) = with(density) {
        val sw = screenWidthPx.toDp()
        val sh = screenHeightPx.toDp()
        val childMaxWidth = (sw - 12.dp).coerceAtLeast(120.dp)
        val childMaxHeight = maxOf(
            anchorY - with(density) { 12.dp.toPx() },
            screenHeightPx - anchorY - anchorHeight - with(density) { 12.dp.toPx() },
        ).toDp().coerceAtLeast(120.dp)
        Pair(
            if (isRecursiveChild) popupWidthPref.dp.coerceAtMost(childMaxWidth).coerceAtLeast(120.dp)
            else popupWidthPref.dp.coerceAtLeast(280.dp).coerceAtMost(sw * 0.9f),
            if (isRecursiveChild) popupHeightPref.dp.coerceAtMost(childMaxHeight).coerceAtLeast(120.dp)
            else popupHeightPref.dp.coerceAtLeast(200.dp).coerceAtMost(sh * 0.8f),
        )
    }

    val popupWidthPx = with(density) { maxWidthDp.toPx() }
    val popupHeightPx = with(density) { maxHeightDp.toPx() }

    val paddingPx = with(density) { 8.dp.toPx() }
    val gapPx = with(density) { popupGapPref.coerceIn(0, 48).dp.toPx() }
    val minShrinkHeightPx = with(density) { 140.dp.toPx() }
    val minShrinkWidthPx = with(density) { 160.dp.toPx() }

    val screenshotFieldMapped = remember(ankiFieldMap) {
        hasAnkiFieldMarker(ankiFieldMap, Marker.SCREENSHOT)
    }

    val coverFieldMapped = remember(ankiFieldMap) {
        hasAnkiFieldMarker(ankiFieldMap, Marker.COVER)
    }

    val sentenceAudioFieldMapped = remember(ankiFieldMap) {
        hasAnkiFieldMarker(ankiFieldMap, Marker.SENTENCE_AUDIO)
    }

    fun performAnkiLookup(
        index: Int,
        glossaryIndex: Int?,
        selectedDict: String? = null,
        popupSelection: String? = null,
        forceOpen: Boolean = false,
    ) {
        val result = results.getOrNull(index) ?: return
        val expression = result.term.expression
        if (expression in pendingAnkiExpressions) return
        val miningFrame = currentFrame
        val miningSentence = miningFrame?.sentence ?: fullText
        val miningOffset = result.matched
            .takeIf { it.isNotBlank() }
            ?.let { miningSentence.indexOf(it) }
            ?.takeIf { it >= 0 }
            ?: (miningFrame?.sentenceOffset ?: charOffset)

        // Local helper to update the state, which triggers the optimized JS call via DictionaryEntryWebView
        fun updateStatus(expression: String, noteId: Long? = null) {
            val frame = currentFrame ?: return
            val stack = lookupStackState.stack.toMutableList()
            val frameIndex = stack.indexOfFirst { it.id == frame.id }
            if (frameIndex >= 0) {
                val newExisting = frame.existingExpressions + expression
                val newCardIds = noteId?.let { frame.existingCardIds + (expression to it) } ?: frame.existingCardIds
                stack[frameIndex] = stack[frameIndex].copy(
                    existingExpressions = newExisting,
                    existingCardIds = newCardIds,
                )
                lookupStackState = lookupStackState.copy(stack = stack)
            }
        }

        if (forceOpen) {
            val cachedNoteId = currentFrame?.existingCardIds?.get(expression)
            pendingAnkiExpressions = pendingAnkiExpressions + expression
            miningScope.launch {
                try {
                    val noteIds = AnkiCardCreator.findExistingCardIds(
                        context = context,
                        expression = expression,
                        deckName = ankiDeck,
                        dupScope = ankiDupScope,
                    ).ifEmpty { listOfNotNull(cachedNoteId) }
                    if (noteIds.isEmpty()) return@launch
                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                        updateStatus(expression, noteIds.first())
                        chimahon.anki.AnkiDroidBridge(context).guiBrowseNotes(noteIds)
                    }
                } finally {
                    withContext(kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                        pendingAnkiExpressions = pendingAnkiExpressions - expression
                    }
                }
            }
            return
        }

        val shouldUseCropMode = screenshotFieldMapped && cropMode == "crop" && onCropTriggered != null

        if (shouldUseCropMode) {
            pendingAnkiExpressions = pendingAnkiExpressions + expression
            miningScope.launch {
                try {
                    val coverBytes = if (coverFieldMapped) onRequestCover?.invoke() else null
                    val sentenceAudioBytes = if (sentenceAudioFieldMapped && mediaRequest == null) {
                        onRequestSentenceAudio?.invoke()
                    } else {
                        null
                    }
                    val ankiResult = AnkiCardCreator.addToAnki(
                        context = context,
                        result = result,
                        deck = ankiDeck,
                        model = ankiModel,
                        fieldMapJson = ankiFieldMap,
                        tags = ankiTags,
                        dupCheck = ankiDupCheck,
                        dupScope = ankiDupScope,
                        dupAction = ankiDupAction,
                        sentence = miningSentence,
                        offset = miningOffset,
                        media = mediaInfo,
                        coverBytes = coverBytes,
                        sentenceAudioBytes = sentenceAudioBytes,
                        glossaryIndex = glossaryIndex,
                        selection = result.matched,
                        selectedDict = selectedDict,
                        popupSelection = popupSelection,
                        styles = styles,
                        forceOpen = forceOpen,
                        type = type,
                        syncOnCreate = ankiSyncOnCreate,
                        profileId = activeProfile.id,
                        titleId = titleId,
                        mediaRequest = mediaRequest,
                        dictionaryOrder = activeProfile.dictionaryOrder,
                        dictionaryCategories = activeProfile.dictionaryCategoryMap(),
                    )
                    if (ankiResult is AnkiResult.Success || ankiResult is AnkiResult.CardExists || ankiResult is AnkiResult.OpenCard) {
                        withContext(kotlinx.coroutines.Dispatchers.Main) {
                            when (ankiResult) {
                                is AnkiResult.Success -> {
                                    updateStatus(result.term.expression, ankiResult.noteId)
                                    onAnkiMediaWarnings(ankiResult.mediaWarnings)
                                    dismissPopup()
                                    onCropTriggered.invoke(ankiResult.noteId, glossaryIndex)
                                }
                                is AnkiResult.CardExists -> {
                                    updateStatus(result.term.expression, ankiResult.noteId)
                                    context.toast(MR.strings.anki_card_exists)
                                }
                                is AnkiResult.OpenCard -> {
                                    updateStatus(result.term.expression, ankiResult.noteId)
                                    chimahon.anki.AnkiDroidBridge(context).guiBrowseNotes(ankiResult.noteIds)
                                }
                                else -> {}
                            }
                        }
                    } else {
                        withContext(kotlinx.coroutines.Dispatchers.Main) {
                            when (ankiResult) {
                                is AnkiResult.PermissionDenied -> context.toast(MR.strings.pref_anki_permission_denied)
                                is AnkiResult.Error -> context.toast(
                                    context.stringResource(MR.strings.anki_card_error, ankiResult.message),
                                )
                                is AnkiResult.NotConfigured -> context.toast(MR.strings.anki_not_configured)
                                else -> {}
                            }
                        }
                    }
                } finally {
                    withContext(kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                        pendingAnkiExpressions = pendingAnkiExpressions - expression
                    }
                }
            }
        } else {
            pendingAnkiExpressions = pendingAnkiExpressions + expression
            miningScope.launch {
                try {
                    val encoding = if (screenshotFieldMapped && cropMode != "no_screenshot") {
                        onRequestScreenshot?.invoke()?.let { ImageEncoder.encode(it) }
                    } else {
                        null
                    }
                    val screenshotBytes = if (
                        cropMode == chimahon.anki.AnkiScreenshotMode.ANIMATED_SCENE.storageValue &&
                        onRequestAnimatedScene != null
                    ) {
                        onRequestAnimatedScene.invoke()
                    } else {
                        encoding?.bytes
                    }
                    val coverBytes = if (coverFieldMapped) onRequestCover?.invoke() else null
                    val sentenceAudioBytes = if (sentenceAudioFieldMapped && mediaRequest == null) {
                        onRequestSentenceAudio?.invoke()
                    } else {
                        null
                    }
                    val ankiResult = AnkiCardCreator.addToAnki(
                        context = context,
                        result = result,
                        deck = ankiDeck,
                        model = ankiModel,
                        fieldMapJson = ankiFieldMap,
                        tags = ankiTags,
                        dupCheck = ankiDupCheck,
                        dupScope = ankiDupScope,
                        dupAction = ankiDupAction,
                        sentence = miningSentence,
                        offset = miningOffset,
                        media = mediaInfo,
                        glossaryIndex = glossaryIndex,
                        screenshotBytes = screenshotBytes,
                        coverBytes = coverBytes,
                        sentenceAudioBytes = sentenceAudioBytes,
                        selection = result.matched,
                        selectedDict = selectedDict,
                        popupSelection = popupSelection,
                        styles = styles,
                        forceOpen = forceOpen,
                        type = type,
                        syncOnCreate = ankiSyncOnCreate,
                        profileId = activeProfile.id,
                        titleId = titleId,
                        mediaRequest = mediaRequest,
                        dictionaryOrder = activeProfile.dictionaryOrder,
                        dictionaryCategories = activeProfile.dictionaryCategoryMap(),
                    )
                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                        when (ankiResult) {
                            is AnkiResult.Success -> {
                                updateStatus(result.term.expression, ankiResult.noteId)
                                onAnkiMediaWarnings(ankiResult.mediaWarnings)
                                context.toast(MR.strings.anki_card_added)
                            }
                            is AnkiResult.CardExists -> {
                                updateStatus(result.term.expression, ankiResult.noteId)
                                context.toast(MR.strings.anki_card_exists)
                            }
                            is AnkiResult.OpenCard -> {
                                updateStatus(result.term.expression, ankiResult.noteId)
                                chimahon.anki.AnkiDroidBridge(context).guiBrowseNotes(ankiResult.noteIds)
                            }
                            is AnkiResult.PermissionDenied -> context.toast(MR.strings.pref_anki_permission_denied)
                            is AnkiResult.Error -> context.toast(
                                context.stringResource(MR.strings.anki_card_error, ankiResult.message),
                            )
                            is AnkiResult.NotConfigured -> context.toast(MR.strings.anki_not_configured)
                        }
                    }
                } finally {
                    withContext(kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                        pendingAnkiExpressions = pendingAnkiExpressions - expression
                    }
                }
            }
        }
    }

    // Impl stays fresh per recomposition (it captures the current `performAnkiLookup`
    // instance, which closes over the current results/frame/field-map); the ref + remembered
    // wrapper give downstream a stable identity. Remembering the forwarding lambda directly
    // would pin the first lookup's results and mine the wrong card after a re-lookup.
    val onAnkiLookupImpl: ((Int, Int?, String?, String?, Boolean) -> Unit)? = if (ankiEnabled) {
        { index, glossaryIndex, selectedDict, popupSelection, forceOpen ->
            performAnkiLookup(index, glossaryIndex, selectedDict, popupSelection, forceOpen)
        }
    } else {
        null
    }
    val onAnkiLookupRef = rememberUpdatedState(onAnkiLookupImpl)
    val onAnkiLookup: ((Int, Int?, String?, String?, Boolean) -> Unit)? = remember(ankiEnabled) {
        if (ankiEnabled) {
            { a, b, c, d, e -> onAnkiLookupRef.value?.invoke(a, b, c, d, e) }
        } else {
            null
        }
    }

    // === Popup Positioning: priority-based 4-direction ===
    data class PopupLayoutResult(val x: Float, val y: Float, val widthPx: Float, val heightPx: Float)

    val layoutResult = remember(
        anchorX, anchorY, anchorWidth, anchorHeight,
        screenWidthPx, screenHeightPx, popupWidthPx, popupHeightPx, isVertical, popupModePref,
        gapPx, avoidCoveringText, isRecursiveChild,
    ) {
        val w: Float
        val h: Float
        val bestX: Float
        val bestY: Float
        val hasAnchor = anchorWidth > 0f && anchorHeight > 0f

        when (if (isRecursiveChild) "floating" else popupModePref) {
            "full_width" -> {
                w = screenWidthPx
                bestX = 0f
                val preferredH = minOf(popupHeightPx, screenHeightPx)
                if (avoidCoveringText && hasAnchor) {
                    val spaceAbove = (anchorY - gapPx).coerceAtLeast(0f)
                    val spaceBelow = (screenHeightPx - (anchorY + anchorHeight) - gapPx).coerceAtLeast(0f)
                    when {
                        spaceBelow >= preferredH -> {
                            h = preferredH
                            bestY = screenHeightPx - h
                        }
                        spaceAbove >= preferredH -> {
                            h = preferredH
                            bestY = 0f
                        }
                        maxOf(spaceBelow, spaceAbove) >= minShrinkHeightPx -> {
                            if (spaceBelow >= spaceAbove) {
                                h = minOf(preferredH, spaceBelow)
                                bestY = screenHeightPx - h
                            } else {
                                h = minOf(preferredH, spaceAbove)
                                bestY = 0f
                            }
                        }
                        else -> {
                            h = preferredH
                            bestY = if (spaceBelow >= spaceAbove) screenHeightPx - h else 0f
                        }
                    }
                } else {
                    h = preferredH
                    val expH = anchorHeight
                    val bottomY = screenHeightPx - h
                    val overlapsWord = hasAnchor && bottomY < anchorY + expH
                    bestY = if (overlapsWord) 0f else bottomY
                }
            }
            "full_height" -> {
                h = (screenHeightPx - paddingPx * 2).coerceAtLeast(0f)
                bestY = paddingPx
                val baseW = minOf(popupWidthPx, screenWidthPx * 0.5f, screenWidthPx - paddingPx * 2).coerceAtLeast(0f)
                val acx = anchorX + anchorWidth / 2f
                if (avoidCoveringText && hasAnchor) {
                    val spaceLeft = (anchorX - paddingPx - gapPx).coerceAtLeast(0f)
                    val spaceRight = (screenWidthPx - (anchorX + anchorWidth) - paddingPx - gapPx).coerceAtLeast(0f)
                    val preferRight = acx < screenWidthPx / 2f
                    val placeRight = if (preferRight) {
                        spaceRight >= baseW || spaceRight >= spaceLeft
                    } else {
                        spaceLeft < baseW && spaceRight > spaceLeft
                    }
                    val chosenSpace = if (placeRight) spaceRight else spaceLeft
                    w = if (chosenSpace >= baseW) {
                        baseW
                    } else if (chosenSpace >= minShrinkWidthPx) {
                        minOf(baseW, chosenSpace)
                    } else {
                        baseW
                    }
                    bestX = if (placeRight) {
                        (screenWidthPx - w - paddingPx).coerceAtLeast(paddingPx)
                    } else {
                        paddingPx
                    }
                } else {
                    w = baseW
                    bestX = if (acx < screenWidthPx / 2f) {
                        (screenWidthPx - w - paddingPx).coerceAtLeast(paddingPx)
                    } else {
                        paddingPx
                    }
                }
            }
            else -> {
                val prefW = minOf(popupWidthPx, screenWidthPx)
                val prefH = minOf(popupHeightPx, screenHeightPx)

                val ax = anchorX
                val ay = anchorY
                val aw = anchorWidth
                val ah = anchorHeight
                val acx = ax + aw / 2f
                val acy = ay + ah / 2f

                val expW = maxOf(aw, 1f)
                val expH = maxOf(ah, 1f)

                // 4 candidate positions (top-left corner of popup)
                data class Pos(val x: Float, val y: Float)

                val right = Pos(ax + expW + gapPx, acy - prefH / 2f) // Right of full term
                val left = Pos(ax - prefW - gapPx, acy - prefH / 2f) // Left of anchor
                val below = Pos(acx - prefW / 2f, ay + expH + gapPx) // Below full term
                val above = Pos(acx - prefW / 2f, ay - prefH - gapPx) // Above anchor

                val all = listOf(right, left, below, above)

                // Priority order: 0=Right, 1=Left, 2=Below, 3=Above
                val order = if (isRecursiveChild) {
                    if (acy < screenHeightPx / 2f) listOf(2, 3, 0, 1) else listOf(3, 2, 0, 1)
                } else if (isVertical) {
                    if (acx < screenWidthPx / 2f) listOf(0, 1, 2, 3) else listOf(1, 0, 2, 3)
                } else {
                    if (acy < screenHeightPx / 2f) listOf(2, 3, 0, 1) else listOf(3, 2, 0, 1)
                }

                var bx = paddingPx
                var by = paddingPx
                var found = false

                for (idx in order) {
                    val p = all[idx]
                    val maxCx = (screenWidthPx - prefW - paddingPx).coerceAtLeast(paddingPx)
                    val maxCy = (screenHeightPx - prefH - paddingPx).coerceAtLeast(paddingPx)
                    val cx = p.x.coerceIn(paddingPx, maxCx)
                    val cy = p.y.coerceIn(paddingPx, maxCy)

                    val overlaps = cx < ax + expW && cx + prefW > ax &&
                        cy < ay + expH && cy + prefH > ay

                    if (!overlaps) {
                        bx = cx
                        by = cy
                        found = true
                        break
                    }
                }

                if (found) {
                    w = prefW
                    h = prefH
                    bestX = bx
                    bestY = by
                } else if (avoidCoveringText && hasAnchor) {
                    val spaceRight = (screenWidthPx - (ax + expW) - gapPx - paddingPx).coerceAtLeast(0f)
                    val spaceLeft = (ax - gapPx - paddingPx).coerceAtLeast(0f)
                    val spaceBelow = (screenHeightPx - (ay + expH) - gapPx - paddingPx).coerceAtLeast(0f)
                    val spaceAbove = (ay - gapPx - paddingPx).coerceAtLeast(0f)

                    fun tryVerticalShrink(): PopupLayoutResult? {
                        val useBelow = spaceBelow >= spaceAbove
                        val avail = if (useBelow) spaceBelow else spaceAbove
                        if (avail < minShrinkHeightPx) return null
                        val fitW = prefW
                        val fitH = minOf(prefH, avail)
                        val maxX = (screenWidthPx - fitW - paddingPx).coerceAtLeast(paddingPx)
                        val maxY = (screenHeightPx - fitH - paddingPx).coerceAtLeast(paddingPx)
                        val fitX = (acx - fitW / 2f).coerceIn(paddingPx, maxX)
                        val fitY = if (useBelow) {
                            (ay + expH + gapPx).coerceIn(paddingPx, maxY)
                        } else {
                            (ay - gapPx - fitH).coerceIn(paddingPx, maxY)
                        }
                        return PopupLayoutResult(fitX, fitY, fitW, fitH)
                    }

                    fun tryHorizontalShrink(): PopupLayoutResult? {
                        val useRight = spaceRight >= spaceLeft
                        val avail = if (useRight) spaceRight else spaceLeft
                        if (avail < minShrinkWidthPx) return null
                        val fitW = minOf(prefW, avail)
                        val fitH = prefH
                        val maxX = (screenWidthPx - fitW - paddingPx).coerceAtLeast(paddingPx)
                        val maxY = (screenHeightPx - fitH - paddingPx).coerceAtLeast(paddingPx)
                        val fitX = if (useRight) {
                            (ax + expW + gapPx).coerceIn(paddingPx, maxX)
                        } else {
                            (ax - gapPx - fitW).coerceIn(paddingPx, maxX)
                        }
                        val fitY = (acy - fitH / 2f).coerceIn(paddingPx, maxY)
                        return PopupLayoutResult(fitX, fitY, fitW, fitH)
                    }

                    val shrunk = if (isVertical && !isRecursiveChild) {
                        tryHorizontalShrink() ?: tryVerticalShrink()
                    } else {
                        tryVerticalShrink() ?: tryHorizontalShrink()
                    }

                    if (shrunk != null) {
                        w = shrunk.widthPx
                        h = shrunk.heightPx
                        bestX = shrunk.x
                        bestY = shrunk.y
                    } else {
                        w = prefW
                        h = prefH
                        val pref = all[order[0]]
                        bestX = pref.x.coerceIn(paddingPx, (screenWidthPx - w - paddingPx).coerceAtLeast(paddingPx))
                        bestY = pref.y.coerceIn(paddingPx, (screenHeightPx - h - paddingPx).coerceAtLeast(paddingPx))
                    }
                } else {
                    w = prefW
                    h = prefH
                    val pref = all[order[0]]
                    bestX = pref.x.coerceIn(paddingPx, (screenWidthPx - w - paddingPx).coerceAtLeast(paddingPx))
                    bestY = pref.y.coerceIn(paddingPx, (screenHeightPx - h - paddingPx).coerceAtLeast(paddingPx))
                }
            }
        }

        PopupLayoutResult(bestX, bestY, w, h)
    }

    val actualWidthDp = with(density) { layoutResult.widthPx.toDp() }
    val actualHeightDp = with(density) { layoutResult.heightPx.toDp() }
    val configuredPlanBuilder = if (rendererMode == DictionaryPreferences.RENDERER_COMPOSE) rememberDictionaryPlanBuilder(
        with(density) { actualWidthDp.roundToPx() }, popupFontSizePref, eInkMode, customCss, activeProfile, groupTerms,
        eu.kanade.tachiyomi.ui.dictionary.compose.NativeCardOptions(showFreqHarmonic, showFreqAverage,
            showPitchDiagram, showPitchNumber, showPitchText, groupPitches),
        compactGlossary = compactGlossary,
        compactTags = compactTags,
    ) else null
    nativePlanBuilder.set(configuredPlanBuilder)


    LaunchedEffect(visible) {
        if (!visible) {
            nativeRecursiveSelection.clear()
            resultPreparation?.cancel()
            resultPreparation = null
            cardPreparation?.cancel()
            cardPreparation = null
            renderPreparation?.cancel()
            renderPreparation = null
            webView?.let { stopDictionaryAudio(it) }
            if (rendererMode != DictionaryPreferences.RENDERER_COMPOSE) {
                lookupStackState = LookupStackState()
                contentReady = false
            }
            if (!isRecursiveChild) {
                childPopupRequest = null
                webView?.evaluateJavascript(
                    "window.DictionaryRenderer && window.DictionaryRenderer.clearRecursiveSelection();",
                    null,
                )
            }
        }
    }

    // Keys are exactly what determines the lookup: Anki flags only affect the status patch
    // applied after results land, so toggling them must not repeat the native query (it used to
    // re-fire the whole lookup each time the model or deck changed while open).
    LaunchedEffect(lookupString, visible, initialLookupDeferred) {
        if (!visible) return@LaunchedEffect
        if (lookupString.isBlank()) {
            lookupGeneration++
            lookupStackState = LookupStackState()
            isLoading = false
            contentReady = false
            lastRenderedLookupGeneration = -1
            return@LaunchedEffect
        }
        // Native unmounts stale content during lookup, retaining history only as data.
        if (rendererMode != DictionaryPreferences.RENDERER_COMPOSE) lookupStackState = LookupStackState()
        isLoading = false
        pushLookup(lookupString, deferredResult = initialLookupDeferred, entryJsons = initialEntryJsons)
    }

    fun recursiveSentence(sentence: String?): String {
        return sentence?.takeIf { it.isNotBlank() } ?: currentFrame?.sentence ?: fullText
    }

    fun recursiveOffset(sentence: String?, offset: Int?): Int {
        val targetSentence = recursiveSentence(sentence)
        return offset?.coerceIn(0, targetSentence.length)
            ?: currentFrame?.sentenceOffset?.coerceIn(0, targetSentence.length)
            ?: charOffset.coerceIn(0, targetSentence.length)
    }

    // Callbacks forwarded from the WebView bridge
    val onRecursiveLookupImpl: (String, String?, Int?, Float?, Float?, String?) -> Unit = { word, sentence, offset, x, y, type ->
        val targetSentence = recursiveSentence(sentence)
        val targetOffset = recursiveOffset(sentence, offset)
        val dictionaryPaths = runCatching { getDictionaryPaths(context, activeProfile) }
            .getOrElse { chimahon.DictionaryPaths() }
        if (type == "kanji" && dictionaryPaths.kanjiPaths.isNotEmpty()) {
            val kanjiResult = runCatching {
                repository.queryKanji(word)
            }.getOrNull()
            val jsonStrings = kanjiResult?.entries?.map { e ->
                buildKanjiEntryJson(kanjiResult.character, e).toString()
            } ?: emptyList()
            if (recursiveNavMode == "popup") {
                val nativeAnchor = if (rendererMode == DictionaryPreferences.RENDERER_COMPOSE) nativeRecursiveSelection.resolve(1) else null
                val resolvedResult = CompletableDeferred(
                    chimahon.DictionaryRepository.LookupResult2(
                        results = emptyList(),
                        styles = emptyList(),
                        mediaDataUris = emptyMap(),
                        error = null,
                    )
                )
                childPopupRequest = RecursivePopupRequest(
                    query = word,
                    sentence = targetSentence,
                    sentenceOffset = targetOffset,
                    deferredResult = resolvedResult,
                    entryJsons = jsonStrings,
                    tapX = nativeAnchor?.left,
                    tapY = nativeAnchor?.top,
                    anchorWidth = nativeAnchor?.width() ?: 0f,
                    anchorHeight = nativeAnchor?.height() ?: 0f,
                    screenAnchor = nativeAnchor != null,
                )
            } else {
                pushLookup(
                    query = word,
                    isRecursive = true,
                    sentenceContext = targetSentence,
                    sentenceOffsetContext = targetOffset,
                    entryJsons = jsonStrings,
                )
            }
        } else if (recursiveNavMode == "popup") {
            // Sync lookup (same warm path as pushLookup's recursive branch),
            // then create a child popup with the results — no parent WebView update.
            val cleanQuery = cleanRecursivePopupQuery(word, activeProfile.languageCode)
            if (cleanQuery.isNotBlank()) {
                val result = runCatching {
                    repository.lookupWithSearchResolution(cleanQuery, dictionaryPaths, activeProfile)
                }.getOrElse {
                    chimahon.DictionaryRepository.LookupResult2(
                        results = emptyList(),
                        styles = emptyList(),
                        mediaDataUris = emptyMap(),
                        error = it.message,
                    )
                }
                val orderedResults = orderLookupResultsForDisplay(result.results, activeProfile, context)
                val matched = orderedResults.firstOrNull()?.matched
                if (!matched.isNullOrBlank()) {
                    val resolvedResult = CompletableDeferred(
                        chimahon.DictionaryRepository.LookupResult2(
                            results = orderedResults,
                            styles = result.styles,
                            mediaDataUris = result.mediaDataUris,
                            error = result.error,
                            // Grouping is native and reads the session's last lookup. Without this
                            // the child popup used handle 0 and the card preparation crashed.
                            session = result.session,
                        ),
                    )
                    val matchedLength = matched.codePointCount(0, matched.length)
                    val nativeAnchor = if (rendererMode == DictionaryPreferences.RENDERER_COMPOSE) nativeRecursiveSelection.resolve(matchedLength) else null
                    val openChild: (String?) -> Unit = { encodedRect ->
                        val rect = runCatching {
                            val decoded = org.json.JSONTokener(encodedRect).nextValue() as? String
                            decoded?.let { org.json.JSONObject(it) }
                        }.getOrNull()
                        val cssScale = density.density
                        childPopupRequest = RecursivePopupRequest(
                            query = matched,
                            sentence = targetSentence,
                            sentenceOffset = targetOffset,
                            tapX = nativeAnchor?.left ?: ((rect?.optDouble("x")?.toFloat() ?: x ?: 0f) * cssScale),
                            tapY = nativeAnchor?.top ?: ((rect?.optDouble("y")?.toFloat() ?: y ?: 0f) * cssScale),
                            anchorWidth = nativeAnchor?.width() ?: ((rect?.optDouble("width")?.toFloat() ?: 0f) * cssScale),
                            anchorHeight = nativeAnchor?.height() ?: ((rect?.optDouble("height")?.toFloat() ?: 0f) * cssScale),
                            screenAnchor = nativeAnchor != null,
                            deferredResult = resolvedResult,
                        )
                    }
                    if (rendererMode == DictionaryPreferences.RENDERER_COMPOSE || webView == null) {
                        openChild(null)
                    } else {
                        webView.evaluateJavascript(
                            "window.DictionaryRenderer && window.DictionaryRenderer.resolveRecursiveSelection($matchedLength);",
                            openChild,
                        )
                    }
                } else {
                    nativeRecursiveSelection.clear()
                    webView?.evaluateJavascript(
                        "window.DictionaryRenderer && window.DictionaryRenderer.clearRecursiveSelection();",
                        null,
                    )
                }
            }
        } else {
            pushLookup(
                query = word,
                isRecursive = true,
                sentenceContext = targetSentence,
                sentenceOffsetContext = targetOffset,
            )
        }
    }
    // Stable identity across recompositions. The body above dereferences current state at call
    // time, so taps always see fresh data while remember keys and strong skipping stay calm -
    // without this every popup recomposition (e.g. an Anki-status patch) hands a fresh lambda
    // down and recomposes the whole card tree.
    val onRecursiveLookupRef = rememberUpdatedState(onRecursiveLookupImpl)
    val onRecursiveLookup: (String, String?, Int?, Float?, Float?, String?) -> Unit = remember {
        { word, sentence, offset, x, y, type ->
            onRecursiveLookupRef.value(word, sentence, offset, x, y, type)
        }
    }
    val onTabSelect: (Int) -> Unit = remember {
        { idx ->
            if (idx in lookupStackState.stack.indices) {
                lookupStackState = lookupStackState.copy(activeIndex = idx)
            }
        }
    }
    val onBack: () -> Unit = remember {
        {
            if (lookupStackState.activeIndex > 0) lookupStackState = lookupStackState.copy(activeIndex = lookupStackState.activeIndex - 1)
        }
    }
    // Same stability treatment for the ready callbacks crossing into both renderer branches:
    // all state reads happen at callback time, so the remembered instances always see fresh
    // data while the renderer itself can skip. The outer host callback goes through a ref so
    // its identity never matters downstream.
    val contentReadyChangeRef = rememberUpdatedState(onContentReadyChange)
    // Readiness must survive the popup being hidden. The warm WebView can already be painted
    // when a later lookup opens; re-keying this state on `visible` discarded that ready edge,
    // which left `usePopup = false` at alpha 0 until a new ready callback happened to arrive.
    val composeContentReady: (Boolean) -> Unit = remember {
        { ready ->
            // Only the "not ready" edge comes from the loading flag. The ready
            // edge comes from onPlanReady below, because the flag clears while
            // the render plan is still being built - reporting ready there
            // published an empty popup a frame before any glossary existed,
            // which the user saw as a blank surface flash.
            if (!ready) {
                contentReady = false
            }
            if (!ready) contentReadyChangeRef.value?.invoke(false)
        }
    }
    val composePlanReady: () -> Unit = remember(visible, lookupPublication, currentFrame?.id) {
        val publication = lookupPublication
        val frameId = currentFrame?.id
        {
            if (visible && publication != null && publication.generation == lookupGeneration && publication.input === lookupInputRef.value &&
                frameId != null && lookupStackState.currentFrame?.id == frameId) {
                readyNativeFrameId = frameId
                contentReady = true
                lastRenderedLookupGeneration = publication.generation
                chimahon.diagnostics.LookupProfiler.mark(lookupStackState.currentFrame?.profilingId ?: 0L, "popup.plan.ready")
                contentReadyChangeRef.value?.invoke(true)
            }
        }
    }
    val webContentReady: (Boolean) -> Unit = remember {
        { ready ->
            if (ready) {
                // A flush of the pre-result empty page also reports ready; only take the ready
                // edge once a frame for the current lookup has actually been published.
                val pub = lookupPublication
                if (visibleRef.value &&
                    lookupStackState.currentFrame != null &&
                    pub != null &&
                    pub.generation == lookupGeneration &&
                    pub.input === lookupInputRef.value
                ) {
                    contentReady = true
                    lastRenderedLookupGeneration = lookupGeneration
                }
            } else {
                contentReady = false
                lastRenderedLookupGeneration = -1
            }
            contentReadyChangeRef.value?.invoke(ready)
        }
    }

    val outsideTapInteraction = remember { MutableInteractionSource() }
    val revealedFrame = remember { longArrayOf(0L) }
    val recursiveTabs = lookupStackState.buildTabs()
    val showRecursiveChrome = when (recursiveNavMode) {
        "stack" -> lookupStackState.activeIndex > 0
        "popup" -> false
        else -> recursiveTabs.size > 1
    }

    val nativeChromeStyle = if (rendererMode == DictionaryPreferences.RENDERER_COMPOSE) {
        eu.kanade.tachiyomi.ui.dictionary.compose.rememberResolvedNativeChromeStyle(
            customCss = customCss,
            fontSize = popupFontSizePref,
            eInkMode = eInkMode,
            compactGlossary = compactGlossary,
        )
    } else {
        null
    }

    @Composable
    fun RecursiveLookupChrome() {
        if (!showRecursiveChrome) return
        val scrollState = rememberScrollState()
        val chromeBackground = if (eInkMode) {
            if (isDark) Color.Black else Color.White
        } else {
            nativeChromeStyle?.tabsBg ?: nativeChromeStyle?.bgColor ?: BgColor
        }
        val chromeText = if (eInkMode) {
            if (isDark) Color.White else Color.Black
        } else {
            nativeChromeStyle?.tabColor ?: nativeChromeStyle?.textColor ?: colorScheme.onSurface
        }
        val chromeBorder = if (eInkMode) chromeText else (nativeChromeStyle?.tabsBorderColor ?: colorScheme.outlineVariant)
        val tabBorder = if (eInkMode) chromeText else (nativeChromeStyle?.tabBorderColor ?: chromeBorder)
        val tabBg = if (eInkMode) Color.Transparent else (nativeChromeStyle?.tabBg ?: Color.Transparent)
        val chromeAccent = if (eInkMode) chromeText else (nativeChromeStyle?.tabActiveBg ?: colorScheme.primary)
        val chromeActiveBorder = if (eInkMode) chromeText else (nativeChromeStyle?.tabActiveBorderColor ?: chromeAccent)
        val chromeOnAccent = if (eInkMode) chromeBackground else (nativeChromeStyle?.tabActiveColor ?: colorScheme.onPrimary)
        val tabShape = RoundedCornerShape(if (eInkMode) 0.dp else (nativeChromeStyle?.tabRadiusDp ?: 20f).dp)
        val barPadH = (nativeChromeStyle?.tabsPadHDp ?: 12f).dp
        val barPadV = (nativeChromeStyle?.tabsPadVDp ?: 8f).dp
        val barGap = (nativeChromeStyle?.tabsGapDp ?: 6f).dp
        val tabPadH = (nativeChromeStyle?.tabPadHDp ?: 12f).dp
        val tabPadV = (nativeChromeStyle?.tabPadVDp ?: 5f).dp
        val tabTextStyle = if (nativeChromeStyle?.tabBold == true) {
            MaterialTheme.typography.labelMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        } else {
            MaterialTheme.typography.labelMedium
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    val stroke = 1.dp.toPx()
                    drawLine(
                        color = chromeBorder,
                        start = androidx.compose.ui.geometry.Offset(0f, size.height - stroke / 2f),
                        end = androidx.compose.ui.geometry.Offset(size.width, size.height - stroke / 2f),
                        strokeWidth = stroke,
                    )
                },
            color = chromeBackground,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState)
                    .padding(horizontal = barPadH, vertical = barPadV),
                horizontalArrangement = Arrangement.spacedBy(barGap),
            ) {
                if (recursiveNavMode == "stack") {
                    Surface(
                        modifier = Modifier
                            .height(30.dp)
                            .clickable {
                                onBack()
                            },
                        shape = tabShape,
                        color = if (tabBg.alpha > 0f) tabBg else chromeBackground,
                        contentColor = chromeText,
                        border = BorderStroke(1.dp, tabBorder),
                    ) {
                        Text(
                            text = "\u2190 Back",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = tabTextStyle,
                            modifier = Modifier.padding(horizontal = tabPadH, vertical = tabPadV),
                        )
                    }
                } else {
                    recursiveTabs.forEachIndexed { index, tab ->
                        val active = tab.active
                        Surface(
                            modifier = Modifier
                                .height(30.dp)
                                .clickable(enabled = !active) {
                                    onTabSelect(index)
                                },
                            shape = tabShape,
                            color = if (active) chromeAccent else tabBg,
                            contentColor = if (active) chromeOnAccent else chromeText,
                            border = BorderStroke(
                                1.dp,
                                if (active) chromeActiveBorder else tabBorder,
                            ),
                            shadowElevation = if (active && !eInkMode) 2.dp else 0.dp,
                        ) {
                            Text(
                                text = tab.label.take(20) + if (tab.label.length > 20) "\u2026" else "",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = tabTextStyle,
                                modifier = Modifier.padding(horizontal = tabPadH, vertical = tabPadV),
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun PopupCloseChrome() {
        val chromeBackground = if (eInkMode) {
            if (isDark) Color.Black else Color.White
        } else {
            nativeChromeStyle?.bgColor ?: BgColor
        }
        val chromeText = if (eInkMode) {
            if (isDark) Color.White else Color.Black
        } else {
            nativeChromeStyle?.textColor ?: colorScheme.onSurface
        }
        val chromeBorder = if (eInkMode) chromeText else (nativeChromeStyle?.tabsBorderColor ?: colorScheme.outlineVariant)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    val stroke = 1.dp.toPx()
                    drawLine(
                        color = chromeBorder,
                        start = Offset(0f, size.height - stroke / 2f),
                        end = Offset(size.width, size.height - stroke / 2f),
                        strokeWidth = stroke,
                    )
                },
            color = chromeBackground,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = lookupString.take(20) + if (lookupString.length > 20) "…" else "",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium,
                    color = chromeText,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    modifier = Modifier
                        .size(28.dp)
                        .clickable(
                            indication = if (eInkMode) null else androidx.compose.material3.ripple(bounded = true, color = chromeText),
                            interactionSource = remember { MutableInteractionSource() },
                        ) { dismissPopup() },
                    shape = RoundedCornerShape(if (eInkMode) 0.dp else 14.dp),
                    color = Color.Transparent,
                    contentColor = chromeText,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "\u2715",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun PopupContent() {
        val swipeThreshold = with(density) { popupSwipeThresholdPref.dp.toPx() }
        Surface(
            modifier = modifier
                .width(actualWidthDp)
                .height(actualHeightDp)
                // Reveal state is read in the draw phase on purpose: flipping `contentReady` must
                // repaint, not recompose the popup (it was one of the 4.25 compositions per open).
                .graphicsLayer {
                    val readyForRenderer = if (rendererMode == DictionaryPreferences.RENDERER_COMPOSE) {
                        readyNativeFrameId == currentFrame?.id
                    } else {
                        lastRenderedLookupGeneration == lookupGeneration
                    }
                    alpha = if ((currentFrame != null && contentReady && frameCurrent && readyForRenderer) || errorMessage != null) 1f else 0f
                }
                .drawWithContent {
                    drawContent()
                    val requestId = if (visible && contentReady &&
                        (rendererMode != DictionaryPreferences.RENDERER_COMPOSE || readyNativeFrameId == currentFrame?.id)) currentFrame?.profilingId ?: 0L else 0L
                    if (requestId != 0L && revealedFrame[0] != requestId) {
                        revealedFrame[0] = requestId
                        chimahon.diagnostics.LookupProfiler.mark(requestId, "popup.ready_container.draw")
                    }
                }
                .pointerInput(Unit) {
                    if (!popupSwipeToDismissPref) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val ignoreHeight = with(density) { 48.dp.toPx() }
                            if (down.position.y < ignoreHeight) continue

                            var totalDragX = 0f
                            var totalDragY = 0f
                            try {
                                drag(down.id) { change ->
                                    val delta = change.positionChange()
                                    totalDragX += delta.x
                                    totalDragY += delta.y
                                    // If horizontal swipe is dominant and exceeds threshold, dismiss
                                    if (kotlin.math.abs(totalDragX) > swipeThreshold &&
                                        kotlin.math.abs(totalDragX) > kotlin.math.abs(totalDragY) * 1.75f
                                    ) {
                                        dismissPopup()
                                        throw CancellationException("Dismissed by swipe")
                                    }
                                }
                            } catch (e: CancellationException) {
                                if (e.message != "Dismissed by swipe") throw e
                            }
                        }
                    }
                }
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                ) {
                    // Consume taps on the popup itself to prevent them from falling through to the reader
                },
            shape = RoundedCornerShape(if (eInkMode) 0.dp else (nativeChromeStyle?.popupRadiusDp ?: 8f).dp),
            border = if (eInkMode) BorderStroke(1.dp, if (isDark) Color.White else Color.Black) else null,
            color = if (eInkMode) BgColor else (nativeChromeStyle?.bgColor ?: BgColor),
            tonalElevation = 0.dp,
            shadowElevation = if (eInkMode) 0.dp else 6.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                RecursiveLookupChrome()
                if (recursiveNavMode == "popup" && dismissOnOutsideTap) {
                    PopupCloseChrome()
                }
                activeSelectionController?.let { selCtrl ->
                    Surface(
                        color = colorScheme.surfaceVariant.copy(alpha = 0.94f),
                        contentColor = colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = selCtrl.onCopy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) { Text("Copy", style = MaterialTheme.typography.labelMedium) }
                            TextButton(
                                onClick = selCtrl.onSelectAll,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) { Text("Select all", style = MaterialTheme.typography.labelMedium) }
                            selCtrl.onLookup?.let { onSelLookup ->
                                TextButton(
                                    onClick = onSelLookup,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) { Text("Lookup", style = MaterialTheme.typography.labelMedium) }
                            }
                            TextButton(
                                onClick = selCtrl.onClear,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) { Text("Clear", style = MaterialTheme.typography.labelMedium) }
                        }
                    }
                    HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    val nativeContent = rendererMode == DictionaryPreferences.RENDERER_COMPOSE
                    if (nativeContent && (!visible || currentFrame == null || !nativeFrameCurrent)) {
                        // Only WebView needs a warm offscreen shell. Native also stays unmounted
                        // until a frame exists: composing it against the pre-result empty list builds
                        // an empty plan whose ready callback would reveal the popup before the real
                        // content is there.
                        Spacer(Modifier.fillMaxSize())
                    } else if (nativeContent) {
                        CompositionLocalProvider(LocalNativeRecursiveSelection provides nativeRecursiveSelection) {
                        androidx.compose.runtime.SideEffect { nativeRecursiveSelection.color = colorScheme.primary.toArgb() }
                        DictionaryEntryCompose(
                            historyScrollState = historyScrollState,
                            cardPreparation = cardPreparation,
                            renderPreparation = renderPreparation,

                            planSlot = currentFrame?.planSlot,
                            viewportWidthPx = with(density) { actualWidthDp.roundToPx() },
                            profilingId = currentFrame?.profilingId ?: 0L,
                            results = results,
                            styles = styles,
                            mediaDataUris = mediaDataUris,
                            placeholder = if (currentFrame == null) "" else "No results found",
                            fontSize = popupFontSizePref,
                            showFrequencyHarmonic = showFreqHarmonic,
                            showFrequencyAverage = showFreqAverage,
                            groupTerms = groupTerms,
                            showPitchDiagram = showPitchDiagram,
                            showPitchNumber = showPitchNumber,
                            showPitchText = showPitchText,
                            activeProfile = activeProfile,
                            existingExpressions = existingExpressions,
                            pendingAnkiExpressions = pendingAnkiExpressions,
                            entryJsons = entryJsons,
                            customCss = customCss,
                            eInkMode = eInkMode,
                            compactGlossary = compactGlossary,
                            compactTags = compactTags,
                            recursiveNavMode = recursiveNavMode,
                            // Empty: RecursiveLookupChrome() above already renders the tab strip
                            // for every mode. Passing tabs here as well made the renderer draw a
                            // second RecursiveNavBar, so "tabs" mode showed two chrome bars.
                            tabs = emptyList(),
                            wordAudioEnabled = wordAudioEnabled,
                            wordAudioAutoplayOverride = if (visible) wordAudioAutoplay else false,
                            groupPitches = groupPitches,
                            paginatedScrolling = paginatedScrolling,
                            paginatedScrollStep = paginatedScrollStepSize,
                            scrollBehavior = scrollBehavior,
                            showNavigationButtons = showNavigationButtons,
                            onAnkiLookup = onAnkiLookup,
                            onRecursiveLookup = onRecursiveLookup,
                            onTabSelect = onTabSelect,
                            onBack = onBack,
                            isLoading = isLoading,
                            resultsAreOrdered = true,
                            onContentReadyChange = composeContentReady,
                            onPlanReady = composePlanReady,
                            onNavigateReady = onNativeNavigateReady,
                            requestFocusOnMount = true,
                            onTextSelectionActiveChange = { nativeTextSelectionActive = it },
                            onSelectionControllerChanged = { activeSelectionController = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                        }
                    } else if (webView != null) {
                        DictionaryEntryWebView(
                            results = results,
                            styles = styles,
                            mediaDataUris = mediaDataUris,
                            placeholder = if (currentFrame == null) "" else "No results found",
                            headerText = lookupString.take(20) + if (lookupString.length > 20) "…" else "",
                            fontSize = popupFontSizePref,
                            showFrequencyHarmonic = showFreqHarmonic,
                            showFrequencyAverage = showFreqAverage,
                            groupTerms = groupTerms,
                            showPitchDiagram = showPitchDiagram,
                            showPitchNumber = showPitchNumber,
                            showPitchText = showPitchText,
                            activeProfile = activeProfile,
                            existingExpressions = existingExpressions,
                            tabs = lookupStackState.buildTabs(),
                            recursiveNavMode = recursiveNavMode,
                            renderRecursiveChrome = false,
                            customCss = customCss,
                            wordAudioEnabled = wordAudioEnabled,
                            // Suppress autoplay when the popup is hidden (warm shell still in
                            // composition). Without this the WebView fires audio on a new lookup
                            // result even while the popup is invisible to the user.
                            wordAudioAutoplayOverride = if (visible) wordAudioAutoplay else false,
                            groupPitches = groupPitches,
                            requestFocusOnMount = true,
                            entryJsons = entryJsons,
                            webViewProvider = { webView },
                            onAnkiLookup = onAnkiLookup,
                            onRecursiveLookup = onRecursiveLookup,
                            onTabSelect = onTabSelect,
                            onBack = onBack,
                            hideOnContentInvalidated = true,
                            isLoading = isLoading,
                            onContentReadyChange = webContentReady,
                            modifier = Modifier.fillMaxSize(),
                        )
                        }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(16.dp).align(Alignment.Center)
                    )
                }
                }
            }
        }
    }

    // Warm shell: when not visible, render offscreen with alpha=0.
    // The WebView stays in composition, pageReady stays true.
    val hideOffset = (-10_000).dp

    if (usePopup) {
        if (visible) {
            Popup(
                offset = IntOffset(layoutResult.x.roundToInt(), layoutResult.y.roundToInt()),
                onDismissRequest = { dismissPopup() },
                properties = PopupProperties(
                    focusable = dismissOnOutsideTap || nativeTextSelectionActive,
                    dismissOnClickOutside = dismissOnOutsideTap,
                ),
            ) {
                PopupContent()
            }
        } else {
            // Offscreen — keeps composable alive
            Box(Modifier.offset(x = hideOffset, y = hideOffset).alpha(0f)) {
                PopupContent()
            }
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val readyForRenderer = if (rendererMode == DictionaryPreferences.RENDERER_COMPOSE) {
                        readyNativeFrameId == currentFrame?.id
                    } else {
                        lastRenderedLookupGeneration == lookupGeneration
                    }
                    alpha = if (visible && ((currentFrame != null && contentReady && frameCurrent && readyForRenderer) || errorMessage != null)) 1f else 0f
                }
                .offset(
                    x = with(LocalDensity.current) { if (visible) layoutResult.x.toDp() else hideOffset },
                    y = with(LocalDensity.current) { if (visible) layoutResult.y.toDp() else hideOffset },
                )
        ) {
            if (dismissOnOutsideTap) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                        ) {
                            dismissPopup()
                        }
                )
            }
            PopupContent()
        }
    }

    childPopupRequest?.let { request ->
        val childPopupWebView = if (rendererMode == DictionaryPreferences.RENDERER_COMPOSE) null
            else eu.kanade.tachiyomi.ui.dictionary.rememberDictionaryPopupWebView(activeProfile.languageCode)
        val closeChromePx = if (dismissOnOutsideTap && recursiveNavMode == "popup") {
            with(density) { 32.dp.toPx() }
        } else {
            0f
        }
        val tapScreenX = (if (request.screenAnchor) 0f else layoutResult.x) + (request.tapX ?: layoutResult.widthPx / 2f)
        val tapScreenY = (if (request.screenAnchor) 0f else layoutResult.y + closeChromePx) + (request.tapY ?: layoutResult.heightPx / 2f)
        OcrLookupPopup(
            visible = visible,
            lookupString = request.query,
            fullText = request.sentence,
            charOffset = request.sentenceOffset,
            onDismiss = {
                childPopupRequest = null
                nativeRecursiveSelection.clear()
                webView?.evaluateJavascript(
                    "window.DictionaryRenderer && window.DictionaryRenderer.clearRecursiveSelection();",
                    null,
                )
            },
            dismissOnOutsideTap = true,
            webView = childPopupWebView,
            repository = repository,
            anchorX = tapScreenX,
            anchorY = tapScreenY,
            anchorWidth = request.anchorWidth,
            anchorHeight = request.anchorHeight,
            isVertical = isVertical,
            activeProfile = activeProfile,
            type = type,
            mediaInfo = mediaInfo,
            screenshot = screenshot,
            onRequestScreenshot = onRequestScreenshot,
            onRequestCover = onRequestCover,
            onRequestSentenceAudio = onRequestSentenceAudio,
            mediaRequest = mediaRequest,
            onAnkiMediaWarnings = onAnkiMediaWarnings,
            onCropTriggered = onCropTriggered,
            usePopup = usePopup,
            onTermMatched = null,
            onContentReadyChange = null,
            initialLookupDeferred = request.deferredResult,
            initialEntryJsons = request.entryJsons,
            isRecursiveChild = true,
            titleId = titleId,
        )
    }
}

private val RECURSIVE_EDGE_PUNCT_REGEX =
    Regex("^[\\s\\p{Punct}「」『』【】（）〔〕［］｛｝〈〉《》…、。！？!?]+|[\\s\\p{Punct}「」『』【】（）〔〕［］｛｝〈〉《》…、。！？!?]+$")
private val RECURSIVE_CJK_STRIP_REGEX =
    Regex("[\\s\\p{Punct}「」『』【】（）〔〕［］｛｝〈〉《》…、。！？!?]+")
private val RECURSIVE_WHITESPACE_REGEX = Regex("\\s+")
private val CJK_BASE_LANGS = setOf("ja", "zh", "yue", "ko")

internal fun cleanRecursivePopupQuery(query: String, languageCode: String): String {
    val trimmed = query.replace(RECURSIVE_EDGE_PUNCT_REGEX, "").trim()
    if (trimmed.isEmpty()) return ""
    val baseLang = languageCode.trim().substringBefore('-').substringBefore('_').lowercase()
    val hasCjk = trimmed.any { ch ->
        val code = ch.code
        code in 0x3000..0x9FFF ||
            code in 0xF900..0xFAFF ||
            code in 0xFF00..0xFFEF ||
            code in 0x1100..0x11FF ||
            code in 0x3130..0x318F ||
            code in 0xAC00..0xD7AF
    }
    return if (hasCjk || (baseLang in CJK_BASE_LANGS && trimmed.any { it.code > 127 })) {
        trimmed.replace(RECURSIVE_CJK_STRIP_REGEX, "").trim()
    } else {
        trimmed.replace(RECURSIVE_WHITESPACE_REGEX, " ").trim()
    }
}

private fun hasAnkiFieldMarker(fieldMapJson: String, marker: String): Boolean {
    return try {
        val fieldMap = JSONObject(fieldMapJson)
        fieldMap.keys().asSequence().any { key ->
            fieldMap.getString(key).contains(marker)
        }
    } catch (_: Exception) {
        false
    }
}
