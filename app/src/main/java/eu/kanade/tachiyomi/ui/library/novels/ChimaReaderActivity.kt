package eu.kanade.tachiyomi.ui.library.novels

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import chimahon.novel.data.BookStorage
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import chimahon.DictionaryRepository
import chimahon.novel.ui.reader.NovelReaderActivity
import chimahon.novel.ui.reader.ReaderLookup
import chimahon.novel.ui.reader.ReaderViewModel
import chimahon.ocr.OcrLanguage
import chimahon.ocr.OcrResult
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.data.connections.discord.DiscordRPCService
import eu.kanade.tachiyomi.data.connections.discord.NovelData
import eu.kanade.tachiyomi.data.ocr.recognizePage
import eu.kanade.tachiyomi.ui.base.delegate.SecureActivityDelegate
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.UrlUtils
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.io.File

/**
 * Opens dictionary lookups for native reader selections and image OCR results.
 *
 * [NovelReaderActivity.activityClass] is pointed at this class from [AppModule]
 * so that `NovelReaderActivity.launch()` calls automatically land here.
 */
class ChimaReaderActivity : NovelReaderActivity() {

    private val readerPreferences: eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences by uy.kohesive.injekt.injectLazy()
    private val basePreferences: BasePreferences by injectLazy()
    private val securityPreferences: SecurityPreferences by injectLazy()
    /** Entry navigator published by the native dictionary popup, for volume-key parity. */
    private var popupNativeNavigate: ((Int) -> Unit)? = null
    private val novelReaderSettings by lazy { chimahon.novel.data.NovelReaderSettings(this, getSettingsNamespace()) }

    private val lookupCoordinator by lazy {
        eu.kanade.tachiyomi.ui.reader.viewer.ReaderLookupCoordinator(
            context = this,
            scope = lifecycleScope,
            repository = Injekt.get<DictionaryRepository>(),
            resolveProfile = {
                val prefs = Injekt.get<DictionaryPreferences>()
                val novelId = bookMetadata?.id ?: ""
                val novelSourceId = bookMetadata?.novelSourceId ?: 0L
                val novelLang = bookMetadata?.lang?.takeIf { it.isNotBlank() }
                    ?: sourceLangOf(novelSourceId)
                prefs.profileResolver.resolve(
                    novelId = novelId,
                    sourceId = novelSourceId,
                    sourceLang = novelLang,
                )
            },
        )
    }
    private var cachedNovelRow: tachiyomi.domain.novel.model.Novel? = null
    private val connectionsPreferences: ConnectionsPreferences by injectLazy()
    private var discordRpcJob: Job? = null
    private var discordRpcSession = 0L
    private var discordRpcStart = 0L

    private fun getOrRefreshLookupPaths(): Pair<chimahon.anki.AnkiProfile, chimahon.DictionaryPaths> =
        lookupCoordinator.getOrRefreshPaths()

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
                    val paths = getDictionaryPaths(this, profile)
                    lookupCoordinator.seed(profile, paths)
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

        val (activeProfile, warmPaths) = getOrRefreshLookupPaths()
        DictionaryNativeWarmup.warm(this)

        onBackPressedDispatcher.addCallback(this, popupBackCallback)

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
                    lookupCoordinator.invalidate()
                }
            }
        }

        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                prefs.rawProfiles().changes().collect {
                    lookupCoordinator.invalidate()
                }
            }
        }
    }

    override fun getSettingsNamespace(): String? {
        val profile = lookupCoordinator.cachedProfile ?: getOrRefreshLookupPaths().first
        return profile.id.takeIf { it.isNotEmpty() }
    }

    override fun shouldSnapLookupToWordStart(): Boolean {
        val profile = lookupCoordinator.cachedProfile ?: getOrRefreshLookupPaths().first
        return chimahon.ocr.shouldScanWholeWord(profile.scanResolution, profile.languageCode)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (isPopupActive && event.action == android.view.KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_VOLUME_UP -> {
                    popupNativeNavigate?.invoke(-1)
                    return true
                }
                android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    popupNativeNavigate?.invoke(1)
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
        val mediaRequest: chimahon.anki.AnkiMediaRequest? = null,
        val deferredLookup: kotlinx.coroutines.Deferred<chimahon.DictionaryRepository.LookupResult2>? = null,
    )

    private var activeLookupGeneration: Long = 0L
    private var popupContentReadyForGeneration: Long = 0L
    private var lookupStartTime: Long = 0L

    override suspend fun recognizeImage(bitmap: Bitmap, language: OcrLanguage): List<OcrResult> {
        val profileLanguage = getOrRefreshLookupPaths().first.languageCode
        val resolvedLanguage = OcrLanguage.entries.firstOrNull {
            it.bcp47.equals(profileLanguage, ignoreCase = true) ||
                profileLanguage.startsWith("${it.bcp47}-", ignoreCase = true)
        } ?: language
        return recognizePage(bitmap, resolvedLanguage)
    }

    private val popupBackCallback = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            onDismissPopupRequested()
        }
    }

    override fun onLookupRequested(lookup: ReaderLookup) {
        val word = lookup.lookupText
        val vertical = if (lookup.fromReader) isVerticalWriting else lookup.vertical
        val mediaRequest = lookup.audio?.let { chimahon.anki.AnkiMediaRequest(it) }
        lookupStartTime = SystemClock.elapsedRealtime()

        val useDirectFastPath = lookupCoordinator.planBridge.isDirectReady()
        val stateCommitted = java.util.concurrent.atomic.AtomicBoolean(false)
        var startedRef: eu.kanade.tachiyomi.ui.reader.viewer.ReaderLookupCoordinator.StartedLookup? = null
        fun commitComposeState() {
            val s = startedRef ?: return
            if (activeLookupGeneration != s.generation) return
            if (!stateCommitted.compareAndSet(false, true)) return
            lookupState = LookupState(
                word = word,
                sentence = lookup.sentence,
                anchorX = lookup.x,
                anchorY = lookup.y,
                anchorWidth = lookup.width,
                anchorHeight = lookup.height,
                isVertical = vertical,
                activeProfile = s.profile,
                screenshot = lookup.screenshot,
                mediaRequest = mediaRequest,
                sentenceOffset = lookup.sentenceOffset,
                deferredLookup = s.deferred,
            )
            popupVisible = true
            isPopupActive = true
            popupBackCallback.isEnabled = true
        }

        val started = lookupCoordinator.startLookup(
            lookupString = word,
            sentence = lookup.sentence,
            sentenceOffset = lookup.sentenceOffset,
            anchorX = lookup.x,
            anchorY = lookup.y,
            anchorWidth = lookup.width,
            anchorHeight = lookup.height,
            isVertical = vertical,
            screenshot = lookup.screenshot,
            mediaRequest = mediaRequest,
            onDirectReveal = { generation, _ ->
                runOnUiThread {
                    if (activeLookupGeneration == generation) {
                        onPopupContentReady(true)
                    }
                }
            },
        ) { generation, result ->
            val firstMatched = result?.results?.firstOrNull()?.matched
            if (firstMatched != null && lookup.fromReader) {
                val matchOffset = word.indexOf(firstMatched).coerceAtLeast(0)
                val charCount = firstMatched.codePointCount(0, firstMatched.length)
                withContext(Dispatchers.Main) {
                    if (activeLookupGeneration != generation) return@withContext
                    readerViewModel?.bridge?.send(
                        chimahon.novel.ui.reader.ReaderCommand.GetSelectionBounds(charCount, matchOffset) { bounds ->
                            if (bounds != null && activeLookupGeneration == generation &&
                                lookupCoordinator.planBridge.overlapsDisplayedPopup(
                                    bounds.left, bounds.top, bounds.width(), bounds.height(),
                                )
                            ) {
                                lookupState = lookupState?.copy(
                                    anchorX = bounds.left, anchorY = bounds.top,
                                    anchorWidth = bounds.width(), anchorHeight = bounds.height(),
                                )
                            }
                        },
                    )
                }
            } else if (firstMatched == null && lookup.fromReader) {
                withContext(Dispatchers.Main) {
                    if (activeLookupGeneration != generation) return@withContext
                    onDismissPopupRequested()
                    readerViewModel?.bridge?.send(chimahon.novel.ui.reader.ReaderCommand.ClearSelection)
                }
            } else if (firstMatched == null && useDirectFastPath) {
                withContext(Dispatchers.Main) {
                    if (activeLookupGeneration == generation) {
                        commitComposeState()
                    }
                }
            }
        }
        startedRef = started
        activeLookupGeneration = started.generation
        popupContentReadyForGeneration = 0L
        isPopupActive = true
        popupBackCallback.isEnabled = true

        // When the pre-mounted popup surface is ready, PopupSession handles direct Card 0 bind,
        // Anki, media, audio, and recursive promotion with ZERO Compose recompositions.
        if (!useDirectFastPath) {
            commitComposeState()
        }
    }

    /** A selection may also supply its sentence before the dictionary popup opens. */
    override fun onSentenceReady(sentence: String) {
        val current = lookupState ?: return
        if (current.sentence.isBlank() && sentence.isNotBlank()) {
            lookupState = current.copy(sentence = sentence)
        }
    }

    override fun onDismissPopupRequested() {
        super.onDismissPopupRequested()
        lookupState = null
        popupVisible = false
        popupBackCallback.isEnabled = false
        cancelActiveLookup()
        isPopupActive = false
    }

    private fun cancelActiveLookup() {
        lookupCoordinator.cancel()
        activeLookupGeneration = lookupCoordinator.currentGeneration
        popupContentReadyForGeneration = 0L
    }

    private fun onPopupContentReady(ready: Boolean) {
        if (ready) {
            if (popupContentReadyForGeneration == activeLookupGeneration) return
            popupContentReadyForGeneration = activeLookupGeneration
            val elapsed = SystemClock.elapsedRealtime() - lookupStartTime
            Log.i("DictionaryLookup", "pipeline_ms=$elapsed")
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

        BackHandler(enabled = popupVisible, onBack = ::onDismissPopupRequested)

        val mediaInfo = readerViewModel?.let { vm ->
            chimahon.MediaInfo(
                mangaTitle = vm.document.title ?: "",
                chapterName = vm.getCurrentChapterTitle() ?: "",
                page = (vm.bridge.pageIndex + 1).takeIf { !vm.continuousMode && it in 1..vm.bridge.pageCount },
                pageCount = vm.bridge.pageCount.takeIf { !vm.continuousMode && it > 0 },
                progress = vm.totalCharacters.takeIf { it > 0 }?.let { vm.currentCharacter.toDouble() / it },
            )
        }
        eu.kanade.presentation.theme.TachiyomiTheme {
            val state = lookupState
            val popupState = state ?: LookupState(
                "", "", 0f, 0f, 0f, 0f, isVerticalWriting,
                lookupCoordinator.cachedProfile ?: chimahon.anki.AnkiProfile.EMPTY,
            )

            OcrLookupPopup(
                visible = popupVisible,
                lookupString = if (popupVisible) popupState.word else "",
                fullText = popupState.sentence,
                charOffset = popupState.sentenceOffset,
                onDismiss = ::onDismissPopupRequested,
                mediaRequest = popupState.mediaRequest,
                repository = repo,
                anchorX = popupState.anchorX,
                anchorY = popupState.anchorY,
                anchorWidth = popupState.anchorWidth,
                anchorHeight = popupState.anchorHeight,
                isVertical = popupState.isVertical,
                activeProfile = popupState.activeProfile,
                initialLookupDeferred = if (popupVisible) popupState.deferredLookup else null,
                planBridge = lookupCoordinator.planBridge,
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
                onNativeNavigateReady = { popupNativeNavigate = it },
                modifier = Modifier,
                titleId = bookMetadata?.id,
            )
        }
    }

    override fun onReaderViewModelReady(viewModel: ReaderViewModel) {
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
