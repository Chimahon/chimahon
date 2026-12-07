package eu.kanade.tachiyomi.ui.dictionary

import android.webkit.WebView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cafe.adriel.voyager.navigator.tab.TabOptions
import chimahon.DictionaryRepository
import chimahon.DictionaryStyle
import eu.kanade.tachiyomi.ui.dictionary.compose.DictionaryCardPreparation
import eu.kanade.tachiyomi.ui.dictionary.compose.DictionaryEntryCompose
import eu.kanade.tachiyomi.ui.dictionary.compose.DictionaryPlanSlot
import eu.kanade.tachiyomi.ui.dictionary.compose.GlossTab
import eu.kanade.tachiyomi.ui.dictionary.compose.prepareDictionaryCards
import chimahon.LookupResult
import chimahon.anki.AnkiCardCreator
import chimahon.anki.AnkiDroidBridge
import chimahon.anki.AnkiResult
import chimahon.dictionary.DictionaryType
import chimahon.dictionary.scanDictionaryFolders
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.components.SearchHistoryRow
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.TabInfo
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.history.interactor.DeleteSearchHistory
import tachiyomi.domain.history.interactor.GetSearchHistory
import tachiyomi.domain.history.interactor.UpsertSearchHistory
import tachiyomi.domain.history.model.SearchHistory
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

/** One entry in the recursive-lookup history stack (shared by tab and popup). */
private data class TabLookupFrame(
    val query: String,
    val results: List<LookupResult>,
    val styles: List<DictionaryStyle>,
    val mediaDataUris: Map<String, String>,
    val existingExpressions: Set<String>,
    val existingCardIds: Map<String, Long>,
    val entryJsons: List<String>? = null,
    val cardPreparation: DictionaryCardPreparation? = null,
    val planSlot: DictionaryPlanSlot? = null,
)

internal fun cacheAnkiResultNoteId(
    existingCardIds: Map<String, Long>,
    expression: String,
    ankiResult: AnkiResult,
): Map<String, Long> {
    val noteId = when (ankiResult) {
        is AnkiResult.Success -> ankiResult.noteId
        is AnkiResult.CardExists -> ankiResult.noteId
        is AnkiResult.OpenCard -> ankiResult.noteId
        else -> return existingCardIds
    }
    return existingCardIds + (expression to noteId)
}

private var cachedDictionaryPaths: chimahon.DictionaryPaths? = null
private var lastProfileHash: Int? = null
private var lastDictDirModified: Long = 0L

fun getDictionaryPaths(context: android.content.Context, activeProfileOverride: chimahon.anki.AnkiProfile? = null): chimahon.DictionaryPaths {
    val dictionariesDir = File(context.getExternalFilesDir(null), "dictionaries")
    if (!dictionariesDir.exists()) return chimahon.DictionaryPaths()

    val currentModified = dictionariesDir.lastModified()
    if (cachedDictionaryPaths != null && lastDictDirModified == currentModified) {
        val activeProfile = activeProfileOverride ?: run {
            try {
                Injekt.get<DictionaryPreferences>().profileStore.getActiveProfile()
            } catch (_: Exception) {
                null
            }
        }
        if (activeProfile != null && lastProfileHash == activeProfile.hashCode()) {
            return cachedDictionaryPaths!!
        }
    }

    // A dictionary is one folder and may serve several lookup kinds at once, so the kinds it
    // records decide which lists its single path goes into. A folder written before records
    // existed has no record and is read as serving the directory it sits in.
    val folders = scanDictionaryFolders(dictionariesDir)
    val allDictNames = folders.map { it.name }

    if (allDictNames.isEmpty()) return chimahon.DictionaryPaths()

    val folderByName = folders.associateBy { it.name }
    val typesByName = folders.associate { it.name to it.types }

    fun pathsFor(names: List<String>, type: DictionaryType): List<String> = names
        .filter { name -> typesByName[name]?.contains(type) == true }
        .mapNotNull { name -> folderByName[name]?.dir?.absolutePath }

    val prefs = try {
        DictionaryPreferences(Injekt.get())
    } catch (_: Exception) {
        val sortedNames = allDictNames.sorted()
        return chimahon.DictionaryPaths(
            termPaths = pathsFor(sortedNames, DictionaryType.TERM),
            freqPaths = pathsFor(sortedNames, DictionaryType.FREQUENCY),
            pitchPaths = pathsFor(sortedNames, DictionaryType.PITCH),
            kanjiPaths = pathsFor(sortedNames, DictionaryType.KANJI),
        )
    }

    val activeProfile = activeProfileOverride ?: run {
        prefs.profileStore.migrateIfEmpty(
            defaultName = "Default",
            legacyValues = chimahon.anki.AnkiProfileStore.LegacyAnkiValues(
                deck = prefs.legacyAnkiDeck().get(),
                model = prefs.legacyAnkiModel().get(),
                fieldMap = prefs.legacyAnkiFieldMap().get(),
                tags = prefs.legacyAnkiDefaultTags().get(),
                dupCheck = prefs.legacyAnkiDuplicateCheck().get(),
                dupScope = prefs.legacyAnkiDuplicateScope().get(),
                dupAction = prefs.legacyAnkiDuplicateAction().get(),
                cropMode = prefs.legacyAnkiCropMode().get(),
            ),
            allDictNames = allDictNames,
        )
        prefs.profileStore.getActiveProfile()
    }

    val profileOrder = activeProfile.dictionaryOrder.filter { it in allDictNames }
    val newDicts = allDictNames.filter { it !in activeProfile.dictionaryOrder }
    val orderedNames = profileOrder + newDicts

    val enabled = activeProfile.enabledDictionaries
    val finalNames = if (enabled.isEmpty()) orderedNames else orderedNames.filter { it in enabled }

    val result = chimahon.DictionaryPaths(
        termPaths = pathsFor(finalNames, DictionaryType.TERM),
        freqPaths = pathsFor(finalNames, DictionaryType.FREQUENCY),
        pitchPaths = pathsFor(finalNames, DictionaryType.PITCH),
        kanjiPaths = pathsFor(finalNames, DictionaryType.KANJI),
    )
    val currentProfileHash = activeProfile.hashCode()

    cachedDictionaryPaths = result
    lastProfileHash = currentProfileHash
    lastDictDirModified = currentModified
    return result
}

data object DictionaryTab : Tab {

    override val options: TabOptions
        @Composable
        get() {
            return TabOptions(
                index = 4u,
                title = stringResource(MR.strings.label_dictionary),
                icon = rememberVectorPainter(Icons.Outlined.Search),
            )
        }

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val repository = remember { Injekt.get<DictionaryRepository>() }

        var textFieldValue by remember { mutableStateOf(TextFieldValue("")) }
        val query = textFieldValue.text
        var isLoading by remember { mutableStateOf(false) }
        var errorMessage by remember { mutableStateOf<String?>(null) }
        var hasSearched by remember { mutableStateOf(false) }
        var shouldMountResults by remember { mutableStateOf(false) }
        var searchJob by remember { mutableStateOf<Job?>(null) }
        var retainedWebView by remember { mutableStateOf<WebView?>(null) }
        val focusManager = LocalFocusManager.current
        val focusRequester = remember { FocusRequester() }

        val uiPreferences = remember { Injekt.get<UiPreferences>() }
        val searchHistoryEnabled by uiPreferences.searchHistoryEnabled().collectAsState()
        val getSearchHistory: GetSearchHistory = remember { Injekt.get() }
        val upsertSearchHistory: UpsertSearchHistory = remember { Injekt.get() }
        val deleteSearchHistory: DeleteSearchHistory = remember { Injekt.get() }
        val searchHistoryList by produceState<List<SearchHistory>>(initialValue = emptyList()) {
            if (searchHistoryEnabled) {
                getSearchHistory.subscribe(SearchHistory.SCOPE_DICTIONARY).collect { value = it }
            }
        }

        val dictionaryPreferences = remember { Injekt.get<DictionaryPreferences>() }
        val rawProfiles by dictionaryPreferences.rawProfiles().collectAsState()
        val rawActiveProfileId by dictionaryPreferences.rawActiveProfileId().collectAsState()
        val profileStore = dictionaryPreferences.profileStore
        val activeProfile = remember(rawProfiles, rawActiveProfileId) { profileStore.getActiveProfile() }

        val ankiEnabled = activeProfile.ankiEnabled
        val ankiDeck = activeProfile.ankiDeck
        val ankiModel = activeProfile.ankiModel
        val ankiFieldMap = activeProfile.ankiFieldMap
        val ankiDupCheck = activeProfile.ankiDupCheck
        val ankiDupScope = activeProfile.ankiDupScope
        val ankiDupAction = activeProfile.ankiDupAction
        val ankiTags = activeProfile.ankiTags
        val ankiSyncOnCreate = activeProfile.ankiSyncOnCreate

        val showFreqHarmonic by dictionaryPreferences.showFrequencyHarmonic().collectAsState()
        val showFreqAverage by dictionaryPreferences.showFrequencyAverage().collectAsState()
        val showPitchDiagram by dictionaryPreferences.showPitchDiagram().collectAsState()
        val showPitchNumber by dictionaryPreferences.showPitchNumber().collectAsState()
        val showPitchText by dictionaryPreferences.showPitchText().collectAsState()
        val groupTerms by dictionaryPreferences.groupTerms().collectAsState()
        val compactGlossary by dictionaryPreferences.compactGlossary().collectAsState()
        val compactTags by dictionaryPreferences.compactTags().collectAsState()
        val recursiveNavMode by dictionaryPreferences.recursiveLookupMode().collectAsState()
    val eInkMode by dictionaryPreferences.eInkMode().collectAsState()
        val popupFontSizePref by dictionaryPreferences.fontSize().collectAsState()
        val customCss by dictionaryPreferences.customCss().collectAsState()
        val wordAudioEnabled by dictionaryPreferences.wordAudioEnabled().collectAsState()
        val autoKanaConversion by dictionaryPreferences.autoKanaConversion().collectAsState()
        val groupPitches by dictionaryPreferences.groupPitches().collectAsState()
        val paginatedScrolling by dictionaryPreferences.paginatedScrolling().collectAsState()
        val paginatedScrollStepSize by dictionaryPreferences.paginatedScrollStepSize().collectAsState()
        val scrollBehavior by dictionaryPreferences.scrollBehavior().collectAsState()
        val showNavigationButtons by dictionaryPreferences.showNavigationButtons().collectAsState()
        // ── Lookup history stack ──────────────────────────────────────────────
        val lookupStack = remember { mutableStateListOf<TabLookupFrame>() }
        var activeTabIndex by remember { mutableIntStateOf(0) }

        val currentFrame: TabLookupFrame? = lookupStack.getOrNull(activeTabIndex)
        val results: List<LookupResult> = currentFrame?.results ?: emptyList()
        val styles: List<DictionaryStyle> = currentFrame?.styles ?: emptyList()
        val mediaDataUris: Map<String, String> = currentFrame?.mediaDataUris ?: emptyMap()
        val existingExpressions: Set<String> = currentFrame?.existingExpressions ?: emptySet()
        var pendingAnkiExpressions by remember { mutableStateOf(emptySet<String>()) }
        val entryJsons: List<String>? = currentFrame?.entryJsons

        fun buildTabs(): List<TabInfo> = lookupStack.mapIndexed { i, frame ->
            TabInfo(label = frame.query.take(16), active = i == activeTabIndex)
        }

        /** Push a lookup onto the stack; cancels any in-flight search first. */
        fun stackLookup(rawQuery: String, type: String? = null) {
            searchJob?.cancel()
            shouldMountResults = true
            searchJob = scope.launch {
                isLoading = true
                errorMessage = null

                val initialFrame: TabLookupFrame
                val lookupError: String?

                if (type == "kanji") {
                    val paths = getDictionaryPaths(context, activeProfile)
                    if (paths.kanjiPaths.isEmpty()) {
                        errorMessage = "No kanji dictionaries available"
                        isLoading = false
                        return@launch
                    }
                    val jsonStrings = withContext(Dispatchers.IO) {
                        repository.warmUp(paths, activeProfile.id)
                        val kanjiResult = repository.queryKanji(rawQuery)
                        kanjiResult?.entries?.map { e ->
                            buildKanjiEntryJson(kanjiResult.character, e).toString()
                        } ?: emptyList()
                    }

                    initialFrame = TabLookupFrame(
                        query = rawQuery,
                        results = emptyList(),
                        styles = emptyList(),
                        mediaDataUris = emptyMap(),
                        existingExpressions = emptySet(),
                        existingCardIds = emptyMap(),
                        entryJsons = jsonStrings,
                        planSlot = DictionaryPlanSlot(scope),
                    )
                    lookupError = null
                } else {
                    val lookupResult = performLookup(
                        query = rawQuery,
                        context = context,
                        activeProfile = activeProfile,
                        repository = repository,
                    )
                    val cardPrep = if (lookupResult.results.isNotEmpty() && lookupResult.session != 0L) {
                        scope.prepareDictionaryCards(
                            results = lookupResult.results,
                            session = lookupResult.session,
                            groupTerms = groupTerms,
                            dictionaryOrder = activeProfile.dictionaryOrder,
                            profilingId = lookupResult.profilingId,
                            resolveTitle = { name -> getDictionaryTitle(context, name) },
                            resolveSourceTitle = { name -> getDictionarySourceTitle(context, name) },
                        )
                    } else {
                        null
                    }

                    initialFrame = TabLookupFrame(
                        query = rawQuery,
                        results = lookupResult.results,
                        styles = lookupResult.styles,
                        mediaDataUris = lookupResult.mediaDataUris,
                        existingExpressions = emptySet(),
                        existingCardIds = emptyMap(),
                        cardPreparation = cardPrep,
                        planSlot = DictionaryPlanSlot(scope),
                    )
                    lookupError = lookupResult.error
                }

                // Truncate forward history, then push initial results IMMEDIATELY
                while (lookupStack.size > activeTabIndex + 1) {
                    val removed = lookupStack.removeAt(lookupStack.size - 1)
                    removed.cardPreparation?.cancel()
                    removed.planSlot?.cancel()
                }
                lookupStack.add(initialFrame)
                activeTabIndex = lookupStack.size - 1

                errorMessage = lookupError
                hasSearched = true
                isLoading = false

                if (initialFrame.results.isNotEmpty()) {
                    val frameIndex = activeTabIndex
                    val frameQuery = rawQuery
                    val frameResults = initialFrame.results
                    scope.launch(Dispatchers.IO) {
                        val media = repository.loadMediaAsync(frameResults)
                        if (media.isNotEmpty()) {
                            withContext(Dispatchers.Main) {
                                val frame = lookupStack.getOrNull(frameIndex)
                                if (frame?.query == frameQuery && frame.results === frameResults) {
                                    lookupStack[frameIndex] = frame.copy(mediaDataUris = media)
                                }
                            }
                        }
                    }
                }

                // Now run Anki check in background without blocking the UI
                if (ankiEnabled && type != "kanji" && initialFrame.results.isNotEmpty()) {
                    val unique = initialFrame.results.map { it.term.expression }.distinct()
                    scope.launch(Dispatchers.IO) {
                        val existingCardIds = AnkiCardCreator.checkExistingCardIds(
                            context = context,
                            expressions = unique,
                            deckName = ankiDeck,
                            dupScope = ankiDupScope,
                        )
                        withContext(Dispatchers.Main) {
                            // Only update if we are still on the same frame
                            if (activeTabIndex < lookupStack.size && lookupStack[activeTabIndex].query == rawQuery) {
                                lookupStack[activeTabIndex] = lookupStack[activeTabIndex].copy(
                                    existingExpressions = existingCardIds.keys,
                                    existingCardIds = existingCardIds,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Stable identity across recompositions: `stackLookup` reads current state at call
        // time, so taps always see fresh data while remember keys and strong skipping stay calm -
        // without this every keystroke re-render hands a fresh lambda down and recomposes the
        // whole card tree.
        val recursiveLookupRef = rememberUpdatedState(
            { word: String, _: String?, _: Int?, _: Float?, _: Float?, type: String? ->
                stackLookup(word, type)
            },
        )
        val stableRecursiveLookup: (String, String?, Int?, Float?, Float?, String?) -> Unit = remember {
            { word, s, o, x, y, type -> recursiveLookupRef.value(word, s, o, x, y, type) }
        }
        // Same stability treatment: both bodies only touch tab state at call time, so the
        // remembered instances always act on fresh data while downstream skipping stays calm.
        val stableTabSelect: (Int) -> Unit = remember {
            { idx -> if (idx in lookupStack.indices) activeTabIndex = idx }
        }
        val stableBack: () -> Unit = remember {
            { if (activeTabIndex > 0) activeTabIndex-- }
        }

        fun saveDictionaryHistory(targetQuery: String) {
            val trimmed = targetQuery.trim()
            if (trimmed.isNotBlank() && searchHistoryEnabled) {
                scope.launch(Dispatchers.IO) {
                    upsertSearchHistory.await(SearchHistory.SCOPE_DICTIONARY, trimmed)
                }
            }
        }

        // ── Auto-focus effect ──────────────────────────────────────────────────
        LaunchedEffect(Unit) {
            // Wait for tab animation/composition to settle
            delay(300)
            focusRequester.requestFocus()
        }

        LaunchedEffect(query) {
            if (query.isNotBlank()) {
                focusRequester.requestFocus()
            }
        }

        LaunchedEffect(query) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) {
                if (hasSearched) {
                    lookupStack.clear()
                    activeTabIndex = 0
                    hasSearched = false
                }
                return@LaunchedEffect
            }

            if (currentFrame?.query != trimmed) {
                lookupStack.clear()
                activeTabIndex = 0
                stackLookup(trimmed)
            }
        }

        LaunchedEffect(activeProfile) {
            val trimmed = query.trim()
            if (trimmed.isNotEmpty() && hasSearched) {
                lookupStack.clear()
                activeTabIndex = 0
                stackLookup(trimmed)
            }
        }

        // Simple callback for Anki lookup - index maps to results array, glossaryIndex is optional
        val onAnkiLookupImpl: ((Int, Int?, String?, String?, Boolean) -> Unit)? = if (ankiEnabled) {
            { resultIndex, glossaryIndex, selectedDict, popupSelection, forceOpen ->
                val result = results.getOrNull(resultIndex)
                if (result != null) {
                    val frameIndex = activeTabIndex
                    val expression = result.term.expression
                    if (expression !in pendingAnkiExpressions) {
                        pendingAnkiExpressions = pendingAnkiExpressions + expression
                        scope.launch {
                            try {
                                if (forceOpen) {
                                    val cachedNoteId = lookupStack.getOrNull(frameIndex)?.existingCardIds?.get(expression)
                                    val noteIds = AnkiCardCreator.findExistingCardIds(
                                        context = context,
                                        expression = expression,
                                        deckName = ankiDeck,
                                        dupScope = ankiDupScope,
                                    ).ifEmpty { listOfNotNull(cachedNoteId) }
                                    if (noteIds.isEmpty()) return@launch
                                    val noteId = noteIds.first()
                                    val frame = lookupStack.getOrNull(frameIndex)
                                    if (frame?.results?.getOrNull(resultIndex)?.term?.expression == expression) {
                                        lookupStack[frameIndex] = frame.copy(
                                            existingExpressions = frame.existingExpressions + expression,
                                            existingCardIds = frame.existingCardIds + (expression to noteId),
                                        )
                                    }
                                    AnkiDroidBridge(context).guiBrowseNotes(noteIds)
                                    return@launch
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
                                    glossaryIndex = glossaryIndex,
                                    popupSelection = popupSelection,
                                    selectedDict = selectedDict,
                                    styles = styles,
                                    forceOpen = forceOpen,
                                    type = "novel",
                                    syncOnCreate = ankiSyncOnCreate,
                                    profileId = activeProfile.id,
                                    dictionaryOrder = activeProfile.dictionaryOrder,
                                    dictionaryCategories = activeProfile.dictionaryCategoryMap(),
                                )
                                if (ankiResult is AnkiResult.Success || ankiResult is AnkiResult.CardExists || ankiResult is AnkiResult.OpenCard) {
                                    val frame = lookupStack.getOrNull(frameIndex)
                                    if (frame?.results?.getOrNull(resultIndex)?.term?.expression == expression) {
                                        val newExisting = frame.existingExpressions + expression
                                        lookupStack[frameIndex] = frame.copy(
                                            existingExpressions = newExisting,
                                            existingCardIds = cacheAnkiResultNoteId(
                                                frame.existingCardIds,
                                                expression,
                                                ankiResult,
                                            ),
                                        )
                                    }
                                }
                                when (ankiResult) {
                                    is AnkiResult.Success -> context.toast(MR.strings.anki_card_added)
                                    is AnkiResult.CardExists -> context.toast(MR.strings.anki_card_exists)
                                    is AnkiResult.OpenCard -> AnkiDroidBridge(context).guiBrowseNotes(ankiResult.noteIds)
                                    is AnkiResult.PermissionDenied -> context.toast(MR.strings.pref_anki_permission_denied)
                                    is AnkiResult.Error -> context.toast(
                                        context.stringResource(MR.strings.anki_card_error, ankiResult.message),
                                    )
                                    is AnkiResult.NotConfigured -> context.toast(MR.strings.anki_not_configured)
                                }
                            } finally {
                                pendingAnkiExpressions = pendingAnkiExpressions - expression
                            }
                        }
                    }
                }
            }
        } else {
            null
        }
        // Stable identity across recompositions: the impl above reads `results`/`activeTabIndex`
        // at call time, so routing it through a ref keeps taps fresh while the instance handed
        // downstream never changes - a fresh lambda here would recompose the whole card tree on
        // every keystroke re-render.
        val onAnkiLookupRef = rememberUpdatedState(onAnkiLookupImpl)
        val onAnkiLookup: ((Int, Int?, String?, String?, Boolean) -> Unit)? = remember(ankiEnabled) {
            if (ankiEnabled) {
                { a, b, c, d, e -> onAnkiLookupRef.value?.invoke(a, b, c, d, e) }
            } else {
                null
            }
        }

        LaunchedEffect(Unit) {
            (context as? MainActivity)?.ready = true
        }

        LaunchedEffect(activeProfile) {
            // Warm up the shared native session in the background
            launch(Dispatchers.IO) {
                val paths = getDictionaryPaths(context, activeProfile)
                repository.warmUp(paths, activeProfile.id)
            }
        }

        DisposableEffect(Unit) {
            onDispose {
                searchJob?.cancel()
                lookupStack.forEach {
                    it.cardPreparation?.cancel()
                    it.planSlot?.cancel()
                }
                retainedWebView?.runCatching {
                    stopLoading()
                    destroy()
                }
                retainedWebView = null
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(all = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Search bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = textFieldValue,
                    onValueChange = { newValue ->
                        if (autoKanaConversion && newValue.composition == null && activeProfile.languageCode == "ja" && newValue.text.any { it in 'a'..'z' || it in 'A'..'Z' }) {
                            val (convertedText, newCursor) = KanaConverter.toKanaIME(
                                newValue.text,
                                newValue.selection.start,
                            )
                            if (convertedText != newValue.text) {
                                textFieldValue = newValue.copy(
                                    text = convertedText,
                                    selection = TextRange(newCursor),
                                )
                            } else {
                                textFieldValue = newValue
                            }
                        } else {
                            textFieldValue = newValue
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                    label = { Text(stringResource(MR.strings.action_search)) },
                    placeholder = { Text(stringResource(MR.strings.action_search_hint)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                        )
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = {
                                textFieldValue = TextFieldValue("")
                            }) {
                                Icon(
                                    imageVector = Icons.Outlined.Clear,
                                    contentDescription = stringResource(MR.strings.action_reset),
                                )
                            }
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            val trimmed = query.trim()
                            if (trimmed.isNotEmpty()) {
                                saveDictionaryHistory(trimmed)
                                lookupStack.clear()
                                activeTabIndex = 0
                                stackLookup(trimmed)
                                focusManager.clearFocus()
                            }
                        },
                    ),
                )

                IconButton(
                    onClick = {
                        val trimmedQuery = query.trim()
                        if (trimmedQuery.isEmpty()) {
                            lookupStack.clear()
                            activeTabIndex = 0
                            errorMessage = null
                            hasSearched = true
                        } else {
                            saveDictionaryHistory(trimmedQuery)
                            lookupStack.clear()
                            activeTabIndex = 0
                            stackLookup(trimmedQuery)
                        }
                        focusManager.clearFocus()
                    },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = stringResource(MR.strings.action_search),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }

                IconButton(
                    onClick = { navigator.push(CameraOcrScreen()) },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PhotoCamera,
                        contentDescription = stringResource(KMR.strings.action_scan_from_camera),
                    )
                }
            }

            // Profile quick-switch
            val profiles = remember(rawProfiles) { profileStore.getProfiles() }
            if (profiles.size > 1) {
                var profileExpanded by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Profile: ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = activeProfile.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { profileExpanded = true },
                    )
                    androidx.compose.material3.DropdownMenu(
                        expanded = profileExpanded,
                        onDismissRequest = { profileExpanded = false },
                    ) {
                        profiles.forEach { profile ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = {
                                    Text(
                                        text = profile.name,
                                        fontWeight = if (profile.id == activeProfile.id) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal,
                                    )
                                },
                                onClick = {
                                    if (profile.id != activeProfile.id) {
                                        profileStore.setActiveProfile(profile.id)
                                    }
                                    profileExpanded = false
                                },
                            )
                        }
                    }
                }
            }

            // Search history chips
            if (searchHistoryEnabled && searchHistoryList.isNotEmpty()) {
                SearchHistoryRow(
                    historyList = searchHistoryList,
                    onSelectQuery = { selectedQuery ->
                        saveDictionaryHistory(selectedQuery)
                        textFieldValue = TextFieldValue(
                            text = selectedQuery,
                            selection = TextRange(selectedQuery.length),
                        )
                        lookupStack.clear()
                        activeTabIndex = 0
                        stackLookup(selectedQuery)
                        focusManager.clearFocus()
                    },
                    onDeleteQuery = { queryToDelete ->
                        if (searchHistoryEnabled) {
                            scope.launch {
                                deleteSearchHistory.await(SearchHistory.SCOPE_DICTIONARY, queryToDelete)
                            }
                        }
                    },
                    onClearAll = {
                        if (searchHistoryEnabled) {
                            scope.launch {
                                deleteSearchHistory.clearScope(SearchHistory.SCOPE_DICTIONARY)
                            }
                        }
                    },
                )
            }

            // Status / body
            when {
                isLoading -> Text(text = "Searching...")
                errorMessage != null -> Text(errorMessage.orEmpty())
                results.isEmpty() && hasSearched && entryJsons == null -> Text(stringResource(MR.strings.no_results_found))
            }

            if (shouldMountResults) {
                val renderer by dictionaryPreferences.renderer().collectAsState()
                if (renderer == DictionaryPreferences.RENDERER_COMPOSE) {
                    DictionaryEntryCompose(
                        results = results,
                        styles = styles,
                        mediaDataUris = mediaDataUris,
                        placeholder = if (hasSearched) {
                            stringResource(MR.strings.no_results_found)
                        } else {
                            stringResource(MR.strings.dictionary_search_placeholder)
                        },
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
                        recursiveNavMode = recursiveNavMode,
                        tabs = buildTabs().map { GlossTab(it.label, it.active) },
                        wordAudioEnabled = wordAudioEnabled,
                        groupPitches = groupPitches,
                        compactGlossary = compactGlossary,
                        compactTags = compactTags,
                        paginatedScrolling = paginatedScrolling,
                        paginatedScrollStep = paginatedScrollStepSize,
                        scrollBehavior = scrollBehavior,
                        showNavigationButtons = showNavigationButtons,
                        cardPreparation = currentFrame?.cardPreparation,
                        planSlot = currentFrame?.planSlot,
                        onAnkiLookup = onAnkiLookup,
                        onRecursiveLookup = stableRecursiveLookup,
                        onTabSelect = stableTabSelect,
                        onBack = stableBack,
                        isLoading = isLoading,
                        resultsAreOrdered = true,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                } else {
                    DictionaryEntryWebView(
                        results = results,
                        styles = styles,
                        mediaDataUris = mediaDataUris,
                        placeholder = if (hasSearched) {
                            stringResource(MR.strings.no_results_found)
                        } else {
                            stringResource(MR.strings.dictionary_search_placeholder)
                        },
                        showFrequencyHarmonic = showFreqHarmonic,
                        showFrequencyAverage = showFreqAverage,
                        groupTerms = groupTerms,
                        showPitchDiagram = showPitchDiagram,
                        showPitchNumber = showPitchNumber,
                        showPitchText = showPitchText,
                        activeProfile = activeProfile,
                        existingExpressions = existingExpressions,
                        tabs = buildTabs(),
                        recursiveNavMode = recursiveNavMode,
                        fontSize = popupFontSizePref,
                        customCss = customCss,
                        wordAudioEnabled = wordAudioEnabled,
                        entryJsons = entryJsons,
                        webViewProvider = { context ->
                            retainedWebView ?: WebView(context).also { retainedWebView = it }
                        },
                        onAnkiLookup = onAnkiLookup,
                        onRecursiveLookup = stableRecursiveLookup,
                        onTabSelect = stableTabSelect,
                        onBack = stableBack,
                        groupPitches = groupPitches,
                        forceDefaultTheme = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {}
            }
        }
    }

    // -------------------------------------------------------------------------

    private suspend fun performLookup(
        query: String,
        context: android.content.Context,
        activeProfile: chimahon.anki.AnkiProfile,
        repository: DictionaryRepository,
    ): DictionaryRepository.LookupResult2 {
        return withContext(Dispatchers.IO) {
            val externalFilesDir = context.getExternalFilesDir(null)
            if (externalFilesDir == null) {
                return@withContext DictionaryRepository.LookupResult2(
                    results = emptyList(),
                    styles = emptyList(),
                    mediaDataUris = emptyMap(),
                    error = "Unable to access app storage.",
                )
            }

            val dictionaryPaths = getDictionaryPaths(context, activeProfile)

            if (dictionaryPaths.termPaths.isEmpty() && dictionaryPaths.freqPaths.isEmpty() && dictionaryPaths.pitchPaths.isEmpty()) {
                return@withContext DictionaryRepository.LookupResult2(
                    results = emptyList(),
                    styles = emptyList(),
                    mediaDataUris = emptyMap(),
                    error = "No imported dictionaries found. Import one in Settings > Dictionary.",
                )
            }

            val lookupResult = try {
                repository.lookupWithSearchResolution(
                    query = query,
                    paths = dictionaryPaths,
                    activeProfile = activeProfile,
                    maxResults = 50,
                )
            } catch (e: Throwable) {
                DictionaryRepository.LookupResult2(
                    results = emptyList(),
                    styles = emptyList(),
                    mediaDataUris = emptyMap(),
                    error = e.message ?: "Dictionary lookup failed",
                )
            }
            lookupResult.copy(
                results = orderLookupResultsForDisplay(lookupResult.results, activeProfile, context),
            )
        }
    }
}
