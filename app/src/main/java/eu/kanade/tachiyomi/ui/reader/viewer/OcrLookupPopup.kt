package eu.kanade.tachiyomi.ui.reader.viewer

import android.graphics.Bitmap
import android.os.Build
import android.util.Log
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
import eu.kanade.tachiyomi.ui.dictionary.compose.DictionaryEntryCompose
import eu.kanade.tachiyomi.ui.dictionary.compose.NativeCardUiState
import eu.kanade.tachiyomi.ui.dictionary.compose.DictionaryPlanSlot
import eu.kanade.tachiyomi.ui.dictionary.compose.DictionaryPlanBuilder
import eu.kanade.tachiyomi.ui.dictionary.compose.rememberDictionaryPlanBuilder
import eu.kanade.tachiyomi.ui.dictionary.compose.glossaryLookupDispatcher
import eu.kanade.tachiyomi.ui.dictionary.compose.GlossTab
import eu.kanade.tachiyomi.ui.dictionary.compose.LocalNativeDirectSink
import eu.kanade.tachiyomi.ui.dictionary.compose.LocalNativeRecursiveSelection
import eu.kanade.tachiyomi.ui.dictionary.compose.NativeDirectSink
import eu.kanade.tachiyomi.ui.dictionary.compose.NativeRecursiveSelection
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryColorScheme
import eu.kanade.tachiyomi.ui.dictionary.resolveDictionaryTheme
import eu.kanade.tachiyomi.ui.dictionary.TabInfo
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryPaths
import eu.kanade.tachiyomi.ui.dictionary.getDictionarySourceTitle
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryTitle
import eu.kanade.tachiyomi.ui.dictionary.orderLookupResultsForDisplay
import eu.kanade.tachiyomi.util.system.toast
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Constraints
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

/** Mutable non-Compose state for zero-recomposition direct popup pushes. */
private class DirectPopupSession {
    var boundFrameId: String? = null
    var frame: LookupFrame? = null
    var profile: chimahon.anki.AnkiProfile? = null
    var screenshot: Bitmap? = null
    var pendingAnki: Set<String> = emptySet()
    var ankiJob: kotlinx.coroutines.Job? = null
    var mediaJob: kotlinx.coroutines.Job? = null

    fun cancelJobs() {
        ankiJob?.cancel()
        ankiJob = null
        mediaJob?.cancel()
        mediaJob = null
    }

    fun reset() {
        cancelJobs()
        boundFrameId = null
        frame = null
        profile = null
        screenshot = null
        pendingAnki = emptySet()
    }
}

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
    planBridge: ReaderPlanBridge? = null,
    initialEntryJsons: List<String>? = null,
    usePopup: Boolean = true,
    onTermMatched: ((Int, Int) -> Unit)? = null,
    onContentReadyChange: ((Boolean) -> Unit)? = null,
    dismissOnOutsideTap: Boolean = false,
    isRecursiveChild: Boolean = false,
    /** Registers the entry navigator so hosts can route volume keys to the popup. */
    onNativeNavigateReady: (((Int) -> Unit)?) -> Unit = {},
    modifier: Modifier = Modifier,
    titleId: String? = null,
) {
    chimahon.diagnostics.LookupProfiler.mark(chimahon.diagnostics.LookupProfiler.latestRequestId, "popup.compose.begin")
    val context = LocalContext.current
    remember(context) { eu.kanade.tachiyomi.ui.dictionary.LookupProfilingAndroid.install(context) }
    val scope = rememberCoroutineScope()
    val dictionaryPrefs = remember { Injekt.get<DictionaryPreferences>() }
    val rendererLabel = "native"
    LaunchedEffect(Unit) {
        if (eu.kanade.tachiyomi.BuildConfig.DEBUG) {
            Log.i("DictProfile", org.json.JSONObject().put("phase", "popup.renderer.selected")
                .put("renderer", rendererLabel)
                .put("source_sha256", eu.kanade.tachiyomi.BuildConfig.DICTIONARY_RENDERER_SOURCE_SHA256)
                .put("start_ns", android.os.SystemClock.elapsedRealtimeNanos()).toString())
        }
    }
    // A missing deferred means "nothing is in flight": the popup starts hidden and reveals on the
    // plan-ready edge (composePlanReady). Reading null as "still loading" made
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
    val historyCardStates = remember { mutableMapOf<String, MutableMap<Int, NativeCardUiState>>() }
    androidx.compose.runtime.SideEffect {
        val activeIds = lookupStackState.stack.map { it.id }.toSet()
        historyCardStates.keys.retainAll(activeIds)
    }
    val historyCardStatesForFrame = currentFrame?.id?.let { id ->
        historyCardStates.getOrPut(id) { mutableMapOf() }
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
    var lookupGeneration by remember { mutableIntStateOf(0) }
    val lookupInput = remember(lookupString, visible, initialLookupDeferred) { Any() }
    val lookupInputRef = rememberUpdatedState(lookupInput)
    data class LookupPublication(val generation: Int, val input: Any)
    var lookupPublication by remember { mutableStateOf<LookupPublication?>(null) }
    val frameCurrent = lookupPublication?.let { it.generation == lookupGeneration && it.input === lookupInput } == true
    // The lookup this popup started itself, so a newer keystroke can abandon it instead of letting a
    // stale query run to completion. Caller-supplied deferreds are never cancelled - the caller may
    // still want that result.
    var ownedLookup by remember { mutableStateOf<kotlinx.coroutines.Deferred<chimahon.DictionaryRepository.LookupResult2>?>(null) }
    var resultPreparation by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var mediaLoadJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val nativePlanBuilder = remember { java.util.concurrent.atomic.AtomicReference<DictionaryPlanBuilder>() }
    val viewportHeightPxRef = remember { intArrayOf(0) }
    val nativeDirectSink = remember { NativeDirectSink() }
    nativeDirectSink.cardStatesProvider = { frameId -> historyCardStates.getOrPut(frameId) { mutableMapOf() } }
    // Layout & draw-phase only states + plain session holder: mutated directly on Main.immediate
    // by ReaderLookupCoordinator so taps bind Card 0 and patch Anki/media with 0 recompositions.
    val directLayoutState = remember { mutableStateOf<PopupLayoutResult?>(null) }
    val directVisibleState = remember { mutableStateOf(false) }
    val directSession = remember { DirectPopupSession() }
    val visibleRef = rememberUpdatedState(visible)

    fun dismissPopup() {
        nativeRecursiveSelection.clear()
        if (!isRecursiveChild) {
            childPopupRequest = null
        }
        onDismiss()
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
    val dictEInkMode by dictionaryPreferences.eInkMode().collectAsState()
    val appEInkMode by remember { Injekt.get<UiPreferences>().eInkMode() }.collectAsState()
    val eInkMode = appEInkMode || dictEInkMode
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
    val BgColor = remember(isDark, isAmoled, seedColor, colorScheme, eInkMode) {
        when {
            eInkMode -> if (isDark) Color.Black else Color.White
            isAmoled && isDark -> Color.Black
            else -> colorScheme.surface
        }
    }

    /**
     * Runs non-blocking Anki duplicate check and two-stage scoped media loading on IO for either
     * a direct-session frame or a Compose stack frame, delivering patches on [Dispatchers.Main.immediate].
     */
    fun launchPostLookupWork(
        orderedResults: List<LookupResult>,
        profile: chimahon.anki.AnkiProfile,
        profilingId: Long,
        isStillActive: () -> Boolean,
        onAnkiCards: (Map<String, Long>) -> Unit,
        onMedia: (Map<String, String>) -> Unit,
    ): Pair<kotlinx.coroutines.Job?, kotlinx.coroutines.Job> {
        val ankiJob = if (profile.ankiEnabled && orderedResults.isNotEmpty()) {
            val uniqueExpressions = orderedResults.map { it.term.expression }.distinct()
            val deck = profile.ankiDeck
            val dupScope = profile.ankiDupScope
            scope.launch(Dispatchers.IO) {
                val existingCardIds = chimahon.diagnostics.LookupProfiler.elapsedSection(profilingId, "work.popup.anki.check") {
                    AnkiCardCreator.checkExistingCardIds(
                        context = context,
                        expressions = uniqueExpressions,
                        deckName = deck,
                        dupScope = dupScope,
                    )
                }
                if (existingCardIds.isNotEmpty()) {
                    withContext(Dispatchers.Main.immediate) { onAnkiCards(existingCardIds) }
                }
            }
        } else {
            null
        }
        val mediaJob = scope.launch(Dispatchers.IO) {
            val expandedFilter = eu.kanade.tachiyomi.ui.dictionary.initiallyExpandedDictionariesForMedia(
                orderedResults,
                profile,
            )
            val initialResults = if (expandedFilter != null) orderedResults.take(1) else orderedResults
            val initialMedia = if (expandedFilter != null && expandedFilter.isEmpty()) {
                emptyMap()
            } else {
                chimahon.diagnostics.LookupProfiler.operation("popup.media.load") {
                    chimahon.diagnostics.LookupProfiler.section(profilingId, "media.load") {
                        repository.loadMediaAsync(initialResults, expandedFilter)
                    }
                }
            }
            if (initialMedia.isNotEmpty()) {
                withContext(Dispatchers.Main.immediate) { onMedia(initialMedia) }
            }
            if (expandedFilter != null) {
                kotlinx.coroutines.delay(350L)
                if (!isStillActive()) return@launch
                val allMedia = repository.loadMediaAsync(orderedResults)
                if (allMedia.size > initialMedia.size) {
                    withContext(Dispatchers.Main.immediate) { onMedia(allMedia) }
                }
            }
        }
        return ankiJob to mediaJob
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
        if (!isRecursive) {
            childPopupRequest = null
            nativeRecursiveSelection.clear()
        }
        if (entryJsons != null) {
            lookupGeneration++
            resultPreparation?.cancel()
            resultPreparation = null
            contentReady = false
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
                planSlot = DictionaryPlanSlot(scope),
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
        val previousContentReady = contentReady
        nativeRecursiveSelection.clear()
        val generation = ++lookupGeneration
        resultPreparation?.cancel()
        resultPreparation = null
        mediaLoadJob?.cancel()
        mediaLoadJob = null
        contentReady = false

        fun handleResult(
            result: chimahon.DictionaryRepository.LookupResult2,
            orderedResults: List<LookupResult>,
            preparedSlot: DictionaryPlanSlot? = null,
        ) {
            chimahon.diagnostics.LookupProfiler.mark(result.profilingId, "popup.main.resume")
            chimahon.diagnostics.LookupProfiler.mark(result.profilingId, "popup.renderer",
                "renderer=$rendererLabel generation=$generation recursive=$isRecursive")
            if (generation != lookupGeneration || (!visibleRef.value && !directVisibleState.value) || requestInput !== lookupInputRef.value) {
                preparedSlot?.cancel()
                return
            }
            if (isRecursive && result.results.isEmpty()) {
                preparedSlot?.cancel()
                // A miss leaves the parent frame active, including its freshness gate.
                lookupPublication = LookupPublication(generation, requestInput)
                contentReady = previousContentReady
                return
            }

            // Create frame and push immediately — popup shows NOW.
            // Frame query is the top match only (tab label), not the raw
            // lookup string/sentence the user tapped (manga parity).
            val frameId = UUID.randomUUID().toString()
            if (isRecursive) {
                directSession.boundFrameId = null
                nativeDirectSink.clearDirectFrame()
            }
            val frame = LookupFrame(
                id = frameId,
                query = orderedResults.firstOrNull()?.matched ?: finalQuery,
                sentence = sentenceContext,
                sentenceOffset = sentenceOffsetContext,
                results = orderedResults,
                styles = result.styles,
                mediaDataUris = result.mediaDataUris,
                existingExpressions = emptySet(),
                profilingId = result.profilingId,
                planSlot = preparedSlot,
            )

            // Truncate any forward history past the current index, then push
            val retained = if (!isRecursive) emptyList()
                else lookupStackState.stack.take(lookupStackState.activeIndex + 1)
            lookupStackState.stack.drop(retained.size).forEach { it.planSlot?.cancel() }
            val truncated = retained + frame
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

            fun patchStackFrame(transform: (LookupFrame) -> LookupFrame) {
                val stack = lookupStackState.stack.toMutableList()
                val idx = stack.indexOfFirst { it.id == frame.id }
                if (idx >= 0) {
                    stack[idx] = transform(stack[idx])
                    lookupStackState = lookupStackState.copy(stack = stack)
                }
            }

            mediaLoadJob?.cancel()
            val (_, newMediaJob) = launchPostLookupWork(
                orderedResults = orderedResults,
                profile = activeProfile,
                profilingId = result.profilingId,
                isStillActive = { generation == lookupGeneration && visibleRef.value },
                onAnkiCards = { ids -> patchStackFrame { it.copy(existingExpressions = ids.keys, existingCardIds = ids) } },
                onMedia = { media -> patchStackFrame { it.copy(mediaDataUris = media) } },
            )
            mediaLoadJob = newMediaJob
        }

        // Run lookups & Card-0 plan preparation off-main on the dedicated lookup pool so renderer
        // workers never starve taps and Anime / ProcessText / ScreenLookup / recursive lookups all
        // share the same Card-0-first + tile-0 pre-rasterization pipeline.
        ownedLookup?.cancel()
        val profilingId = if (deferredResult == null) chimahon.diagnostics.LookupProfiler.start(finalQuery) else 0L
        chimahon.diagnostics.LookupProfiler.mark(profilingId, "repo.queued")
        val deferred = deferredResult ?: scope.async(glossaryLookupDispatcher) {
            val termPaths = chimahon.diagnostics.LookupProfiler.section(profilingId, "popup.paths") { getDictionaryPaths(context, activeProfile) }
            repository.lookupWithSearchResolution(finalQuery, termPaths, activeProfile, profilingId)
        }.also { if (deferredResult == null) ownedLookup = it }

        val planBuilder = nativePlanBuilder.get()
        val preparing = scope.async(glossaryLookupDispatcher) {
            try {
                chimahon.diagnostics.LookupProfiler.mark(profilingId, "results.prepare.enter")
                val result = deferred.await()
                chimahon.diagnostics.LookupProfiler.mark(result.profilingId, "results.await")
                val ordered = chimahon.diagnostics.LookupProfiler.section(result.profilingId, "results.order") {
                    orderLookupResultsForDisplay(result.results, activeProfile, context)
                }
                val canPrepare = generation == lookupGeneration && (visibleRef.value || directVisibleState.value) && requestInput === lookupInputRef.value
                val slot = if (canPrepare && ordered.isNotEmpty() && planBuilder != null) {
                    DictionaryPlanSlot(scope).also { created ->
                        created.start(
                            planBuilder, ordered, result.styles, result.profilingId, entryJsons,
                            viewportHeightPx = viewportHeightPxRef[0],
                        )
                    }
                } else null
                Result.success(Triple(result, ordered, slot))
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Result.failure(error)
            }
        }
        resultPreparation = preparing
        scope.launch(Dispatchers.Main.immediate) {
            errorMessage = null
            try {
                val (result, orderedResults, preparedPlanSlot) = preparing.await().getOrThrow()
                if (generation == lookupGeneration) ownedLookup = null
                handleResult(result, orderedResults, preparedPlanSlot)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (generation != lookupGeneration) return@launch
                errorMessage = e.message ?: "Lookup failed"
                isLoading = false
            } finally {
                if (resultPreparation === preparing) resultPreparation = null
            }
        }
    }
    val recursiveNavMode by dictionaryPreferences.recursiveLookupMode().collectAsState()

    val windowManager = context.getSystemService(android.view.WindowManager::class.java)!!
    var hostContainerSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val (fallbackWidthPx, fallbackHeightPx) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bounds = windowManager.currentWindowMetrics.bounds
        Pair(bounds.width().toFloat(), bounds.height().toFloat())
    } else {
        @Suppress("DEPRECATION")
        val point = android.graphics.Point()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealSize(point)
        Pair(point.x.toFloat(), point.y.toFloat())
    }
    val screenWidthPx = if (!usePopup && hostContainerSize.width > 0) hostContainerSize.width.toFloat() else fallbackWidthPx
    val screenHeightPx = if (!usePopup && hostContainerSize.height > 0) hostContainerSize.height.toFloat() else fallbackHeightPx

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
    viewportHeightPxRef[0] = popupHeightPx.roundToInt()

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
        val sessionFrame = directSession.frame
        val miningFrame = sessionFrame ?: currentFrame
        val miningResults = miningFrame?.results ?: results
        val miningStyles = miningFrame?.styles ?: styles
        val miningProfile = directSession.profile ?: activeProfile
        if (!miningProfile.ankiEnabled) return
        val result = miningResults.getOrNull(index) ?: return
        val expression = result.term.expression
        if (expression in pendingAnkiExpressions || expression in directSession.pendingAnki) return
        val miningSentence = miningFrame?.sentence ?: fullText
        val miningOffset = result.matched
            .takeIf { it.isNotBlank() }
            ?.let { miningSentence.indexOf(it) }
            ?.takeIf { it >= 0 }
            ?: (miningFrame?.sentenceOffset ?: charOffset)

        val effDeck = miningProfile.ankiDeck
        val effModel = miningProfile.ankiModel
        val effFieldMap = miningProfile.ankiFieldMap
        val effDupCheck = miningProfile.ankiDupCheck
        val effDupScope = miningProfile.ankiDupScope
        val effDupAction = miningProfile.ankiDupAction
        val effTags = miningProfile.ankiTags
        val effCropMode = miningProfile.ankiCropMode
        val effSyncOnCreate = miningProfile.ankiSyncOnCreate
        val effScreenshotMapped = hasAnkiFieldMarker(effFieldMap, Marker.SCREENSHOT)
        val effCoverMapped = hasAnkiFieldMarker(effFieldMap, Marker.COVER)
        val effSentenceAudioMapped = hasAnkiFieldMarker(effFieldMap, Marker.SENTENCE_AUDIO)
        val sessionShot = directSession.screenshot

        fun setPending(add: Boolean) {
            if (sessionFrame != null) {
                val next = if (add) directSession.pendingAnki + expression else directSession.pendingAnki - expression
                directSession.pendingAnki = next
                val cur = directSession.frame
                if (cur != null && cur.id == sessionFrame.id) {
                    nativeDirectSink.listView?.updateDynamicState(cur.mediaDataUris, cur.existingExpressions, next)
                }
            } else {
                pendingAnkiExpressions = if (add) pendingAnkiExpressions + expression else pendingAnkiExpressions - expression
            }
        }

        // Local helper to update the active lookup frame's Anki status immediately.
        fun updateStatus(expression: String, noteId: Long? = null) {
            val curDirect = directSession.frame
            if (curDirect != null && curDirect.id == miningFrame?.id) {
                val newExisting = curDirect.existingExpressions + expression
                val newCardIds = noteId?.let { curDirect.existingCardIds + (expression to it) } ?: curDirect.existingCardIds
                val updated = curDirect.copy(existingExpressions = newExisting, existingCardIds = newCardIds)
                directSession.frame = updated
                nativeDirectSink.listView?.updateDynamicState(updated.mediaDataUris, newExisting, directSession.pendingAnki)
                return
            }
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
            val cachedNoteId = miningFrame?.existingCardIds?.get(expression)
            setPending(true)
            miningScope.launch {
                try {
                    val noteIds = AnkiCardCreator.findExistingCardIds(
                        context = context,
                        expression = expression,
                        deckName = effDeck,
                        dupScope = effDupScope,
                    ).ifEmpty { listOfNotNull(cachedNoteId) }
                    if (noteIds.isEmpty()) return@launch
                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                        updateStatus(expression, noteIds.first())
                        chimahon.anki.AnkiDroidBridge(context).guiBrowseNotes(noteIds)
                        // Screen lookup hosts this popup in a service-owned overlay that
                        // would otherwise stay on top of the Anki browser.
                        (context as? eu.kanade.tachiyomi.ui.dictionary.ScreenLookupService)?.dismissOverlay()
                    }
                } finally {
                    withContext(kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                        setPending(false)
                    }
                }
            }
            return
        }

        val shouldUseCropMode = effScreenshotMapped && effCropMode == "crop" && onCropTriggered != null

        if (shouldUseCropMode) {
            setPending(true)
            miningScope.launch {
                try {
                    val coverBytes = if (effCoverMapped) onRequestCover?.invoke() else null
                    val sentenceAudioBytes = if (effSentenceAudioMapped && mediaRequest == null) {
                        onRequestSentenceAudio?.invoke()
                    } else {
                        null
                    }
                    val ankiResult = AnkiCardCreator.addToAnki(
                        context = context,
                        result = result,
                        deck = effDeck,
                        model = effModel,
                        fieldMapJson = effFieldMap,
                        tags = effTags,
                        dupCheck = effDupCheck,
                        dupScope = effDupScope,
                        dupAction = effDupAction,
                        sentence = miningSentence,
                        offset = miningOffset,
                        media = mediaInfo,
                        coverBytes = coverBytes,
                        sentenceAudioBytes = sentenceAudioBytes,
                        glossaryIndex = glossaryIndex,
                        selection = result.matched,
                        selectedDict = selectedDict,
                        popupSelection = popupSelection,
                        styles = miningStyles,
                        forceOpen = forceOpen,
                        type = type,
                        syncOnCreate = effSyncOnCreate,
                        profileId = miningProfile.id,
                        titleId = titleId,
                        mediaRequest = mediaRequest,
                        dictionaryOrder = miningProfile.dictionaryOrder,
                        dictionaryCategories = miningProfile.dictionaryCategoryMap(),
                        fieldOverwriteModes = miningProfile.ankiFieldOverwriteModeMap(),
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
                                    (context as? eu.kanade.tachiyomi.ui.dictionary.ScreenLookupService)?.dismissOverlay()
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
                        setPending(false)
                    }
                }
            }
        } else {
            setPending(true)
            miningScope.launch {
                try {
                    val encoding = if (effScreenshotMapped && effCropMode != "no_screenshot") {
                        (sessionShot ?: onRequestScreenshot?.invoke())?.let { ImageEncoder.encode(it) }
                    } else {
                        null
                    }
                    val screenshotBytes = if (
                        effCropMode == chimahon.anki.AnkiScreenshotMode.ANIMATED_SCENE.storageValue &&
                        onRequestAnimatedScene != null
                    ) {
                        onRequestAnimatedScene.invoke()
                    } else {
                        encoding?.bytes
                    }
                    val coverBytes = if (effCoverMapped) onRequestCover?.invoke() else null
                    val sentenceAudioBytes = if (effSentenceAudioMapped && mediaRequest == null) {
                        onRequestSentenceAudio?.invoke()
                    } else {
                        null
                    }
                    val ankiResult = AnkiCardCreator.addToAnki(
                        context = context,
                        result = result,
                        deck = effDeck,
                        model = effModel,
                        fieldMapJson = effFieldMap,
                        tags = effTags,
                        dupCheck = effDupCheck,
                        dupScope = effDupScope,
                        dupAction = effDupAction,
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
                        styles = miningStyles,
                        forceOpen = forceOpen,
                        type = type,
                        syncOnCreate = effSyncOnCreate,
                        profileId = miningProfile.id,
                        titleId = titleId,
                        mediaRequest = mediaRequest,
                        dictionaryOrder = miningProfile.dictionaryOrder,
                        dictionaryCategories = miningProfile.dictionaryCategoryMap(),
                        fieldOverwriteModes = miningProfile.ankiFieldOverwriteModeMap(),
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
                                (context as? eu.kanade.tachiyomi.ui.dictionary.ScreenLookupService)?.dismissOverlay()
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
                        setPending(false)
                    }
                }
            }
        }
    }

    // Impl stays fresh per recomposition (it captures the current `performAnkiLookup`
    // instance, which closes over the current results/frame/field-map); the ref + remembered
    // wrapper give downstream a stable identity. Always non-null when planBridge is present so
    // direct-mode taps can honor `payload.profile.ankiEnabled` with zero Compose recomposition.
    val onAnkiLookupImpl: ((Int, Int?, String?, String?, Boolean) -> Unit)? = if (ankiEnabled || planBridge != null) {
        { index, glossaryIndex, selectedDict, popupSelection, forceOpen ->
            performAnkiLookup(index, glossaryIndex, selectedDict, popupSelection, forceOpen)
        }
    } else {
        null
    }
    val onAnkiLookupRef = rememberUpdatedState(onAnkiLookupImpl)
    val onAnkiLookup: ((Int, Int?, String?, String?, Boolean) -> Unit)? = remember(ankiEnabled || planBridge != null) {
        if (ankiEnabled || planBridge != null) {
            { a, b, c, d, e -> onAnkiLookupRef.value?.invoke(a, b, c, d, e) }
        } else {
            null
        }
    }

    // === Popup Positioning: priority-based 4-direction ===
    val incomingLayoutResult = remember(
        anchorX, anchorY, anchorWidth, anchorHeight,
        screenWidthPx, screenHeightPx, popupWidthPx, popupHeightPx, isVertical, popupModePref,
        paddingPx, gapPx, minShrinkWidthPx, minShrinkHeightPx, avoidCoveringText, isRecursiveChild,
    ) {
        computePopupLayout(
            anchorX = anchorX,
            anchorY = anchorY,
            anchorWidth = anchorWidth,
            anchorHeight = anchorHeight,
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            popupWidthPx = popupWidthPx,
            popupHeightPx = popupHeightPx,
            isVertical = isVertical,
            popupMode = popupModePref,
            paddingPx = paddingPx,
            gapPx = gapPx,
            minShrinkWidthPx = minShrinkWidthPx,
            minShrinkHeightPx = minShrinkHeightPx,
            avoidCoveringText = avoidCoveringText,
            isRecursiveChild = isRecursiveChild,
        )
    }

    // Freeze the displayed popup's (x, y, width, height) while a consecutive tap is still
    // loading (`!frameCurrent`) so the outgoing word never jumps or triggers an expensive
    // width-change RenderPlan recompile. Once the new frame lands, swap position & content atomically.
    var frozenDisplayedLayout by remember(visible) { mutableStateOf(incomingLayoutResult) }
    if (!visible || currentFrame == null || frameCurrent) {
        frozenDisplayedLayout = incomingLayoutResult
    }
    val layoutResult = frozenDisplayedLayout
    if (visible && frameCurrent && directSession.boundFrameId == null && directLayoutState.value != layoutResult) {
        directLayoutState.value = layoutResult
    }

    val incomingWidthDp = with(density) { incomingLayoutResult.widthPx.toDp() }
    val actualWidthDp = with(density) { layoutResult.widthPx.toDp() }
    val actualHeightDp = with(density) { layoutResult.heightPx.toDp() }
    val configuredPlanBuilder = rememberDictionaryPlanBuilder(
        with(density) { incomingWidthDp.roundToPx() }, popupFontSizePref, eInkMode, customCss, activeProfile, groupTerms,
        eu.kanade.tachiyomi.ui.dictionary.compose.NativeCardOptions(showFreqHarmonic, showFreqAverage,
            showPitchDiagram, showPitchNumber, showPitchText, groupPitches),
        compactGlossary = compactGlossary,
        compactTags = compactTags,
    )
    nativePlanBuilder.set(configuredPlanBuilder)
    val popupLayoutConfig = remember(
        screenWidthPx, screenHeightPx, popupWidthPx, popupHeightPx, popupModePref,
        paddingPx, gapPx, minShrinkWidthPx, minShrinkHeightPx, avoidCoveringText,
    ) {
        PopupLayoutConfig(
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            popupWidthPx = popupWidthPx,
            popupHeightPx = popupHeightPx,
            popupMode = popupModePref,
            paddingPx = paddingPx,
            gapPx = gapPx,
            minShrinkWidthPx = minShrinkWidthPx,
            minShrinkHeightPx = minShrinkHeightPx,
            avoidCoveringText = avoidCoveringText,
        )
    }
    planBridge?.publish(configuredPlanBuilder, groupTerms, popupLayoutConfig)

    val wordAudioAutoplayRef = rememberUpdatedState(wordAudioAutoplay)
    val wordAudioEnabledRef = rememberUpdatedState(wordAudioEnabled)
    androidx.compose.runtime.DisposableEffect(planBridge) {
        val handler = object : DirectPopupPushHandler {
            override fun isDirectReady(): Boolean = nativeDirectSink.isReady()

            override fun onDirectPlan(
                payload: DirectSessionPayload,
                plan: eu.kanade.tachiyomi.ui.dictionary.compose.RenderPlan,
                isPartial: Boolean,
                firstFrameLatch: java.util.concurrent.CountDownLatch?,
            ): Boolean {
                val frameId = payload.frameId
                val isNewFrame = directSession.boundFrameId != frameId
                nativeDirectSink.audioEnabled = wordAudioEnabledRef.value
                nativeDirectSink.autoplay = wordAudioAutoplayRef.value
                val bound = nativeDirectSink.bindDirect(
                    frameKey = frameId,
                    plan = plan,
                    profile = payload.profile,
                    totalResultsCount = payload.orderedResults.size,
                    firstFrameLatch = firstFrameLatch,
                )
                if (!bound) return false
                directSession.boundFrameId = frameId
                if (payload.layout != null) {
                    directLayoutState.value = payload.layout
                }
                directVisibleState.value = true
                if (isNewFrame) {
                    if (childPopupRequest != null) childPopupRequest = null
                    nativeRecursiveSelection.clear()
                    if (lookupStackState.stack.size > 1) {
                        lookupStackState.stack.forEach { it.planSlot?.cancel() }
                        lookupStackState = LookupStackState()
                    }
                    directSession.cancelJobs()
                    directSession.pendingAnki = emptySet()
                    directSession.profile = payload.profile
                    directSession.screenshot = payload.screenshot
                    directSession.frame = LookupFrame(
                        id = frameId,
                        query = payload.query,
                        sentence = payload.sentence,
                        sentenceOffset = payload.sentenceOffset,
                        results = payload.orderedResults,
                        styles = payload.styles,
                        mediaDataUris = emptyMap(),
                        existingExpressions = emptySet(),
                        profilingId = payload.profilingId,
                        planSlot = payload.planSlot,
                    )
                    chimahon.diagnostics.LookupProfiler.mark(payload.profilingId, "popup.direct.bind")

                    fun patchDirectFrame(transform: (LookupFrame) -> LookupFrame) {
                        val cur = directSession.frame
                        if (cur != null && cur.id == frameId) {
                            val updated = transform(cur)
                            directSession.frame = updated
                            nativeDirectSink.listView?.updateDynamicState(
                                updated.mediaDataUris,
                                updated.existingExpressions,
                                directSession.pendingAnki,
                            )
                        }
                    }

                    val (ankiJob, mediaJob) = launchPostLookupWork(
                        orderedResults = payload.orderedResults,
                        profile = payload.profile,
                        profilingId = payload.profilingId,
                        isStillActive = { directSession.boundFrameId == frameId },
                        onAnkiCards = { ids -> patchDirectFrame { it.copy(existingExpressions = ids.keys, existingCardIds = ids) } },
                        onMedia = { media -> patchDirectFrame { it.copy(mediaDataUris = media) } },
                    )
                    directSession.ankiJob = ankiJob
                    directSession.mediaJob = mediaJob
                }
                return true
            }

            override fun onDirectDismiss() {
                directSession.reset()
                directVisibleState.value = false
                directLayoutState.value = null
                nativeDirectSink.clearDirectFrame()
                nativeDirectSink.listView?.let { listView ->
                    listView.resetScrollToTop()
                    listView.visibility = android.view.View.INVISIBLE
                }
                if (lookupStackState.stack.size > 1) {
                    lookupStackState.stack.forEach { it.planSlot?.cancel() }
                    lookupStackState = LookupStackState()
                }
                if (!isRecursiveChild && childPopupRequest != null) {
                    childPopupRequest = null
                }
                nativeRecursiveSelection.clear()
            }

            override fun currentDisplayedLayout(): PopupLayoutResult? = directLayoutState.value
        }
        planBridge?.attachDirectHandler(handler)
        onDispose {
            directSession.cancelJobs()
            planBridge?.attachDirectHandler(null)
        }
    }

    LaunchedEffect(visible) {
        if (!visible) {
            directSession.reset()
            directVisibleState.value = false
            directLayoutState.value = null
            nativeDirectSink.clearDirectFrame()
            nativeDirectSink.listView?.visibility = android.view.View.GONE
            nativeRecursiveSelection.clear()
            resultPreparation?.cancel()
            resultPreparation = null
            mediaLoadJob?.cancel()
            mediaLoadJob = null
            if (!isRecursiveChild) {
                childPopupRequest = null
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
            return@LaunchedEffect
        }
        isLoading = false
        pushLookup(
            lookupString,
            deferredResult = initialLookupDeferred,
            entryJsons = initialEntryJsons,
        )
    }

    fun recursiveSentence(sentence: String?): String {
        return sentence?.takeIf { it.isNotBlank() } ?: directSession.frame?.sentence ?: currentFrame?.sentence ?: fullText
    }

    fun recursiveOffset(sentence: String?, offset: Int?): Int {
        val targetSentence = recursiveSentence(sentence)
        return offset?.coerceIn(0, targetSentence.length)
            ?: directSession.frame?.sentenceOffset?.coerceIn(0, targetSentence.length)
            ?: currentFrame?.sentenceOffset?.coerceIn(0, targetSentence.length)
            ?: charOffset.coerceIn(0, targetSentence.length)
    }

    // Callbacks forwarded from the WebView bridge
    val onRecursiveLookupImpl: (String, String?, Int?, Float?, Float?, String?) -> Unit = { word, sentence, offset, x, y, type ->
        val effProfile = directSession.profile ?: activeProfile
        val targetSentence = recursiveSentence(sentence)
        val targetOffset = recursiveOffset(sentence, offset)
        val dictionaryPaths = runCatching { getDictionaryPaths(context, effProfile) }
            .getOrElse { chimahon.DictionaryPaths() }
        // If this popup was shown via the zero-recomposition direct session and the user invokes
        // in-popup tabs/stack recursive navigation, promote Tab 0 into lookupStackState right now.
        fun promoteDirectSessionIfNeeded() {
            val sf = directSession.frame ?: return
            directSession.frame = null
            directSession.boundFrameId = null
            nativeDirectSink.clearDirectFrame()
            lookupStackState = LookupStackState(stack = listOf(sf), activeIndex = 0)
            readyNativeFrameId = sf.id
            contentReady = true
        }
        if (type == "kanji" && dictionaryPaths.kanjiPaths.isNotEmpty()) {
            val kanjiResult = runCatching {
                repository.queryKanji(word)
            }.getOrNull()
            val jsonStrings = kanjiResult?.entries?.map { e ->
                buildKanjiEntryJson(kanjiResult.character, e).toString()
            } ?: emptyList()
            if (recursiveNavMode == "popup") {
                val nativeAnchor = nativeRecursiveSelection.resolve(1)
                val resolvedResult = CompletableDeferred(
                    chimahon.DictionaryRepository.LookupResult2(
                        results = emptyList(),
                        styles = emptyList(),
                        mediaDataUris = emptyMap(),
                        error = null,
                    )
                )
                val cssScale = density.density
                childPopupRequest = RecursivePopupRequest(
                    query = word,
                    sentence = targetSentence,
                    sentenceOffset = targetOffset,
                    deferredResult = resolvedResult,
                    entryJsons = jsonStrings,
                    tapX = nativeAnchor?.left ?: x?.let { it * cssScale },
                    tapY = nativeAnchor?.top ?: y?.let { it * cssScale },
                    anchorWidth = nativeAnchor?.width() ?: 0f,
                    anchorHeight = nativeAnchor?.height() ?: 0f,
                    screenAnchor = nativeAnchor != null || x != null || y != null,
                )
            } else {
                promoteDirectSessionIfNeeded()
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
            val cleanQuery = cleanRecursivePopupQuery(word, effProfile.languageCode)
            if (cleanQuery.isNotBlank()) {
                val result = runCatching {
                    repository.lookupWithSearchResolution(cleanQuery, dictionaryPaths, effProfile)
                }.getOrElse {
                    chimahon.DictionaryRepository.LookupResult2(
                        results = emptyList(),
                        styles = emptyList(),
                        mediaDataUris = emptyMap(),
                        error = it.message,
                    )
                }
                val orderedResults = orderLookupResultsForDisplay(result.results, effProfile, context)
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
                    val nativeAnchor = nativeRecursiveSelection.resolve(matchedLength)
                    val cssScale = density.density
                    childPopupRequest = RecursivePopupRequest(
                        query = matched,
                        sentence = targetSentence,
                        sentenceOffset = targetOffset,
                        tapX = nativeAnchor?.left ?: x?.let { it * cssScale },
                        tapY = nativeAnchor?.top ?: y?.let { it * cssScale },
                        anchorWidth = nativeAnchor?.width() ?: 0f,
                        anchorHeight = nativeAnchor?.height() ?: 0f,
                        screenAnchor = nativeAnchor != null || x != null || y != null,
                        deferredResult = resolvedResult,
                    )
                } else {
                    nativeRecursiveSelection.clear()
                }
            }
        } else {
            promoteDirectSessionIfNeeded()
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
                directSession.boundFrameId = null
                nativeDirectSink.clearDirectFrame()
                lookupStackState = lookupStackState.copy(activeIndex = idx)
            }
        }
    }
    val onBack: () -> Unit = remember {
        {
            if (lookupStackState.activeIndex > 0) {
                directSession.boundFrameId = null
                nativeDirectSink.clearDirectFrame()
                lookupStackState = lookupStackState.copy(activeIndex = lookupStackState.activeIndex - 1)
            }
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
                chimahon.diagnostics.LookupProfiler.mark(lookupStackState.currentFrame?.profilingId ?: 0L, "popup.plan.ready")
                contentReadyChangeRef.value?.invoke(true)
            }
        }
    }

    val revealedFrame = remember { longArrayOf(0L) }
    val recursiveTabs = lookupStackState.buildTabs()
    val showRecursiveChrome = when (recursiveNavMode) {
        "stack" -> lookupStackState.activeIndex > 0
        "popup" -> false
        else -> recursiveTabs.size > 1
    }

    val nativeChromeStyle = eu.kanade.tachiyomi.ui.dictionary.compose.rememberResolvedNativeChromeStyle(
        customCss = customCss,
        fontSize = popupFontSizePref,
        eInkMode = eInkMode,
        compactGlossary = compactGlossary,
    )

    val headerTabScrollState = rememberScrollState()
    var headerTabsHeightPx by remember { mutableIntStateOf(0) }

    @Composable
    fun RecursiveLookupChrome() {
        if (!showRecursiveChrome) return
        val chromeBackground = if (eInkMode) {
            if (isDark) Color.Black else Color.White
        } else {
            nativeChromeStyle.tabsBg ?: nativeChromeStyle.bgColor
        }
        val chromeText = if (eInkMode) {
            if (isDark) Color.White else Color.Black
        } else {
            nativeChromeStyle.tabColor ?: nativeChromeStyle.textColor
        }
        val chromeBorder = if (eInkMode) chromeText else (nativeChromeStyle.tabsBorderColor ?: colorScheme.outlineVariant)
        val tabBorder = if (eInkMode) chromeText else (nativeChromeStyle.tabBorderColor ?: chromeBorder)
        val tabBg = if (eInkMode) Color.Transparent else (nativeChromeStyle.tabBg ?: Color.Transparent)
        val chromeAccent = if (eInkMode) chromeText else (nativeChromeStyle.tabActiveBg ?: colorScheme.primary)
        val chromeActiveBorder = if (eInkMode) chromeText else (nativeChromeStyle.tabActiveBorderColor ?: chromeAccent)
        val chromeOnAccent = if (eInkMode) chromeBackground else (nativeChromeStyle.tabActiveColor ?: colorScheme.onPrimary)
        val tabShape = RoundedCornerShape(if (eInkMode) 0.dp else (nativeChromeStyle.tabRadiusDp ?: 20f).dp)
        val barPadH = (nativeChromeStyle.tabsPadHDp ?: 12f).dp
        val barPadV = (nativeChromeStyle.tabsPadVDp ?: 8f).dp
        val barGap = (nativeChromeStyle.tabsGapDp ?: 6f).dp
        val tabPadH = (nativeChromeStyle.tabPadHDp ?: 12f).dp
        val tabPadV = (nativeChromeStyle.tabPadVDp ?: 5f).dp
        val tabTextStyle = if (nativeChromeStyle.tabBold) {
            MaterialTheme.typography.labelMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        } else {
            MaterialTheme.typography.labelMedium
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { headerTabsHeightPx = it.size.height }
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
                    .horizontalScroll(headerTabScrollState)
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
            nativeChromeStyle.bgColor
        }
        val chromeText = if (eInkMode) {
            if (isDark) Color.White else Color.Black
        } else {
            nativeChromeStyle.textColor
        }
        val chromeBorder = if (eInkMode) chromeText else (nativeChromeStyle.tabsBorderColor ?: colorScheme.outlineVariant)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { headerTabsHeightPx = it.size.height }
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
                val displayQuery = currentFrame?.query?.takeIf { it.isNotBlank() } ?: lookupString
                Text(
                    text = displayQuery.take(20) + if (displayQuery.length > 20) "…" else "",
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
        val lastShownSize = remember { intArrayOf(0, 0) }
        Surface(
            modifier = modifier
                .layout { measurable, _ ->
                    val hiddenOverlay = !usePopup && !visible && !directVisibleState.value
                    if (hiddenOverlay) {
                        val w = lastShownSize[0].takeIf { it > 0 } ?: popupWidthPx.roundToInt().coerceAtLeast(1)
                        val h = lastShownSize[1].takeIf { it > 0 } ?: popupHeightPx.roundToInt().coerceAtLeast(1)
                        val p = measurable.measure(Constraints.fixed(w, h))
                        // Keep RecyclerView attached & laid out at its non-zero popup size off-screen
                        // so CardViewHolder(0) is never detached on dismiss and reopen binds synchronously.
                        layout(0, 0) { p.place(-w - 1000, -h - 1000) }
                    } else {
                        val lay = directLayoutState.value ?: layoutResult
                        val w = lay.widthPx.roundToInt().coerceAtLeast(0)
                        val h = lay.heightPx.roundToInt().coerceAtLeast(0)
                        if (w > 0 && h > 0) {
                            lastShownSize[0] = w
                            lastShownSize[1] = h
                        }
                        val p = measurable.measure(Constraints.fixed(w, h))
                        layout(w, h) { p.place(0, 0) }
                    }
                }
                // Reveal state is read in the draw phase on purpose: flipping `contentReady` or
                // `directVisibleState` must repaint, not recompose the popup. Once a frame has already
                // been revealed in this open session (`readyNativeFrameId != null`), keep alpha=1f
                // across consecutive taps so the popup swaps directly in place without a blank E-Ink flash.
                .graphicsLayer {
                    val readyForRenderer = readyNativeFrameId == currentFrame?.id
                    val keepVisibleAcrossTap = readyNativeFrameId != null && currentFrame != null
                    val directVis = directVisibleState.value
                    alpha = if (directVis || (visible && ((currentFrame != null && contentReady && frameCurrent && readyForRenderer) || keepVisibleAcrossTap || errorMessage != null))) 1f else 0f
                }
                .drawWithContent {
                    if (!usePopup && !visible && !directVisibleState.value) return@drawWithContent
                    drawContent()
                    val requestId = if (visible && contentReady && readyNativeFrameId == currentFrame?.id) {
                        currentFrame?.profilingId ?: 0L
                    } else 0L
                    if (requestId != 0L && revealedFrame[0] != requestId) {
                        revealedFrame[0] = requestId
                        chimahon.diagnostics.LookupProfiler.mark(requestId, "popup.ready_container.draw")
                    }
                }
                .pointerInput(popupSwipeToDismissPref, popupSwipeThresholdPref) {
                    if (!popupSwipeToDismissPref) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            if (!visibleRef.value && !directVisibleState.value) continue
                            if (nativeTextSelectionActive) continue
                            if (showRecursiveChrome && recursiveNavMode != "stack" &&
                                headerTabScrollState.maxValue > 0 && down.position.y < headerTabsHeightPx
                            ) {
                                continue
                            }

                            var totalDragX = 0f
                            var totalDragY = 0f
                            var prevPos = down.position
                            while (true) {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                val delta = change.position - prevPos
                                prevPos = change.position
                                totalDragX += delta.x
                                totalDragY += delta.y
                                if (kotlin.math.abs(totalDragY) > swipeThreshold &&
                                    kotlin.math.abs(totalDragY) > kotlin.math.abs(totalDragX) * 1.5f
                                ) {
                                    break
                                }
                                // If horizontal swipe is dominant and exceeds threshold, dismiss
                                if (kotlin.math.abs(totalDragX) > swipeThreshold &&
                                    kotlin.math.abs(totalDragX) > kotlin.math.abs(totalDragY) * 1.75f
                                ) {
                                    change.consume()
                                    dismissPopup()
                                    break
                                }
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
            shape = RoundedCornerShape(if (eInkMode) 0.dp else (nativeChromeStyle.popupRadiusDp ?: 8f).dp),
            border = if (eInkMode) BorderStroke(1.dp, if (isDark) Color.White else Color.Black) else null,
            color = if (eInkMode) BgColor else nativeChromeStyle.bgColor,
            tonalElevation = 0.dp,
            shadowElevation = if (eInkMode) 0.dp else 6.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                RecursiveLookupChrome()
                if (recursiveNavMode == "popup" && dismissOnOutsideTap) {
                    PopupCloseChrome()
                }
                activeSelectionController?.let { selCtrl ->
                    val selBarColor = if (eInkMode) {
                        if (isDark) Color.Black else Color.White
                    } else {
                        colorScheme.surfaceVariant.copy(alpha = 0.94f)
                    }
                    val selBarTextColor = if (eInkMode) {
                        if (isDark) Color.White else Color.Black
                    } else {
                        colorScheme.onSurfaceVariant
                    }
                    Surface(
                        color = selBarColor,
                        contentColor = selBarTextColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (eInkMode) {
                                    Modifier.drawBehind {
                                        val stroke = 1.dp.toPx()
                                        drawLine(
                                            color = selBarTextColor,
                                            start = androidx.compose.ui.geometry.Offset(0f, size.height - stroke / 2f),
                                            end = androidx.compose.ui.geometry.Offset(size.width, size.height - stroke / 2f),
                                            strokeWidth = stroke,
                                        )
                                    }
                                } else {
                                    Modifier
                                },
                            ),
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
                            if (selCtrl.onShare != null || selCtrl.processTextActions.isNotEmpty()) {
                                var moreExpanded by remember(selCtrl.text) { mutableStateOf(false) }
                                Box {
                                    TextButton(
                                        onClick = { moreExpanded = true },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    ) { Text("More", style = MaterialTheme.typography.labelMedium) }
                                    androidx.compose.material3.DropdownMenu(
                                        expanded = moreExpanded,
                                        onDismissRequest = { moreExpanded = false },
                                    ) {
                                        selCtrl.onShare?.let { onShare ->
                                            androidx.compose.material3.DropdownMenuItem(
                                                text = { Text("Share") },
                                                onClick = {
                                                    moreExpanded = false
                                                    onShare()
                                                },
                                            )
                                        }
                                        selCtrl.processTextActions.forEach { action ->
                                            androidx.compose.material3.DropdownMenuItem(
                                                text = { Text(action.label) },
                                                onClick = {
                                                    moreExpanded = false
                                                    selCtrl.onProcessText?.invoke(action)
                                                },
                                            )
                                        }
                                    }
                                }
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
                    val keepMounted = !usePopup || (visible && currentFrame != null)
                    if (!keepMounted) {
                        Spacer(Modifier.fillMaxSize())
                    } else {
                        CompositionLocalProvider(
                            LocalNativeRecursiveSelection provides nativeRecursiveSelection,
                            LocalNativeDirectSink provides nativeDirectSink,
                        ) {
                        androidx.compose.runtime.SideEffect { nativeRecursiveSelection.color = colorScheme.primary.toArgb() }
                        DictionaryEntryCompose(
                            historyCardStates = historyCardStatesForFrame,
                            frameKey = currentFrame?.id ?: "",
                            planSlot = currentFrame?.planSlot,
                            viewportWidthPx = with(density) { actualWidthDp.roundToPx() },
                            profilingId = currentFrame?.profilingId ?: 0L,
                            results = results,
                            styles = styles,
                            mediaDataUris = mediaDataUris,
                            placeholder = "No results found",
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
                            isLoading = isLoading || currentFrame == null,
                            resultsAreOrdered = true,
                            onContentReadyChange = composeContentReady,
                            onPlanReady = composePlanReady,
                            onNavigateReady = onNativeNavigateReady,
                            requestFocusOnMount = visible,
                            onTextSelectionActiveChange = { nativeTextSelectionActive = it },
                            onSelectionControllerChanged = { activeSelectionController = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                        }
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
        }
    } else {
        // Keep the in-window overlay mounted across dismissals (0x0 layout + alpha=0 when hidden)
        // so NativeDictionaryListView stays attached for zero-hop direct push on Tap #1 & reopens.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { hostContainerSize = it }
                .graphicsLayer {
                    val readyForRenderer = readyNativeFrameId == currentFrame?.id
                    val keepVisibleAcrossTap = readyNativeFrameId != null && currentFrame != null
                    val directVis = directVisibleState.value
                    alpha = if (directVis || (visible && ((currentFrame != null && contentReady && frameCurrent && readyForRenderer) || keepVisibleAcrossTap || errorMessage != null))) 1f else 0f
                },
        ) {
            if (visible && dismissOnOutsideTap) {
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
            Box(
                modifier = Modifier.offset {
                    if (!visible && !directVisibleState.value) {
                        IntOffset.Zero
                    } else {
                        val lay = directLayoutState.value ?: layoutResult
                        IntOffset(lay.x.roundToInt(), lay.y.roundToInt())
                    }
                },
            ) {
                PopupContent()
            }
        }
    }

    childPopupRequest?.let { request ->
        androidx.compose.runtime.key(request) {
        val closeChromePx = if (dismissOnOutsideTap && recursiveNavMode == "popup") {
            with(density) { 32.dp.toPx() }
        } else {
            0f
        }
        val parentLayout = directLayoutState.value ?: layoutResult
        val tapScreenX = (if (request.screenAnchor) 0f else parentLayout.x) + (request.tapX ?: parentLayout.widthPx / 2f)
        val tapScreenY = (if (request.screenAnchor) 0f else parentLayout.y + closeChromePx) + (request.tapY ?: parentLayout.heightPx / 2f)
        OcrLookupPopup(
            visible = visible || directVisibleState.value,
            lookupString = request.query,
            fullText = request.sentence,
            charOffset = request.sentenceOffset,
            onDismiss = {
                childPopupRequest = null
                nativeRecursiveSelection.clear()
            },
            dismissOnOutsideTap = true,
            repository = repository,
            anchorX = tapScreenX,
            anchorY = tapScreenY,
            anchorWidth = request.anchorWidth,
            anchorHeight = request.anchorHeight,
            isVertical = isVertical,
            activeProfile = directSession.profile ?: activeProfile,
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
