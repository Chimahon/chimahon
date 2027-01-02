package desktop.reader

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import chimahon.novel.sync.ttu.ReaderLifecycleAutoSyncEvent
import chimahon.novel.sync.ttu.readerLifecycleAutoSyncPlan
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.util.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import chimahon.DictionaryPaths
import chimahon.DictionaryRepository
import chimahon.MediaInfo
import chimahon.anki.AnkiProfile
import chimahon.novel.data.BookMetadata
import chimahon.novel.data.BookStorage
import chimahon.novel.data.NovelReaderSettings
import chimahon.novel.manager.NovelSourceManager
import chimahon.novel.ui.reader.NovelTurnDirection
import chimahon.novel.ui.reader.ReaderCommand
import chimahon.novel.ui.reader.ReaderScreen
import chimahon.novel.ui.reader.ReaderViewModel
import chimahon.ocr.OcrLanguage
import chimahon.ocr.OcrResult
import desktop.input.DesktopReaderInput
import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.data.connections.discord.DiscordRPCService
import eu.kanade.tachiyomi.data.connections.discord.NovelData
import eu.kanade.tachiyomi.data.ocr.recognizePage
import eu.kanade.tachiyomi.ui.dictionary.DictionaryNativeWarmup
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryPaths
import eu.kanade.tachiyomi.ui.library.novels.sourceNovelLibraryItemId
import eu.kanade.tachiyomi.ui.reader.viewer.OcrLookupPopup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.UrlUtils
import tachiyomi.domain.novel.model.Novel
import tachiyomi.domain.novel.repository.NovelRepository
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

private data class NovelLookupState(
    val word: String,
    val sentence: String,
    val anchorX: Float,
    val anchorY: Float,
    val anchorWidth: Float,
    val anchorHeight: Float,
    val isVertical: Boolean,
    val activeProfile: AnkiProfile,
    val screenshot: Bitmap? = null,
    val sentenceOffset: Int = 0,
)

private data class NovelSelectionRect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
)

/**
 * Desktop novel reader host: resolves book metadata, wires dictionary/OCR
 * lookups and selection highlights over [ReaderScreen], and integrates desktop
 * key routing + progress flush without duplicating upstream reader logic.
 */
@Composable
fun DesktopNovelReaderScreen(
    bookDirPath: String,
    novelId: Long? = null,
    chapterIndex: Int? = null,
    onBack: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dictPrefs = remember { Injekt.get<DictionaryPreferences>() }
    val dictRepo = remember { Injekt.get<DictionaryRepository>() }
    val connectionsPreferences = remember { Injekt.get<ConnectionsPreferences>() }

    var metadata by remember(bookDirPath, novelId) { mutableStateOf<BookMetadata?>(null) }
    var cachedNovelRow by remember(bookDirPath, novelId) { mutableStateOf<Novel?>(null) }
    var loadError by remember(bookDirPath, novelId) { mutableStateOf<String?>(null) }

    var cachedActiveProfile by remember { mutableStateOf<AnkiProfile?>(null) }
    var cachedTermPaths by remember { mutableStateOf<DictionaryPaths?>(null) }
    var cachedTermPathsRevision by remember { mutableStateOf(0L) }

    var readerViewModel by remember { mutableStateOf<ReaderViewModel?>(null) }
    var showHud by remember { mutableStateOf(false) }
    var isPopupActive by remember { mutableStateOf(false) }
    var popupVisible by remember { mutableStateOf(false) }
    var isVerticalWriting by remember { mutableStateOf(true) }
    var lookupState by remember { mutableStateOf<NovelLookupState?>(null) }
    var lookupDeferred by remember { mutableStateOf<Deferred<DictionaryRepository.LookupResult2>?>(null) }
    var pendingShowByRects by remember { mutableStateOf(false) }
    var popupNativeNavigate by remember { mutableStateOf<((Int) -> Unit)?>(null) }

    val selectionRects = remember { mutableStateListOf<NovelSelectionRect>() }
    val pendingLookupRects = remember { mutableStateListOf<NovelSelectionRect>() }

    fun sourceLangOf(sourceId: Long): String {
        if (sourceId == 0L) return ""
        return runCatching {
            Injekt.get<NovelSourceManager>().getOrStub(sourceId).lang
        }.getOrNull().orEmpty()
    }

    fun getOrRefreshLookupPaths(): Pair<AnkiProfile, DictionaryPaths> {
        val meta = metadata
        val profileIdHint = meta?.id ?: ""
        val novelSourceId = meta?.novelSourceId ?: 0L
        val novelLang = meta?.lang?.takeIf { it.isNotBlank() } ?: sourceLangOf(novelSourceId)
        val profile = cachedActiveProfile ?: dictPrefs.profileResolver.resolve(
            novelId = profileIdHint,
            sourceId = novelSourceId,
            sourceLang = novelLang,
        ).let {
            cachedActiveProfile = it
            it
        }
        val dirRevision = File(context.getExternalFilesDir(null), "dictionaries").lastModified()
        val paths = cachedTermPaths?.takeIf { cachedTermPathsRevision == dirRevision }
            ?: getDictionaryPaths(context, profile).let {
                cachedTermPaths = it
                cachedTermPathsRevision = dirRevision
                it
            }
        return profile to paths
    }

    fun dismissPopup(clearReaderSelection: Boolean = true) {
        lookupDeferred?.cancel()
        lookupDeferred = null
        pendingShowByRects = false
        popupVisible = false
        isPopupActive = false
        selectionRects.clear()
        pendingLookupRects.clear()
        if (clearReaderSelection) {
            readerViewModel?.bridge?.send(ReaderCommand.ClearSelection)
        }
    }

    fun startLookup(
        word: String,
        sentence: String,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        vertical: Boolean,
        screenshot: Bitmap?,
        resolveAnchorFromText: Boolean,
        sentenceOffset: Int = sentence.indexOf(word).coerceAtLeast(0),
    ) {
        val (profile, termPaths) = getOrRefreshLookupPaths()
        lookupDeferred?.cancel()
        pendingShowByRects = false
        selectionRects.clear()
        pendingLookupRects.clear()
        val deferred = scope.async(Dispatchers.Default) {
            dictRepo.lookupWithSearchResolution(word, termPaths, profile)
        }
        lookupDeferred = deferred
        lookupState = NovelLookupState(word, sentence, x, y, w, h, vertical, profile, screenshot, sentenceOffset)

        scope.launch(Dispatchers.Default) {
            val result = try {
                deferred.await()
            } catch (_: Exception) {
                null
            }
            val firstMatched = result?.results?.firstOrNull()?.matched
            withContext(Dispatchers.Main) {
                if (lookupDeferred !== deferred) return@withContext
                if (firstMatched != null) {
                    lookupState = lookupState?.copy(word = firstMatched)
                }
                if (firstMatched != null && resolveAnchorFromText) {
                    val matchOffset = word.indexOf(firstMatched).coerceAtLeast(0)
                    val charCount = firstMatched.codePointCount(0, firstMatched.length)
                    pendingShowByRects = true
                    readerViewModel?.bridge?.send(ReaderCommand.GetSelectionRects(charCount, matchOffset))
                } else if (resolveAnchorFromText) {
                    lookupState = null
                    dismissPopup(clearReaderSelection = true)
                } else {
                    lookupState = lookupState?.copy(anchorX = x, anchorY = y, anchorWidth = w, anchorHeight = h)
                    popupVisible = true
                    isPopupActive = true
                }
            }
        }
    }

    fun handleSelectionRects(json: String) {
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
                pendingLookupRects.add(NovelSelectionRect(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat()))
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
        } catch (_: Exception) {
        }
        if (pendingShowByRects) {
            pendingShowByRects = false
            lookupDeferred?.cancel()
            lookupDeferred = null
            popupVisible = true
            isPopupActive = true
        }
    }

    suspend fun resolveNovelCoverBytes(): ByteArray? {
        val coverCache = Injekt.get<CoverCache>()
        val book = metadata
        val row = cachedNovelRow ?: run {
            val folder = File(bookDirPath).name.takeIf { it.isNotBlank() } ?: book?.folder
            val fetched = runCatching {
                val repo = Injekt.get<NovelRepository>()
                when {
                    novelId != null -> repo.getNovelById(novelId)
                    !folder.isNullOrBlank() -> repo.getNovelByLocalFolder(folder)
                    else -> null
                }
            }.getOrNull()
            if (fetched != null) cachedNovelRow = fetched
            fetched
        }

        val customCoverIds = buildList {
            book?.id?.takeIf { it.isNotBlank() }?.let { add(it.hashCode().toLong()) }
            row?.id?.let {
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

        val coverUrls = listOfNotNull(
            book?.cover?.takeIf { it.isNotBlank() },
            row?.thumbnailUrl?.takeIf { it.isNotBlank() },
        ).distinct()
        for (url in coverUrls) {
            coverCache.getCoverFile(url)?.takeIf { it.isFile }?.let { file ->
                runCatching { file.readBytes() }.getOrNull()?.let { return it }
            }
            val diskCache = coil3.SingletonImageLoader.get(context).diskCache
            if (diskCache != null) {
                val bytes = runCatching {
                    diskCache.openSnapshot(url)?.use { snapshot ->
                        snapshot.data.toFile().takeIf { it.isFile }?.readBytes()
                    }
                }.getOrNull()
                if (bytes != null) return bytes
            }
        }

        val bookDir = File(bookDirPath).takeIf { it.isDirectory }
            ?: book?.folder?.takeIf { it.isNotBlank() }?.let { BookStorage.getBookDirectory(context, it) }
        for (cover in coverUrls) {
            if (cover.startsWith("content://")) {
                runCatching {
                    context.contentResolver.openInputStream(Uri.parse(cover))?.use { it.readBytes() }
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

    LaunchedEffect(bookDirPath, novelId) {
        loadError = null
        metadata = null
        cachedActiveProfile = null
        cachedTermPaths = null
        val root = File(bookDirPath)
        if (!root.exists() || !root.isDirectory) {
            loadError = "Book directory not found: $bookDirPath"
            return@LaunchedEffect
        }
        val (row, meta) = withContext(Dispatchers.IO) {
            val repos = runCatching { Injekt.get<NovelRepository>() }.getOrNull()
            val foundRow = if (repos != null) {
                if (novelId != null) {
                    runCatching { repos.getNovelById(novelId) }.getOrNull()
                        ?: runCatching { repos.getNovelByLocalFolder(root.name) }.getOrNull()
                } else {
                    runCatching { repos.getNovelByLocalFolder(root.name) }.getOrNull()
                }
            } else {
                null
            }
            val resolved = foundRow?.let { BookMetadata.fromRow(it, root.name) }
                ?: BookStorage.loadMetadata(root)?.copy(folder = root.name)
                ?: BookMetadata(folder = root.name)
            foundRow to resolved
        }
        cachedNovelRow = row
        metadata = meta
        val (activeProfile, warmPaths) = getOrRefreshLookupPaths()
        DictionaryNativeWarmup.warm(context)
        withContext(Dispatchers.Default) {
            dictRepo.warmUp(warmPaths, activeProfile.id, activeProfile.languageCode)
        }
    }

    LaunchedEffect(dictPrefs) {
        dictPrefs.rawActiveProfileId().changes().collect {
            cachedActiveProfile = null
            cachedTermPaths = null
        }
    }
    LaunchedEffect(dictPrefs) {
        dictPrefs.rawProfiles().changes().collect {
            cachedActiveProfile = null
            cachedTermPaths = null
        }
    }

    val activeNamespace = metadata?.let { getOrRefreshLookupPaths().first.id.takeIf { id -> id.isNotEmpty() } }
    DisposableEffect(metadata, activeNamespace) {
        val meta = metadata
        val lang = meta?.lang?.takeIf { it.isNotBlank() }
            ?: meta?.novelSourceId?.let(::sourceLangOf)?.takeIf { it.isNotBlank() }
            ?: runCatching { getOrRefreshLookupPaths().first.languageCode }.getOrNull()
        desktop.epub.HostFontProvider.preferredLanguage = lang
        onDispose {
            desktop.epub.HostFontProvider.preferredLanguage = null
        }
    }
    LaunchedEffect(activeNamespace) {
        val settings = NovelReaderSettings(context, activeNamespace)
        settings.verticalWriting.collect { isVerticalWriting = it }
    }

    LaunchedEffect(readerViewModel, metadata) {
        val vm = readerViewModel ?: return@LaunchedEffect
        val book = metadata ?: return@LaunchedEffect
        if (!connectionsPreferences.enableDiscordRPC().get()) return@LaunchedEffect
        val session = DiscordRPCService.beginNovelSession()
        val startTimestamp = System.currentTimeMillis()
        try {
            snapshotFlow { vm.index to vm.bridge.chapterTitle }
                .distinctUntilChanged()
                .collect {
                    try {
                        val incognito = Injekt.get<GetIncognitoState>().await(book.novelSourceId)
                        val title = book.title?.takeIf { it.isNotBlank() }
                            ?: vm.document.title?.takeIf { it.isNotBlank() }
                            ?: book.folder?.takeIf { it.isNotBlank() }
                            ?: "Novel"
                        val chapterTitle = vm.getCurrentChapterTitle()?.takeIf { it.isNotBlank() }?.take(120)
                        val chapterLabel = if (connectionsPreferences.useChapterTitles().get() && chapterTitle != null) {
                            chapterTitle
                        } else {
                            context.stringResource(MR.strings.notification_chapters_single, "${vm.index + 1}")
                        }
                        DiscordRPCService.setNovelActivity(
                            context = context.applicationContext,
                            novelData = NovelData(
                                incognitoMode = incognito,
                                novelTitle = title.take(120),
                                chapterLabel = chapterLabel,
                                thumbnailUrl = book.cover?.takeIf { UrlUtils.isOnlineUrl(it) },
                                startTimestamp = startTimestamp,
                            ),
                            session = session,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("DesktopNovelReader", "Discord RPC update failed", e)
                    }
                }
        } finally {
            DiscordRPCService.endNovelSession(context.applicationContext)
        }
    }

    DisposableEffect(readerViewModel) {
        val vm = readerViewModel
        onDispose {
            runCatching { vm?.flushReaderState() }
            runCatching { vm?.flushSyncExport() }
        }
    }

    // NovelReaderActivity.onPause/onStop/onResume parity: mark when the
    // reader goes inactive, flush on background/stop, and run the gated TTU
    // import-only foreground sync after returning from a long pause.
    val novelLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(novelLifecycleOwner, readerViewModel) {
        val vm = readerViewModel
        if (vm == null) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    vm.inactiveSinceMillis = System.currentTimeMillis()
                    vm.flushReaderState()
                    vm.flushSyncExport()
                }
                Lifecycle.Event.ON_STOP -> {
                    vm.flushReaderState()
                    vm.flushSyncExport()
                }
                Lifecycle.Event.ON_RESUME -> {
                    val idleMillis = vm.inactiveSinceMillis?.let { System.currentTimeMillis() - it }
                    vm.inactiveSinceMillis = null
                    val plan = readerLifecycleAutoSyncPlan(
                        event = ReaderLifecycleAutoSyncEvent.Resume,
                        inactiveElapsedMillis = idleMillis,
                    )
                    if (plan.importOnForeground) {
                        vm.syncAfterForeground()
                    }
                }
                else -> {}
            }
        }
        novelLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { novelLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        DesktopReaderInput.keyHandler = { key ->
            if (isPopupActive) {
                when (key) {
                    Key.DirectionUp, Key.PageUp -> {
                        popupNativeNavigate?.invoke(-1)
                        true
                    }
                    Key.DirectionDown, Key.PageDown -> {
                        popupNativeNavigate?.invoke(1)
                        true
                    }
                    else -> false
                }
            } else {
                val vm = readerViewModel
                val rtlPaging = if (vm != null) (vm.verticalWriting || vm.rtlReading) else isVerticalWriting
                val continuous = vm?.continuousMode == true
                fun step(forward: Boolean) {
                    if (vm?.chapterTransition == null && continuous && desktop.view.DesktopViewHost.scrollActive(if (forward) 1.5f else -1.5f)) {
                        return
                    }
                    vm?.paginate(forward)
                }
                when (key) {
                    Key.DirectionLeft -> {
                        step(rtlPaging)
                        true
                    }
                    Key.DirectionRight -> {
                        step(!rtlPaging)
                        true
                    }
                    Key.DirectionUp -> {
                        step(false)
                        true
                    }
                    Key.DirectionDown -> {
                        step(true)
                        true
                    }
                    Key.PageUp -> {
                        vm?.paginate(false)
                        true
                    }
                    Key.PageDown, Key.Spacebar -> {
                        vm?.paginate(true)
                        true
                    }
                    else -> false
                }
            }
        }
        onDispose {
            DesktopReaderInput.keyHandler = null
            lookupDeferred?.cancel()
            lookupDeferred = null
        }
    }

    BackHandler(enabled = popupVisible || showHud) {
        if (popupVisible) {
            dismissPopup(clearReaderSelection = true)
        } else if (showHud) {
            showHud = false
        }
    }

    val currentBook = metadata
    if (loadError != null) {
        Box(
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(loadError ?: "Failed to open novel", color = MaterialTheme.colorScheme.onBackground)
                Button(onClick = onBack) { Text("Back") }
            }
        }
        return
    }
    if (currentBook == null) {
        Box(
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
        return
    }

    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.first()
                    // Continuous mode consumes the event until the end of the chapter.
                    if (event.type == PointerEventType.Scroll && !change.isConsumed && !isPopupActive) {
                        readerViewModel?.paginate(change.scrollDelta.y > 0)
                    }
                }
            }
        },
    ) {
        ReaderScreen(
            book = currentBook,
            novelId = novelId,
            chapterIndex = chapterIndex,
            showHud = showHud,
            onBack = onBack,
            onShowHudChanged = { visible -> showHud = visible },
            onLookupRequested = { word, sentence, x, y, w, h ->
                startLookup(word, sentence, x, y, w, h, isVerticalWriting, screenshot = null, resolveAnchorFromText = true)
            },
            onSentenceReady = { sentence ->
                val cur = lookupState
                if (cur != null && cur.sentence.isBlank() && sentence.isNotBlank()) {
                    lookupState = cur.copy(sentence = sentence)
                }
            },
            onDismissPopupRequested = { dismissPopup(clearReaderSelection = true) },
            isPopupActive = isPopupActive,
            onViewModelReady = { vm -> readerViewModel = vm },
            settingsNamespace = activeNamespace,
            onSelectionRectsReceived = ::handleSelectionRects,
            recognizeImage = { bitmap, language ->
                val profileLanguage = getOrRefreshLookupPaths().first.languageCode
                val resolvedLanguage = OcrLanguage.entries.firstOrNull {
                    it.bcp47.equals(profileLanguage, ignoreCase = true) ||
                        profileLanguage.startsWith("${it.bcp47}-", ignoreCase = true)
                } ?: language
                recognizePage(bitmap, resolvedLanguage)
            },
            onImageOcrLookupRequested = { word, sentence, sentenceOffset, x, y, w, h, vertical, bitmap ->
                startLookup(
                    word = word,
                    sentence = sentence,
                    x = x,
                    y = y,
                    w = w,
                    h = h,
                    vertical = vertical,
                    screenshot = bitmap,
                    resolveAnchorFromText = false,
                    sentenceOffset = sentenceOffset,
                )
            },
        )

        if (selectionRects.isNotEmpty()) {
            val rects = selectionRects.toList()
            Canvas(modifier = Modifier.fillMaxSize()) {
                for (rect in rects) {
                    drawRect(
                        color = Color(0x66A0A0A0),
                        topLeft = Offset(rect.x, rect.y),
                        size = Size(rect.width, rect.height),
                    )
                }
            }
        }

        val state = lookupState
        if (state != null || popupVisible) {
            val popupState = state ?: NovelLookupState("", "", 0f, 0f, 0f, 0f, isVerticalWriting, AnkiProfile.EMPTY)
            val mediaInfo = readerViewModel?.let { vm ->
                MediaInfo(
                    mangaTitle = vm.document.title ?: "",
                    chapterName = vm.getCurrentChapterTitle() ?: "",
                )
            }
            OcrLookupPopup(
                visible = popupVisible,
                lookupString = if (popupVisible) popupState.word else "",
                fullText = popupState.sentence,
                charOffset = popupState.sentenceOffset,
                onDismiss = { dismissPopup(clearReaderSelection = false) },
                repository = dictRepo,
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
                onTermMatched = null,
                onContentReadyChange = { ready ->
                    if (ready && pendingLookupRects.isNotEmpty()) {
                        selectionRects.clear()
                        selectionRects.addAll(pendingLookupRects)
                        pendingLookupRects.clear()
                    }
                },
                dismissOnOutsideTap = false,
                onNativeNavigateReady = { popupNativeNavigate = it },
                modifier = Modifier,
                titleId = currentBook.id,
            )
        }
    }
}

/**
 * Voyager wrapper pushing the desktop novel reader onto the app navigation stack
 * when an upstream screen calls `NovelReaderActivity.launch(...)`.
 */
class DesktopNovelVoyagerScreen(
    val bookDir: String,
    val novelId: Long? = null,
    val chapterIndex: Int? = null,
    private val onExitAtRoot: () -> Unit = {},
) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        DesktopNovelReaderScreen(
            bookDirPath = bookDir,
            novelId = novelId,
            chapterIndex = chapterIndex,
            onBack = {
                if (navigator.canPop) navigator.pop() else onExitAtRoot()
            },
        )
    }
}
