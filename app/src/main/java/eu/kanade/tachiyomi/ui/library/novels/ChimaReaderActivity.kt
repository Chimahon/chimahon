package eu.kanade.tachiyomi.ui.library.novels

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import java.io.File
import android.os.SystemClock
import android.util.Log
import chimahon.novel.data.BookStorage
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import chimahon.DictionaryRepository
import chimahon.ocr.OcrLanguage
import chimahon.ocr.OcrResult
import chimahon.novel.ui.reader.NovelReaderActivity
import chimahon.novel.ui.reader.NovelTurnDirection
import chimahon.novel.ui.reader.ReaderViewModel
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.data.connections.discord.DiscordRPCService
import eu.kanade.tachiyomi.data.connections.discord.NovelData
import eu.kanade.tachiyomi.data.ocr.recognizePage
import eu.kanade.tachiyomi.ui.base.delegate.SecureActivityDelegate
import eu.kanade.tachiyomi.ui.controller.ControllerAction
import eu.kanade.tachiyomi.ui.controller.ControllerInput
import eu.kanade.tachiyomi.ui.controller.ControllerPreferences
import eu.kanade.tachiyomi.ui.controller.Direction
import eu.kanade.tachiyomi.ui.controller.LookupCursor
import eu.kanade.tachiyomi.ui.controller.LookupCursorOverlay
import eu.kanade.tachiyomi.ui.controller.PopupControls
import eu.kanade.tachiyomi.ui.controller.Situation
import eu.kanade.tachiyomi.ui.controller.isDpad
import eu.kanade.tachiyomi.ui.controller.performNavigation
import eu.kanade.tachiyomi.ui.controller.performOrIgnore
import eu.kanade.tachiyomi.ui.controller.wordFinder
import eu.kanade.tachiyomi.ui.dictionary.DictionaryNativeWarmup
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryPaths
import eu.kanade.tachiyomi.ui.reader.viewer.OcrLookupPopup
import eu.kanade.tachiyomi.ui.security.UnlockActivity
import eu.kanade.tachiyomi.util.system.AuthenticatorUtil.isAuthenticationSupported
import eu.kanade.tachiyomi.util.view.setSecureScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.UrlUtils
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy

/**
 * App-side subclass of [NovelReaderActivity] that wires text-selection events
 * from the EPUB reader WebView into the [OcrLookupPopup] â€” no screenshot needed,
 * no OCR bitmap involved: just a plain text selection â†’ dictionary lookup.
 *
 * [NovelReaderActivity.activityClass] is pointed at this class from [AppModule]
 * so that `NovelReaderActivity.launch()` calls automatically land here.
 */
class ChimaReaderActivity : NovelReaderActivity() {

    private val readerPreferences: eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences by uy.kohesive.injekt.injectLazy()
    private val basePreferences: BasePreferences by injectLazy()
    private val securityPreferences: SecurityPreferences by injectLazy()
    private var popupControls: PopupControls? = null
    private val novelReaderSettings by lazy { chimahon.novel.data.NovelReaderSettings(this, getSettingsNamespace()) }

    private var cachedActiveProfile: chimahon.anki.AnkiProfile? = null
    private var cachedTermPaths: chimahon.DictionaryPaths? = null
    private var cachedTermPathsRevision: Long = 0L
    private var cachedNovelRow: tachiyomi.domain.novel.model.Novel? = null
    private val connectionsPreferences: ConnectionsPreferences by injectLazy()
    private var discordRpcJob: Job? = null
    private var discordRpcSession = 0L
    private var discordRpcStart = 0L

    private fun getOrRefreshLookupPaths(): Pair<chimahon.anki.AnkiProfile, chimahon.DictionaryPaths> {
        val prefs = Injekt.get<DictionaryPreferences>()
        val novelId = bookMetadata?.id ?: ""
        val novelSourceId = bookMetadata?.novelSourceId ?: 0L
        val novelLang = bookMetadata?.lang?.takeIf { it.isNotBlank() }
            ?: sourceLangOf(novelSourceId)
        val profile = cachedActiveProfile ?: prefs.profileResolver.resolve(
            novelId = novelId,
            sourceId = novelSourceId,
            sourceLang = novelLang,
        ).also { cachedActiveProfile = it }
        val dirRevision = java.io.File(getExternalFilesDir(null), "dictionaries").lastModified()
        val paths = cachedTermPaths?.takeIf { cachedTermPathsRevision == dirRevision }
            ?: getDictionaryPaths(this, profile).also {
                cachedTermPaths = it
                cachedTermPathsRevision = dirRevision
            }
        return profile to paths
    }

    /** Source lang fallback so empty-lang books still hit language match. */
    private fun sourceLangOf(sourceId: Long): String {
        if (sourceId == 0L) return ""
        return runCatching {
            Injekt.get<chimahon.novel.manager.NovelSourceManager>().getOrStub(sourceId).lang
        }.getOrNull().orEmpty()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = Injekt.get<DictionaryPreferences>()
        val path = intent.getStringExtra("extra_book_dir")
        if (!path.isNullOrEmpty()) {
            val root = java.io.File(path)
            if (root.exists() && root.isDirectory) {
                // Profile keys stay folder-based so existing overrides keep working.
                val novelId = intent.getLongExtra("extra_novel_id", -1L).takeIf { it >= 0L }
                val row = runBlocking(Dispatchers.IO) {
                    runCatching {
                        val repos = Injekt.get<tachiyomi.domain.novel.repository.NovelRepository>()
                        if (novelId != null) {
                            runCatching { repos.getNovelById(novelId) }.getOrNull()
                        } else {
                            runCatching { repos.getNovelByLocalFolder(root.name) }.getOrNull()
                        }
                    }.getOrNull()
                }
                if (row != null) {
                    cachedNovelRow = row
                    // Novel override > source default > book lang, else
                    // source lang > global. Keys stay folder-based so
                    // existing overrides keep working.
                    val profile = prefs.profileResolver.resolve(
                        novelId = row.localFolder ?: row.id.toString(),
                        sourceId = row.source,
                        sourceLang = row.lang?.takeIf { it.isNotBlank() }
                            ?: sourceLangOf(row.source),
                    )
                    cachedActiveProfile = profile
                    val paths = getDictionaryPaths(this, profile)
                    cachedTermPaths = paths
                    cachedTermPathsRevision = paths.revision
                }
            }
        }

        super.onCreate(savedInstanceState)

        // Enforce FLAG_SECURE in the novel reader matching SecureActivityDelegateImpl.
        combine(
            securityPreferences.secureScreen().changes(),
            basePreferences.incognitoMode().changes(),
        ) { secureScreen, incognitoMode ->
            secureScreen == SecurityPreferences.SecureScreenMode.ALWAYS ||
                (secureScreen == SecurityPreferences.SecureScreenMode.INCOGNITO && incognitoMode)
        }
            .onEach(window::setSecureScreen)
            .launchIn(lifecycleScope)

        val activeProfile = cachedActiveProfile ?: getOrRefreshLookupPaths().first
        val warmPaths = cachedTermPaths ?: getDictionaryPaths(this, activeProfile)
        cachedActiveProfile = activeProfile
        cachedTermPaths = warmPaths
        cachedTermPathsRevision = warmPaths.revision
        DictionaryNativeWarmup.warm(this)

        lifecycleScope.launch(Dispatchers.Default) {
            Injekt.get<DictionaryRepository>().warmUp(warmPaths, activeProfile.id)
        }

        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                novelReaderSettings.verticalWriting.collect {
                    isVerticalWriting = it
                }
            }
        }

        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                prefs.rawActiveProfileId().changes().collect {
                    cachedActiveProfile = null
                    cachedTermPaths = null
                }
            }
        }

        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                prefs.rawProfiles().changes().collect {
                    cachedActiveProfile = null
                    cachedTermPaths = null
                }
            }
        }
    }

    override fun getSettingsNamespace(): String? {
        val profile = cachedActiveProfile ?: getOrRefreshLookupPaths().first
        return profile.id.takeIf { it.isNotEmpty() }
    }

    override fun shouldSnapLookupToWordStart(): Boolean {
        val profile = cachedActiveProfile ?: getOrRefreshLookupPaths().first
        return chimahon.ocr.shouldScanWholeWord(profile.scanResolution, profile.languageCode)
    }

    override fun getSelectionRectsCallback(): ((String) -> Unit) = { json ->
        runOnUiThread {
            pendingLookupRects.clear()
            var minX = Double.MAX_VALUE
            var minY = Double.MAX_VALUE
            var maxR = Double.MIN_VALUE
            var maxB = Double.MIN_VALUE
            try {
                val arr = JSONArray(json)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val x = obj.getDouble("x")
                    val y = obj.getDouble("y")
                    val w = obj.getDouble("width")
                    val h = obj.getDouble("height")
                    pendingLookupRects.add(SelectionRect(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat()))
                    val r = x + w
                    val b = y + h
                    if (x < minX) minX = x
                    if (y < minY) minY = y
                    if (r > maxR) maxR = r
                    if (b > maxB) maxB = b
                }
                if (arr.length() > 0) {
                    lookupState = lookupState?.copy(
                        anchorX = minX.toFloat(),
                        anchorY = minY.toFloat(),
                        anchorWidth = (maxR - minX).toFloat(),
                        anchorHeight = (maxB - minY).toFloat(),
                    )
                }
            } catch (_: Exception) {}

            val elapsed = SystemClock.elapsedRealtime() - lookupStartTime
            if (elapsed > 0) {
                Log.i("DictionaryLookup", "rects_ms=$elapsed rects=${pendingLookupRects.size}")
            }

            if (pendingShowByRects) {
                pendingShowByRects = false
                cancelActiveLookup()
                popupVisible = true
                isPopupActive = true
            }
        }
    }

    private val controllerPreferences: ControllerPreferences by injectLazy()

    internal val cursor by lazy {
        LookupCursor(
            preferences = controllerPreferences,
            scope = lifecycleScope,
            wordFinder = { wordFinder(getOrRefreshLookupPaths().first) },
            charsPerHour = { readerViewModel?.statisticsTracker?.state?.allTime?.lastReadingSpeed ?: 0 },
            target = { readerViewModel?.bridge?.cursorTarget },
        )
    }

    internal val controller by lazy {
        ControllerInput(
            preferences = controllerPreferences,
            inMenu = { inMenu },
            situation = {
                when {
                    popupVisible -> popupControls?.situation ?: Situation.DICTIONARY_POPUP
                    cursor.visible && !inMenu -> Situation.LOOKUP_CURSOR
                    else -> Situation.READER_PLAYER
                }
            },
            perform = { action, direction, _ -> performControllerAction(action, direction) },
        )
    }

    /** Something covers the text, so that only page turns and navigation make sense. */
    private val inMenu
        get() = showHud || readerViewModel?.chapterTransition != null || readerViewModel?.tappedImageUri != null

    private fun performControllerAction(action: ControllerAction, direction: Direction?): Boolean {
        val viewModel = readerViewModel ?: return performNavigation(action)
        if (popupVisible && popupControls.performOrIgnore(action, direction)) {
            if (!popupVisible) cursor.cancelLookup()
            return true
        }
        if (!inMenu && cursor.perform(action, direction)) return true
        if (viewModel.tappedImageUri != null) {
            // The page behind the picture stays as it is.
            performNavigation(action)
            return true
        }
        when (action) {
            ControllerAction.READER_MENU_TOGGLE -> toggleHud()
            ControllerAction.NAV_BACK -> if (showHud) toggleHud() else return performNavigation(action)
            ControllerAction.CURSOR_SHOW -> {
                val transition = viewModel.chapterTransition ?: return false
                turnPage(viewModel, transition.direction == NovelTurnDirection.NEXT)
            }
            ControllerAction.CURSOR_SHOW_OR_PAGE_TURN -> {
                if (showHud) return false
                turnPage(viewModel, direction?.isForward(rightToLeft = viewModel.verticalWriting) == true)
            }
            ControllerAction.PAGE_PREV -> turnPage(viewModel, forward = false)
            ControllerAction.PAGE_NEXT -> turnPage(viewModel, forward = true)
            ControllerAction.CHAPTER_PREV -> viewModel.onChapterEdge(NovelTurnDirection.PREV)
            ControllerAction.CHAPTER_NEXT -> viewModel.onChapterEdge(NovelTurnDirection.NEXT)
            else -> return performNavigation(action)
        }
        return true
    }

    /** On the screen between two chapters, going on the same way confirms and going back dismisses. */
    private fun turnPage(viewModel: ReaderViewModel, forward: Boolean) {
        cursor.onPassingPage(forward)
        val transition = viewModel.chapterTransition
        when {
            transition == null -> viewModel.bridge.paginate(forward)
            transition.isLoading -> Unit
            forward != (transition.direction == NovelTurnDirection.NEXT) -> viewModel.dismissTransition()
            transition.error != null -> viewModel.retryTransitionLoad()
            else -> viewModel.confirmTransition()
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        // Moves between the buttons of the menu, where the reader would turn pages.
        val forMenu = showHud && controllerPreferences.enabled().get() && event.isDpad
        if ((popupVisible || !forMenu) && controller.dispatch(event)) return true
        if (forMenu) return window.superDispatchKeyEvent(event)
        if (isPopupActive && event.action == android.view.KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_VOLUME_UP -> {
                    popupControls?.perform(ControllerAction.ENTRY_PREV, null)
                    return true
                }
                android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    popupControls?.perform(ControllerAction.ENTRY_NEXT, null)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun handleVolumeKey(forward: Boolean): Boolean {
        if (!readerPreferences.readWithVolumeKeys().get()) {
            return false
        }
        
        val inverted = readerPreferences.readWithVolumeKeysInverted().get()
        val finalForward = if (inverted) !forward else forward
        return super.handleVolumeKey(finalForward)
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (isPopupActive) return super.onKeyDown(keyCode, event)
        if (!readerPreferences.readWithVolumeKeys().get()) return super.onKeyDown(keyCode, event)
        
        when (keyCode) {
            android.view.KeyEvent.KEYCODE_VOLUME_UP -> return true
            android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (isPopupActive) return super.onKeyUp(keyCode, event)
        if (!readerPreferences.readWithVolumeKeys().get()) return super.onKeyUp(keyCode, event)

        return super.onKeyUp(keyCode, event)
    }

    @Composable
    override fun AdditionalAppearanceSettings() {
        val volumeKeys by remember { readerPreferences.readWithVolumeKeys().changes() }.collectAsState(readerPreferences.readWithVolumeKeys().get())
        val volumeKeysInverted by remember { readerPreferences.readWithVolumeKeysInverted().changes() }.collectAsState(readerPreferences.readWithVolumeKeysInverted().get())

        Column {
            tachiyomi.presentation.core.components.HeadingItem(tachiyomi.i18n.kmk.KMR.strings.novel_navigation)
            tachiyomi.presentation.core.components.CheckboxItem(
                label = tachiyomi.presentation.core.i18n.stringResource(tachiyomi.i18n.kmk.KMR.strings.novel_use_volume_keys),
                checked = volumeKeys,
                onClick = { readerPreferences.readWithVolumeKeys().set(!volumeKeys) },
            )
            if (volumeKeys) {
                tachiyomi.presentation.core.components.CheckboxItem(
                    label = tachiyomi.presentation.core.i18n.stringResource(tachiyomi.i18n.kmk.KMR.strings.novel_invert_volume_keys),
                    checked = volumeKeysInverted,
                    onClick = { readerPreferences.readWithVolumeKeysInverted().set(!volumeKeysInverted) },
                )
            }
        }
    }

    /**
     * Backing state for the lookup popup. Using Activity-level `mutableStateOf`
     * (not inside a composable) means it survives re-compositions correctly and
     * can be set from the non-Composable [onLookupRequested] override.
     */
    private var lookupState by mutableStateOf<LookupState?>(null)
    private var popupVisible by mutableStateOf(false)
    private var isVerticalWriting = true

    /** Selection rects received from JS for Compose highlight overlay. */
    private data class SelectionRect(val x: Float, val y: Float, val width: Float, val height: Float)
    private val selectionRects = mutableStateListOf<SelectionRect>()

    /** Pending rects â€” applied to [selectionRects] only when popup content is ready. */
    private val pendingLookupRects = mutableStateListOf<SelectionRect>()

    private data class LookupState(
        val word: String,
        val sentence: String,
        val anchorX: Float,
        val anchorY: Float,
        val anchorWidth: Float,
        val anchorHeight: Float,
        val isVertical: Boolean,
        val activeProfile: chimahon.anki.AnkiProfile,
        val screenshot: Bitmap? = null,
        val sentenceOffset: Int = 0,
    )

    private var lookupDeferred: kotlinx.coroutines.Deferred<chimahon.DictionaryRepository.LookupResult2>? = null
    private var pendingShowByRects = false
    private var lookupStartTime: Long = 0L

    /** Called by [NovelReaderActivity] whenever the user selects text in the WebView. */
    override fun onLookupRequested(word: String, sentence: String, x: Float, y: Float, w: Float, h: Float) {
        startLookup(word, sentence, x, y, w, h, isVerticalWriting, screenshot = null, resolveAnchorFromWebView = true)
    }

    override suspend fun recognizeImage(bitmap: Bitmap, language: OcrLanguage): List<OcrResult> {
        val profileLanguage = getOrRefreshLookupPaths().first.languageCode
        val resolvedLanguage = OcrLanguage.entries.firstOrNull {
            it.bcp47.equals(profileLanguage, ignoreCase = true) ||
                profileLanguage.startsWith("${it.bcp47}-", ignoreCase = true)
        } ?: language
        return recognizePage(bitmap, resolvedLanguage)
    }

    override fun onImageOcrLookupRequested(
        word: String,
        sentence: String,
        sentenceOffset: Int,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        vertical: Boolean,
        bitmap: Bitmap,
    ) {
        startLookup(
            word, sentence, x, y, w, h, vertical,
            screenshot = bitmap,
            resolveAnchorFromWebView = false,
            sentenceOffset = sentenceOffset,
        )
    }

    private fun startLookup(
        word: String,
        sentence: String,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        vertical: Boolean,
        screenshot: Bitmap?,
        resolveAnchorFromWebView: Boolean,
        sentenceOffset: Int = sentence.indexOf(word).coerceAtLeast(0),
    ) {
        val (profile, termPaths) = getOrRefreshLookupPaths()
        cancelActiveLookup()
        pendingShowByRects = false
        selectionRects.clear()
        lookupStartTime = SystemClock.elapsedRealtime()
        pendingLookupRects.clear()
        lookupDeferred = lifecycleScope.async(Dispatchers.Default) {
            // Same canonical lookup the popup performs. The repository retains the latest successful
            // result for the immediately following identical request, so this anchor prefetch and
            // the popup do not repeat the native query. The query is untrimmed to match the popup.
            Injekt.get<DictionaryRepository>().lookupWithSearchResolution(word, termPaths, profile)
        }
        // Set preliminary state with tap coordinates; refined to exact
        // character position when rects arrive from JS (match path).
        lookupState = LookupState(word, sentence, x, y, w, h, vertical, profile, screenshot, sentenceOffset)

        lifecycleScope.launch(Dispatchers.Default) {
            val result = try { lookupDeferred?.await() } catch (_: Exception) { null }
            val firstResult = result?.results?.firstOrNull()
            val firstMatched = firstResult?.matched
            if (firstMatched != null) {
                // Manga parity: the popup frame gets only the matched word, so
                // its tab/close-chrome show that word instead of the phrase.
                withContext(Dispatchers.Main) {
                    lookupState = lookupState?.copy(word = firstMatched)
                }
            }
            if (firstMatched != null && resolveAnchorFromWebView) {
                val matchOffset = word.indexOf(firstMatched).coerceAtLeast(0)
                val charCount = firstMatched.codePointCount(0, firstMatched.length)
                withContext(Dispatchers.Main) {
                    pendingShowByRects = true
                    readerViewModel?.bridge?.send(chimahon.novel.ui.reader.ReaderCommand.GetSelectionRects(charCount, matchOffset))
                }
            } else {
                withContext(Dispatchers.Main) {
                    if (resolveAnchorFromWebView && popupVisible && cursor.visible) {
                        // The cursor is only passing over this text.
                        pendingShowByRects = false
                    } else if (resolveAnchorFromWebView) {
                        // No match: no popup, no highlight.
                        lookupState = null
                        popupVisible = false
                        isPopupActive = false
                        pendingShowByRects = false
                        selectionRects.clear()
                        pendingLookupRects.clear()
                        readerViewModel?.bridge?.send(
                            chimahon.novel.ui.reader.ReaderCommand.ClearSelection,
                        )
                    } else {
                        lookupState = lookupState?.copy(anchorX = x, anchorY = y, anchorWidth = w, anchorHeight = h)
                        popupVisible = true
                        isPopupActive = true
                    }
                }
            }
        }
    }

    /** Legacy bridge hook; current reader JS sends the sentence with onLookupRequested. */
    override fun onSentenceReady(sentence: String) {
        val current = lookupState ?: return
        if (current.sentence.isBlank() && sentence.isNotBlank()) {
            lookupState = current.copy(sentence = sentence)
        }
    }

    override fun onDismissPopupRequested() {
        super.onDismissPopupRequested()
        popupVisible = false
        selectionRects.clear()
        pendingLookupRects.clear()
        cancelActiveLookup()
        isPopupActive = false
    }

    private fun cancelActiveLookup() {
        lookupDeferred?.cancel()
        lookupDeferred = null
    }

    /** Apply pending rects to highlight only when popup content is ready. */
    private fun onPopupContentReady(ready: Boolean) {
        if (ready && pendingLookupRects.isNotEmpty()) {
            val elapsed = SystemClock.elapsedRealtime() - lookupStartTime
            Log.i("DictionaryLookup", "pipeline_ms=$elapsed")
            selectionRects.clear()
            selectionRects.addAll(pendingLookupRects)
            pendingLookupRects.clear()
        }
    }

    /**
     * Injected into the parent's `setContent {}` via the [PopupOverlay] hook.
     * Renders the lookup popup over the reader content when text is selected.
     * No screenshot / crop â€” those are OCR-only features.
     */
    @Composable
    override fun PopupOverlay() {
        val repo = remember { Injekt.get<DictionaryRepository>() }

        BackHandler(enabled = popupVisible) {
            popupVisible = false
            selectionRects.clear()
            pendingLookupRects.clear()
            cancelActiveLookup()
            isPopupActive = false
        }

        val mediaInfo = readerViewModel?.let { vm ->
            chimahon.MediaInfo(
                mangaTitle = vm.document.title ?: "",
                chapterName = vm.getCurrentChapterTitle() ?: ""
            )
        }
        eu.kanade.presentation.theme.TachiyomiTheme {
            LookupCursorOverlay(cursor, controllerPreferences, reading = !inMenu && !popupVisible)
            val state = lookupState
            if (state != null || popupVisible) {
                val popupState = state ?: LookupState("", "", 0f, 0f, 0f, 0f, isVerticalWriting, chimahon.anki.AnkiProfile.EMPTY)

                OcrLookupPopup(
                    visible = popupVisible,
                    lookupString = if (popupVisible) popupState.word else "",
                    fullText = popupState.sentence,
                    charOffset = popupState.sentenceOffset,
                    onDismiss = {
                        popupVisible = false
                        selectionRects.clear()
                        pendingLookupRects.clear()
                        cancelActiveLookup()
                        isPopupActive = false
                    },
                    repository = repo,
                    anchorX = popupState.anchorX,
                    anchorY = popupState.anchorY,
                    anchorWidth = popupState.anchorWidth,
                    anchorHeight = popupState.anchorHeight,
                    isVertical = popupState.isVertical,
                    activeProfile = if (popupVisible) getOrRefreshLookupPaths().first else popupState.activeProfile,
                    type = "novel",
                    mediaInfo = mediaInfo,
                    onRequestScreenshot = if (popupState.screenshot != null) {
                        { popupState.screenshot }
                    } else {
                        null
                    },
                    onRequestCover = {
                        withContext(Dispatchers.IO) {
                            resolveNovelCoverBytes()
                        }
                    },
                    onCropTriggered = null,
                    usePopup = false,
                    // Novel reader: rects already sent by onLookupRequested; no OCR block to refine
                    onTermMatched = null,
                    onContentReadyChange = ::onPopupContentReady,
                    // The novel SSIV owns outside-tap routing so another OCR word can be
                    // selected while this popup is already visible.
                    dismissOnOutsideTap = false,
                    onControlsReady = { popupControls = it },
                    modifier = Modifier,
                    titleId = bookMetadata?.id,
                )
            }
        }
    }

    override fun onReaderViewModelReady(viewModel: ReaderViewModel) {
        viewModel.bridge.onTextChanged = cursor::onTextChanged
        viewModel.bridge.onTextScrolled = cursor::onScrolled
        discordRpcJob?.cancel()
        discordRpcStart = System.currentTimeMillis()
        discordRpcSession = DiscordRPCService.beginNovelSession()
        discordRpcJob = lifecycleScope.launch {
            snapshotFlow { viewModel.index to viewModel.bridge.chapterTitle }
                .distinctUntilChanged()
                .collect { updateNovelDiscordRPC(viewModel) }
        }
    }

    override fun onResume() {
        super.onResume()
        enforceAppLock()
        readerViewModel?.let { viewModel ->
            lifecycleScope.launch { updateNovelDiscordRPC(viewModel) }
        }
    }

    private suspend fun updateNovelDiscordRPC(viewModel: ReaderViewModel) {
        if (!connectionsPreferences.enableDiscordRPC().get()) return
        val book = bookMetadata ?: return

        try {
            val incognito = Injekt.get<GetIncognitoState>().await(book.novelSourceId)
            val title = book.title?.takeIf { it.isNotBlank() }
                ?: viewModel.document.title?.takeIf { it.isNotBlank() }
                ?: book.folder?.takeIf { it.isNotBlank() }
                ?: "Novel"
            val chapterTitle = viewModel.getCurrentChapterTitle()
                ?.takeIf { it.isNotBlank() }
                ?.take(120)
            val chapterLabel = if (connectionsPreferences.useChapterTitles().get() && chapterTitle != null) {
                chapterTitle
            } else {
                stringResource(MR.strings.notification_chapters_single, "${viewModel.index + 1}")
            }

            DiscordRPCService.setNovelActivity(
                context = applicationContext,
                novelData = NovelData(
                    incognitoMode = incognito,
                    novelTitle = title.take(120),
                    chapterLabel = chapterLabel,
                    thumbnailUrl = book.cover?.takeIf { UrlUtils.isOnlineUrl(it) },
                    startTimestamp = discordRpcStart.takeIf { it > 0L } ?: System.currentTimeMillis(),
                ),
                session = discordRpcSession,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ChimaReaderActivity", "Discord RPC update failed", e)
        }
    }

    private fun enforceAppLock() {
        if (!securityPreferences.useAuthenticator().get()) return
        if (isAuthenticationSupported()) {
            if (!SecureActivityDelegate.requireUnlock) return
            startActivity(Intent(this, UnlockActivity::class.java))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        } else {
            securityPreferences.useAuthenticator().set(false)
        }
    }

    override fun onDestroy() {
        discordRpcJob?.cancel()
        if (connectionsPreferences.enableDiscordRPC().get()) {
            DiscordRPCService.endNovelSession(applicationContext)
        }
        super.onDestroy()
        cancelActiveLookup()
        lookupState = null
        selectionRects.clear()
        pendingLookupRects.clear()
    }

    private suspend fun resolveNovelCoverBytes(): ByteArray? {
        val coverCache = Injekt.get<CoverCache>()
        val book = bookMetadata
        val novelRow = cachedNovelRow ?: run {
            val novelId = intent.getLongExtra("extra_novel_id", -1L).takeIf { it >= 0L }
            val folder = intent.getStringExtra("extra_book_dir")?.let { File(it).name } ?: book?.folder
            runCatching {
                val repo = Injekt.get<tachiyomi.domain.novel.repository.NovelRepository>()
                when {
                    novelId != null -> repo.getNovelById(novelId)
                    !folder.isNullOrBlank() -> repo.getNovelByLocalFolder(folder)
                    else -> null
                }
            }.getOrNull()?.also { cachedNovelRow = it }
        }

        // 1. Check custom covers already stored by the app's CoverCache (same keys as NovelLibraryScreen).
        val customCoverIds = buildList {
            book?.id?.takeIf { it.isNotBlank() }?.let { add(it.hashCode().toLong()) }
            novelRow?.id?.let {
                add(sourceNovelLibraryItemId(it).hashCode().toLong())
                add(it)
            }
        }.distinct()
        for (id in customCoverIds) {
            val customFile = coverCache.getCustomCoverFile(id).takeIf { it.isFile }
            if (customFile != null) {
                runCatching { customFile.readBytes() }.getOrNull()?.let { return it }
            }
        }

        // 2. Check cached cover files fetched by the app's cover fetcher (CoverCache & Coil disk cache).
        val coverUrls = listOfNotNull(
            book?.cover?.takeIf { it.isNotBlank() },
            novelRow?.thumbnailUrl?.takeIf { it.isNotBlank() },
        ).distinct()
        for (url in coverUrls) {
            coverCache.getCoverFile(url)?.takeIf { it.isFile }?.let { file ->
                runCatching { file.readBytes() }.getOrNull()?.let { return it }
            }
            val coilDiskCache = coil3.SingletonImageLoader.get(this).diskCache
            if (coilDiskCache != null) {
                val bytes = runCatching {
                    coilDiskCache.openSnapshot(url)?.use { snapshot ->
                        snapshot.data.toFile().takeIf { it.isFile }?.readBytes()
                    }
                }.getOrNull()
                if (bytes != null) return bytes
            }
        }

        // 3. Local file / content URI fallbacks for imported EPUBs.
        val bookDir = intent.getStringExtra("extra_book_dir")?.let { File(it) }
            ?: book?.folder?.takeIf { it.isNotBlank() }?.let { BookStorage.getBookDirectory(this, it) }
        for (cover in coverUrls) {
            if (cover.startsWith("content://")) {
                runCatching {
                    contentResolver.openInputStream(Uri.parse(cover))?.use { it.readBytes() }
                }.getOrNull()?.let { return it }
            } else if (!UrlUtils.isOnlineUrl(cover)) {
                val path = cover.removePrefix("file://")
                val f = File(path).let { if (it.isAbsolute) it else bookDir?.let { dir -> File(dir, path) } }
                if (f != null && f.isFile) {
                    runCatching { f.readBytes() }.getOrNull()?.let { return it }
                }
            }
        }
        return null
    }
}
