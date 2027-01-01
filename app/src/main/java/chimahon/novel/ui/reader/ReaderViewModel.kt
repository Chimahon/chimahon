package chimahon.novel.ui.reader

import android.content.Context
import android.graphics.RectF
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import chimahon.nativeepub.NativeEpub
import chimahon.novel.audio.ReaderAudioText
import chimahon.novel.data.BookMetadata
import chimahon.novel.data.BookStorage
import chimahon.novel.data.Bookmark
import chimahon.novel.data.CustomReaderTheme
import chimahon.novel.data.FileNames
import chimahon.novel.data.FontManager
import chimahon.novel.data.NovelReaderSettings
import chimahon.novel.data.Statistics
import chimahon.novel.data.StatisticsAutostartMode
import chimahon.novel.data.Theme
import chimahon.novel.data.epub.EpubBook
import chimahon.novel.data.epub.SpineItemType
import chimahon.novel.data.epub.VirtualNovelBook
import chimahon.novel.reader.NovelChapterLoader
import chimahon.novel.source.LocalNovelFiles
import chimahon.novel.sync.ttu.SyncResult
import chimahon.novel.sync.ttu.TtuBookRef
import chimahon.novel.sync.ttu.TtuSyncManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tachiyomi.domain.novel.model.Novel
import tachiyomi.domain.novel.model.NovelChapterUpdate
import tachiyomi.domain.novel.model.isNovelReadComplete
import tachiyomi.domain.novel.repository.NovelChapterRepository
import tachiyomi.domain.novel.repository.NovelHistoryRepository
import tachiyomi.domain.novel.repository.NovelRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

// ─── Commands ─────────────────────────────────────────────────────────────────

sealed interface ReaderCommand {
    data class LoadChapter(val url: String, val progress: Double) : ReaderCommand
    data class LoadChapterHtml(val url: String, val html: String, val progress: Double) : ReaderCommand
    data class JumpToFragment(val fragment: String) : ReaderCommand
    data class UpdateTextColor(val hex: String?) : ReaderCommand
    data class ChangeMode(val continuous: Boolean) : ReaderCommand
    data class ApplySettings(val settings: ReaderSettings) : ReaderCommand
    data class ChangeFocusMode(val focusMode: Boolean) : ReaderCommand
    data class Paginate(val forward: Boolean) : ReaderCommand
    data class SeekPage(val pageIndex: Int) : ReaderCommand
    data object ClearSelection : ReaderCommand
    data class HighlightSelection(val charCount: Int) : ReaderCommand
    data class GetSelectionBounds(val charCount: Int, val startOffset: Int, val onResult: (RectF?) -> Unit) : ReaderCommand
    data class AddHighlight(val spine: Int, val begin: Int, val end: Int, val text: String, val color: Int) : ReaderCommand
    data class DeleteHighlight(val id: Long) : ReaderCommand
    data class SetHighlights(val highlights: List<tachiyomi.domain.novel.model.NovelHighlight>) : ReaderCommand
    data class JumpToOffset(val spine: Int, val offset: Int) : ReaderCommand
}

data class ReaderSettings(
    val fontSize: Double = 18.0,
    val lineHeight: Double = 1.6,
    val characterSpacing: Double = 0.0,
    val paragraphSpacing: Double = 0.0,
    val horizontalPadding: Double = 10.0,
    val verticalPadding: Double = 10.0,
    val selectedFont: String = "System Serif",
    val fontUrl: String? = null, // Custom font file URL for @font-face
    val theme: String = "system", // "light", "dark", "sepia", "system"
    val backgroundColor: Int = 0xFFFFFFFF.toInt(),
    val textColor: Int = 0xFF000000.toInt(),
    val verticalWriting: Boolean = true,
    val rtlReading: Boolean = false,
    val justifyText: Boolean = false,
    val avoidPageBreak: Boolean = true,
    val hideFurigana: Boolean = false,
    val layoutAdvanced: Boolean = false,
    val eInkMode: Boolean = false,
    val tapZonePercent: Int = 20,
    val tapHudZone: chimahon.novel.data.NovelTapHudZone = chimahon.novel.data.NovelTapHudZone.EDGES,
    val invertTapZones: Boolean = false,
    val continuousMode: Boolean = false,
)

enum class EinkRefreshColor {
    BLACK,
    WHITE,
    WHITE_BLACK,
}

// ─── Bridge ───────────────────────────────────────────────────────────────────

class ReaderBridge {
    internal val listening = chimahon.novel.audio.ListeningBridge()
    var chapterUrl: String? by mutableStateOf(null)
        private set
    var chapterTitle: String? by mutableStateOf(null)
        private set
    var progress: Double by mutableDoubleStateOf(0.0)
        private set
    var pageIndex: Int by mutableIntStateOf(0)
        private set
    var pageCount: Int by mutableIntStateOf(0)
        private set
    val pendingCommands = mutableStateListOf<ReaderCommand>()

    // Event-driven wakeup for the native reader's command drain. The old
    // WebView consumed commands during composition; the native view used to
    // poll every 33 ms forever, waking the process ~30x/s at idle.
    private val _commandSignal = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(
        replay = 0,
        extraBufferCapacity = 64,
    )
    val commandSignal: kotlinx.coroutines.flow.SharedFlow<Unit> = _commandSignal

    suspend fun awaitCommandSignal() = _commandSignal.first()

    fun send(command: ReaderCommand) {
        pendingCommands += command
        _commandSignal.tryEmit(Unit)
    }

    fun updateState(url: String, progress: Double, title: String? = null) {
        chapterUrl = url
        chapterTitle = title
        this.progress = progress
    }

    fun updateProgress(progress: Double) {
        this.progress = progress
    }

    fun updatePageInfo(pageIndex: Int, pageCount: Int) {
        this.pageIndex = pageIndex
        this.pageCount = pageCount
    }

    fun paginate(forward: Boolean) {
        send(ReaderCommand.Paginate(forward))
    }

    fun seekPage(pageIndex: Int) {
        send(ReaderCommand.SeekPage(pageIndex))
    }
}

// ─── Loader ───────────────────────────────────────────────────────────────────

class ReaderLoaderViewModel(
    context: Context,
    book: BookMetadata,
    private val openNovelId: Long? = null,
    private val explicitRootDir: File? = null,
    private val novelRepository: tachiyomi.domain.novel.repository.NovelRepository = uy.kohesive.injekt.Injekt.get(),
    private val novelChapterRepository: tachiyomi.domain.novel.repository.NovelChapterRepository = uy.kohesive.injekt.Injekt.get(),
) {
    var document: EpubBook? = null
        private set

    // Public book folders are `.epub`-only, so getBookDirectory can return a
    // folder the parser cannot read. Same resolution NovelLocalSource uses.
    val rootUrl: File? =
        explicitRootDir?.takeIf { it.isDirectory && BookStorage.hasImportedBookContent(it) }
            ?: book.folder?.let { folder ->
                LocalNovelFiles.ensureReadableDir(context, folder)
                    ?: BookStorage.getBookDirectory(context, folder)
            }
            ?: explicitRootDir?.takeIf { it.isDirectory }

    init {
        loadBook(book, context)
    }

    private fun loadBook(book: BookMetadata, context: Context) {
        val root = rootUrl ?: return
        // Unparseable shells resolve to null so the screen shows its generic
        // open-failure message. Exception, not Throwable, so a real OOM shows.
        document = loadVirtualBook(book, root, openNovelId)
            ?: try {
                BookStorage.loadEpub(root)
            } catch (e: Exception) {
                Log.w("ReaderLoader", "loadEpub failed for '${book.folder}' at $root", e)
                null
            }
    }

    /**
     * Source novels open without package files: spine/TOC come from the DB
     * chapter rows (same list detail shows), content fills per chapter
     * through the loader. Local books keep the file parse.
     *
     * Identity is the explicit novel id first — the transient [book]
     * metadata can lose its source linkage (synthetic/sidecar builds) while
     * the caller still knows the row. URL lookup stays as fallback.
     */
    private fun loadVirtualBook(book: BookMetadata, root: File, openNovelId: Long?): EpubBook? {
        if (book.novelSourceId == null && openNovelId == null) return null
        return try {
            // Loader init runs off-Main (produceState IO); blocking IO here
            // matches the surrounding init style.
            kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                val novel = openNovelId
                    ?.let { runCatching { novelRepository.getNovelById(it) }.getOrNull() }
                    ?: run {
                        val novelUrl = book.novelUrl ?: return@runBlocking null
                        val sourceId = book.novelSourceId ?: return@runBlocking null
                        runCatching { novelRepository.getNovelByUrlAndSourceId(novelUrl, sourceId) }.getOrNull()
                    } ?: return@runBlocking null
                // Local books and downloaded EPUB volumes (e.g. from NovelFileSource /
                // OPDS extensions) always file-parse from the extracted EPUB on disk.
                if (novel.isLocal) return@runBlocking null
                val chapters = novelChapterRepository.getChaptersByNovelId(novel.id)
                    .sortedBy { it.chapterNumber }
                    .takeIf { it.isNotEmpty() } ?: return@runBlocking null
                if (chapters.any { chimahon.novel.source.NovelLocalSource.isVolumeChapterUrl(it.url) }) {
                    return@runBlocking null
                }
                VirtualNovelBook.fromChapters(
                    title = book.title,
                    author = book.author,
                    language = book.lang,
                    chapters = chapters.map { VirtualNovelBook.ChapterRef(title = it.name) },
                )
            }
        } catch (_: Exception) {
            null
        }
    }
}

// ─── Reader ───────────────────────────────────────────────────────────────────

class ReaderViewModel(
    val document: EpubBook,
    val rootUrl: File,
    val settings: NovelReaderSettings,
    private val scope: CoroutineScope,
    private val openNovelId: Long? = null,
    private val openChapterIndex: Int? = null,
    private val openVolumeChapterId: Long? = null,
    private val incognitoMode: Boolean = Injekt.get<eu.kanade.domain.source.interactor.GetIncognitoState>().await(null),
) {
    /**
     * When reading a local EPUB volume (1 `.epub` = 1 `novel_chapters` row),
     * progress, spine resume index, total character count, and history all
     * target this single volume row instead of indexing by spine index.
     */
    private var resolvedVolumeChapterId: Long? = openVolumeChapterId
    var index by mutableIntStateOf(0)
    var currentProgress by mutableDoubleStateOf(0.0)

    // Settings state
    var theme by mutableStateOf(Theme.SYSTEM)
    var fontSize by mutableDoubleStateOf(18.0)
    var lineHeight by mutableDoubleStateOf(1.6)
    var horizontalPadding by mutableDoubleStateOf(10.0)
    var verticalPadding by mutableDoubleStateOf(10.0)
    var selectedFont by mutableStateOf("System")
    var continuousMode by mutableStateOf(false)
    var customBackgroundColor by mutableIntStateOf(0xFFF2E2C9.toInt())
    var customTextColor by mutableIntStateOf(0xFF000000.toInt())
    var customThemes by mutableStateOf<List<CustomReaderTheme>>(emptyList())
    var verticalWriting by mutableStateOf(true)
    var rtlReading by mutableStateOf(false)
    /**
     * Local imports skip the between-chapters transition: all content is on
     * disk so turns are instant and the overlay only adds friction. Source
     * novels (novelSourceId set, src_* cache books) keep it. Resolved once
     * here on IO; mirrors listLocalBooks/loadVirtualBook identity.
     */
    var isLocalBook by mutableStateOf(true)
        private set
    var characterSpacing by mutableDoubleStateOf(0.0)
    var paragraphSpacing by mutableDoubleStateOf(0.0)
    var justifyText by mutableStateOf(false)
    var avoidPageBreak by mutableStateOf(true)
    var hideFurigana by mutableStateOf(false)
    var layoutAdvanced by mutableStateOf(false)
    var tapZonePercent by mutableIntStateOf(20)
    var tapHudZone by mutableStateOf(chimahon.novel.data.NovelTapHudZone.EDGES)
    var invertTapZones by mutableStateOf(false)
    var showPageNumber by mutableStateOf(true)
    var progressFormat by mutableStateOf(chimahon.novel.data.NovelProgressFormat.PAGES)
    var showProgressPercentage by mutableStateOf(false)
    var showProgressSpeed by mutableStateOf(false)
    var showProgressTimeLeft by mutableStateOf(false)
    var keepScreenOn by mutableStateOf(false)
    var systemLightSepia by mutableStateOf(false)
    var einkRefreshOnPageTurn by mutableStateOf(false)
    var einkRefreshOnScroll by mutableStateOf(false)
    var einkRefreshDurationMillis by mutableIntStateOf(100)
    var einkRefreshDelayMillis by mutableIntStateOf(0)
    var einkRefreshPageInterval by mutableIntStateOf(1)
    var einkRefreshColor by mutableStateOf("BLACK")
    var chapterCacheSizeMb by mutableIntStateOf(100)
    var statisticsAutostartMode by mutableStateOf(StatisticsAutostartMode.OFF)

    // All mutable state lives above init: init assignments can never hit a null delegate.
    // Same key the manga reader uses; null when the store is unreachable.
    private fun transitionPref(): tachiyomi.core.common.preference.Preference<Boolean>? = try {
        Injekt.get<tachiyomi.core.common.preference.PreferenceStore>()
            .getBoolean("always_show_chapter_transition", true)
    } catch (_: Exception) {
        null
    }

    var alwaysShowChapterTransition by mutableStateOf(transitionPref()?.get() ?: true)
        private set

    private val transitionPrefSync = scope.launch {
        try {
            transitionPref()?.changes()?.collect { alwaysShowChapterTransition = it }
        } catch (_: Exception) {
        }
    }

    var chapterTransition by mutableStateOf<NovelChapterTransition?>(null)
        private set

    // In-flight transition fill. Dismissing the overlay cancels it so a bailed
    // turn can never yank the chapter forward after the user left.
    private var transitionEnsureJob: Job? = null
    private var prefetchJob: Job? = null

    // Tracks statistics for current reading session
    var totalExploredCharCount by mutableIntStateOf(0)

    val accumulatedCharCounts = androidx.compose.runtime.mutableStateMapOf<Int, Int>()

    val totalCharacters: Int
        get() = accumulatedCharCounts[document.linearSpineItems.size] ?: 0

    val currentCharacter: Int
        get() = totalExploredCharCount

    val currentChapterEndCharacter: Int
        get() = accumulatedCharCounts.getOrDefault(index + 1, 0)

    var fullStatistics = mutableStateListOf<Statistics>()
    private var lastPersistTimeMs = System.currentTimeMillis()
    private var lastSavedChapterIndex = 0
    private var lastSavedProgress = 0.0
    private var lastSavedCharacterCount = 0
    private var progressChangedInSession = false
    private var bookmarkLastModified: Long = 0L

    lateinit var statisticsTracker: ReaderStatisticsTracker
    private var needsInitialCharBaseline = false
    private var trackingLocked = false
    private var appBackgrounded = false

    // TTU sync (lazy so DI-less usage keeps working).
    private val ttuSyncManager: TtuSyncManager? by lazy {
        runCatching { Injekt.get<TtuSyncManager>() }.getOrNull()
    }
    private val ttuStatsRepository: tachiyomi.domain.novel.repository.NovelReadingStatsRepository? by lazy {
        runCatching { Injekt.get<tachiyomi.domain.novel.repository.NovelReadingStatsRepository>() }.getOrNull()
    }
    private val highlightRepository: tachiyomi.domain.novel.repository.NovelHighlightRepository? by lazy {
        runCatching { Injekt.get<tachiyomi.domain.novel.repository.NovelHighlightRepository>() }.getOrNull()
    }

    /** Saved highlights for this book (DB-backed; sidecar fallback when unregistered). */
    var highlights by mutableStateOf<List<tachiyomi.domain.novel.model.NovelHighlight>>(emptyList())
        private set

    data class SearchHit(val spine: Int, val offset: Int, val snippet: String)

    var searchResults by mutableStateOf<List<SearchHit>>(emptyList())
        private set
    var isSearching by mutableStateOf(false)
        private set
    var lastSearchQuery by mutableStateOf("")
        private set

    // Search runs against a VM-owned native book handle so it also works
    // while an image-only chapter is showing (no reader session then).
    private var searchBookHandle = 0L
    private val searchHandleLock = Any()
    private var searchJob: Job? = null
    @Volatile private var searchToken = 0

    fun searchInBook(query: String) {
        val q = query.trim()
        lastSearchQuery = query
        searchJob?.cancel()
        if (q.isEmpty()) {
            searchToken++
            isSearching = false
            searchResults = emptyList()
            return
        }
        val token = ++searchToken
        isSearching = true
        searchJob = scope.launch(Dispatchers.IO) {
            delay(180)
            if (token != searchToken) return@launch
            val hits = runCatching { searchNative(q) }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                if (token == searchToken) {
                    searchResults = hits
                    isSearching = false
                }
            }
        }
    }

    private fun searchNative(query: String): List<SearchHit> {
        synchronized(searchHandleLock) {
            if (searchBookHandle == 0L) {
                val spineHrefs = Array(document.linearSpineItems.size) { i ->
                    document.getChapterHref(i).orEmpty()
                }
                val baseDir = (document.extractedDir ?: rootUrl).absolutePath
                searchBookHandle = try {
                    if (document.zipPath.isNotBlank()) {
                        NativeEpub.openBook(document.zipPath)
                    } else {
                        NativeEpub.openExternal(
                            baseDir,
                            document.title.orEmpty(),
                            document.author.orEmpty(),
                            document.contentDirectory,
                            spineHrefs,
                        ).also { h ->
                            if (h != 0L) {
                                // Seed virtual/web-source chapter XHTML overrides so search works on them too.
                                for ((spine, html) in document.contentOverride) {
                                    runCatching { NativeEpub.setChapterOverride(h, spine, html) }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                    0L
                }
            }
            val handle = searchBookHandle
            if (handle == 0L) return emptyList()
            val arr = org.json.JSONArray(NativeEpub.search(handle, query, 100))
            return List(arr.length()) { i ->
                val o = arr.optJSONObject(i) ?: org.json.JSONObject()
                SearchHit(
                    spine = o.optInt("spine", -1),
                    offset = o.optInt("offset", 0),
                    snippet = o.optString("snippet", ""),
                )
            }
        }
    }

    private fun closeSearchHandleAsync() {
        searchJob?.cancel()
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            synchronized(searchHandleLock) {
                if (searchBookHandle != 0L) {
                    runCatching { NativeEpub.closeBook(searchBookHandle) }
                    searchBookHandle = 0L
                }
            }
        }
    }

    fun jumpToSearchHit(spine: Int, offset: Int) {
        if (spine != index) {
            scope.launch(Dispatchers.IO) {
                val progress = currentProgressForChapter(spine)
                withContext(Dispatchers.Main) {
                    loadChapter(spine, progress)
                    bridge.send(ReaderCommand.JumpToOffset(spine, offset))
                }
            }
        } else {
            bridge.send(ReaderCommand.JumpToOffset(spine, offset))
        }
    }
    private var ttuSyncExportJob: Job? = null
    var isSyncing by mutableStateOf(false)
        private set
    var inactiveSinceMillis: Long? = null
    /**
     * When the current chapter visit began. History is written once per
     * visit with the measured stay — never per progress tick.
     */
    private var chapterSessionStartMs: Long = 0L

    val bridge = ReaderBridge()
    internal val audioText by lazy { ReaderAudioText(this) }
    val chapterCount = document.spine().items.size

    /** DB identity for this book (null when unregistered); resolved once at open. */
    private var openNovel: Novel? = null

    /**
     * Per-novel direction key (folder else row id, same shape as lookup
     * overrides); null when unregistered. Chosen once in init alongside
     * [openNovel].
     */
    private var novelDirectionKey: String? = null

    /** Japanese tag family (BCP47 + common EPUB `dc:language` spellings). */
    private fun isJapaneseLang(lang: String?): Boolean {
        val base = lang?.trim()?.lowercase()?.substringBefore('-')?.substringBefore('_') ?: return false
        return base == "ja" || base == "jp" || base == "jpn" || base == "japanese"
    }

    /** RTL horizontal language family (BCP47 + common EPUB `dc:language` spellings). */
    private fun isRtlLang(lang: String?): Boolean {
        val base = lang?.trim()?.lowercase()?.substringBefore('-')?.substringBefore('_') ?: return false
        return base == "ar" || base == "ara" || base == "arabic" ||
            base == "he" || base == "iw" || base == "heb" || base == "hebrew" ||
            base == "fa" || base == "fas" || base == "per" || base == "persian" ||
            base == "ur" || base == "urd" || base == "urdu" ||
            base == "yi" || base == "ji" || base == "ps" || base == "sd"
    }

    /**
     * The reader talks to the novel repositories directly (resolved via
     * Injekt). Null standalone, in which case the sidecar is the only store
     * and every DB call below returns early. Declared above `init`, which
     * needs the repos synchronously during construction.
     */
    private val novelRepos: Triple<NovelRepository, NovelChapterRepository, NovelHistoryRepository>? =
        runCatching {
            Triple(
                Injekt.get<NovelRepository>(),
                Injekt.get<NovelChapterRepository>(),
                Injekt.get<NovelHistoryRepository>(),
            )
        }.getOrNull()

    /**
     * Returns true if the current chapter is an image-only page
     */
    val isCurrentChapterImageOnly: Boolean
        get() {
            val spineItem = document.linearSpineItems.getOrNull(index) ?: return false
            return spineItem.type == SpineItemType.IMAGE_ONLY
        }

    /**
     * Gets the image URL for the current chapter if it's image-only
     */
    val currentImageUrl: String?
        get() = document.getImageUrl(index)

    init {
        // Initialize state from settings (blocking first value for initial render)
        runBlocking(Dispatchers.IO) {
            theme = settings.theme.first()
            fontSize = settings.fontSize.first()
            lineHeight = settings.lineHeight.first()
            horizontalPadding = settings.horizontalPadding.first()
            verticalPadding = settings.verticalPadding.first()
            selectedFont = settings.selectedFont.first()
            continuousMode = settings.continuousMode.first()
            customBackgroundColor = settings.customBackgroundColor.first()
            customTextColor = settings.customTextColor.first()
            customThemes = settings.customThemes.first()
            verticalWriting = settings.verticalWriting.first()
            rtlReading = settings.rtlReading.first()
            paragraphSpacing = settings.paragraphSpacing.first()
            avoidPageBreak = settings.avoidPageBreak.first()
            hideFurigana = settings.readerHideFurigana.first()
            tapZonePercent = settings.chapterTapZones.first()
            keepScreenOn = settings.keepScreenOn.first()
            systemLightSepia = settings.systemLightSepia.first()
            einkRefreshOnPageTurn = settings.einkRefreshOnPageTurn.first()
            einkRefreshOnScroll = settings.einkRefreshOnScroll.first()
            einkRefreshDurationMillis = settings.einkRefreshDurationMillis.first()
            einkRefreshDelayMillis = settings.einkRefreshDelayMillis.first()
            einkRefreshPageInterval = settings.einkRefreshPageInterval.first()
            einkRefreshColor = settings.einkRefreshColor.first()
            statisticsAutostartMode = settings.statisticsAutostartMode.first()
            // Explicit id wins, else folder lookup for legacy opens (old
            // backstacks, widgets); null = unregistered, sidecar fallback.
            openNovel = openNovelId?.let { id ->
                runCatching { novelRepos?.first?.getNovelById(id) }.getOrNull()
            } ?: runCatching { novelRepos?.first?.getNovelByLocalFolder(rootUrl.name) }.getOrNull()
            // File-backed EPUBs (both Local source and NovelFileSource / OPDS
            // downloaded volumes) read directly from disk rather than streaming
            // chapters through an online source.
            val isFileBackedEpub = document.extractedDir != null || document.zipPath.isNotBlank()
            isLocalBook = isFileBackedEpub ||
                (openNovel?.let { it.isLocal || it.source == Novel.LOCAL_SOURCE_ID }
                    ?: try {
                        BookStorage.loadMetadata(rootUrl)?.novelSourceId == null
                    } catch (_: Exception) {
                        true
                    })
            // Per-novel direction: stored per-novel value wins; first
            // open with a known language infers (ja → vertical, else
            // horizontal) and stores it; unknown language keeps the global
            // pref.
            novelDirectionKey = openNovel?.let { novel ->
                novel.localFolder?.takeIf { it.isNotBlank() } ?: novel.id.toString()
            }
            val storedDirection = novelDirectionKey
                ?.let { key -> runCatching { settings.verticalWritingFor(key).first() }.getOrNull() }
            val resolvedLang = openNovel?.lang
                ?: runCatching { BookStorage.loadMetadata(rootUrl)?.lang }.getOrNull()
            verticalWriting = storedDirection ?: run {
                if (resolvedLang.isNullOrBlank()) {
                    settings.verticalWriting.first()
                } else {
                    isJapaneseLang(resolvedLang).also { inferred ->
                        novelDirectionKey?.let { key ->
                            runCatching { settings.setVerticalWritingFor(key, inferred) }
                        }
                    }
                }
            }
            val storedRtl = novelDirectionKey
                ?.let { key -> runCatching { settings.rtlReadingFor(key).first() }.getOrNull() }
            rtlReading = storedRtl ?: run {
                if (resolvedLang.isNullOrBlank()) {
                    settings.rtlReading.first()
                } else {
                    isRtlLang(resolvedLang).also { inferred ->
                        novelDirectionKey?.let { key ->
                            runCatching { settings.setRtlReadingFor(key, inferred) }
                        }
                    }
                }
            }

            val dbChapters = openNovel?.let { novel ->
                runCatching { novelRepos?.second?.getChaptersByNovelId(novel.id)?.sortedBy { it.chapterNumber } }.getOrNull()
            }.orEmpty()
            val volumeRow = when {
                openVolumeChapterId != null -> dbChapters.firstOrNull { it.id == openVolumeChapterId }
                    ?: runCatching { novelRepos?.second?.getChapterById(openVolumeChapterId) }.getOrNull()
                dbChapters.any { chimahon.novel.source.NovelLocalSource.isVolumeChapterUrl(it.url) } -> {
                    val latestHistoryId = openNovel?.id?.let { id ->
                        runCatching { novelRepos?.third?.getLatestHistoryByNovelId(id)?.chapterId }.getOrNull()
                    }
                    dbChapters.firstOrNull { it.id == latestHistoryId } ?: dbChapters.firstOrNull()
                }
                else -> null
            }
            if (volumeRow != null) {
                resolvedVolumeChapterId = volumeRow.id
                val volHistory = runCatching { novelRepos?.third?.getHistoryByChapterId(volumeRow.id) }.getOrNull()
                index = volumeRow.spineIndex.coerceIn(0, (chapterCount - 1).coerceAtLeast(0))
                currentProgress = volumeRow.progress.coerceIn(0.0, 1.0)
                totalExploredCharCount = volumeRow.lastPageRead.toInt()
                bookmarkLastModified = volHistory?.lastRead ?: 0L
            } else if (openChapterIndex != null && dbChapters.isNotEmpty()) {
                // Explicit open target (detail/history tap): DB position,
                // manga `last_page_read` parity — never a sidecar round-trip.
                index = openChapterIndex.coerceIn(0, dbChapters.size - 1)
                val target = dbChapters[index]
                currentProgress = target.progress.coerceIn(0.0, 1.0)
                // Seeded, not exact: first persist recomputes the true total from
                // prefix sums, same as every chapter turn.
                totalExploredCharCount = 0
                val sidecarBookmark = BookStorage.loadBookmark(rootUrl)
                bookmarkLastModified = sidecarBookmark?.lastModified ?: 0L
            } else {
                // No explicit target: DB resume (or start at zero). The sidecar
                // survives only for unregistered books.
                val bookmark = dbResumeBookmark() ?: BookStorage.loadBookmark(rootUrl)
                index = bookmark?.chapterIndex ?: 0
                currentProgress = bookmark?.progress ?: 0.0
                totalExploredCharCount = bookmark?.characterCount ?: 0
                bookmarkLastModified = bookmark?.lastModified ?: 0L
            }
        }
        lastSavedChapterIndex = index
        lastSavedProgress = currentProgress
        lastSavedCharacterCount = totalExploredCharCount
        needsInitialCharBaseline = openChapterIndex != null ||
            (totalExploredCharCount == 0 && (index > 0 || currentProgress > 0.0))

        // Highlights (DB row id when registered; sidecar otherwise).
        scope.launch(Dispatchers.IO) {
            val novelId = openNovel?.id
            val repo = highlightRepository
            if (novelId != null && repo != null) {
                val loaded = runCatching { repo.getByNovelId(novelId) }.getOrNull().orEmpty()
                highlights = loaded
                bridge.send(ReaderCommand.SetHighlights(loaded))
                repo.subscribeByNovelId(novelId).collect { list ->
                    highlights = list
                    bridge.send(ReaderCommand.SetHighlights(list))
                }
            } else {
                val loaded = runCatching { BookStorage.loadHighlights(rootUrl) }.getOrNull().orEmpty()
                highlights = loaded
                bridge.send(ReaderCommand.SetHighlights(loaded))
            }
        }

        val stats = runBlocking(Dispatchers.IO) { loadPersistedStatistics() }
        if (stats != null) {
            fullStatistics.addAll(stats)

            // Migration: Heuristic to detect milliseconds stored as seconds
            val migrated = fullStatistics.map {
                val speed = if (it.readingTime > 0) (it.charactersRead / it.readingTime * 3600) else 10000.0
                if (speed < 500.0 && it.readingTime > 0) {
                    Log.i("ReaderViewModel", "TTSU-STATS: Migrating entry '${it.dateKey}' from MS to Seconds (Speed: $speed)")
                    it.copy(readingTime = it.readingTime / 1000.0)
                } else {
                    it
                }
            }
            fullStatistics.clear()
            // Deduplicate: keep the entry with the latest lastStatisticModified per dateKey
            val deduplicated = migrated.groupBy { it.dateKey }.mapValues { (_, entries) ->
                entries.maxBy { it.lastStatisticModified }
            }.values.toList()
            fullStatistics.addAll(deduplicated)
        }

        statisticsTracker = ReaderStatisticsTracker(
            title = document.title ?: "Unknown",
            initialStatistics = fullStatistics,
            enabled = true,
        )

        if (statisticsAutostartMode == StatisticsAutostartMode.ON) {
            statisticsTracker.start(totalExploredCharCount)
        }

        scope.launch {
            while (true) {
                delay(1000)
                if (!trackingLocked && !appBackgrounded) {
                    statisticsTracker.update(totalExploredCharCount)
                }
                if (System.currentTimeMillis() - lastPersistTimeMs >= 60000L) {
                    lastPersistTimeMs = System.currentTimeMillis()
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) { persistToDisk() }
                }
            }
        }

        // TTU periodic auto-sync (position is flushed to disk first).
        scope.launch(Dispatchers.IO) {
            val sync = ttuSyncManager
            while (sync != null) {
                delay(sync.autoSyncIntervalMins.coerceAtLeast(1) * 60 * 1000L)
                if (!incognitoMode && sync.isEnabled && sync.autoSyncPeriodic && !trackingLocked && !appBackgrounded) {
                    runCatching { persistChapterRow(index, currentProgress, totalExploredCharCount) }
                    runCatching { sync.syncBook(ttuBookRef()) }
                }
            }
        }

        // Virtual books have no files to walk: counts arrive per fill below.
        // Prefix sums stay in memory only (derived data, never persisted).
        if (document.extractedDir != null || document.zipPath.isNotBlank()) {
            scope.launch(Dispatchers.IO) {
                val next = HashMap<Int, Int>(document.linearSpineItems.size + 1)
                var runningTotal = 0
                for (i in 0 until document.linearSpineItems.size) {
                    next[i] = runningTotal
                    runningTotal += document.getChapterCharacters(i)
                }
                next[document.linearSpineItems.size] = runningTotal
                val volChapterId = resolvedVolumeChapterId
                if (runningTotal > 0 && volChapterId != null) {
                    runCatching {
                        val repo = novelRepos?.second
                        val current = repo?.getChapterById(volChapterId)
                        if (current != null && current.totalCharacters != runningTotal.toLong()) {
                            repo.update(
                                NovelChapterUpdate(
                                    id = volChapterId,
                                    totalCharacters = runningTotal.toLong(),
                                ),
                            )
                        }
                    }
                }
                withContext(Dispatchers.Main) {
                    accumulatedCharCounts.putAll(next)
                    if (needsInitialCharBaseline) {
                        val resolved = calculateExploredCharCount(currentProgress)
                        totalExploredCharCount = resolved
                        statisticsTracker.syncBaseline(resolved)
                        needsInitialCharBaseline = false
                    }
                }
            }
        }

        // Initial chapter: kicked by the host via startInitialChapter().

        // Start collecting updates from settings flow in the background
        scope.launch {
            settings.theme.collect { theme = it }
        }
        scope.launch {
            settings.fontSize.collect { fontSize = it }
        }
        scope.launch {
            settings.lineHeight.collect { lineHeight = it }
        }
        scope.launch {
            settings.horizontalPadding.collect { horizontalPadding = it }
        }
        scope.launch {
            settings.verticalPadding.collect { verticalPadding = it }
        }
        scope.launch {
            settings.selectedFont.collect { selectedFont = it }
        }
        scope.launch {
            settings.continuousMode.collect { continuousMode = it }
        }
        scope.launch {
            settings.customBackgroundColor.collect { customBackgroundColor = it }
        }
        scope.launch {
            settings.customTextColor.collect { customTextColor = it }
        }
        scope.launch {
            settings.customThemes.collect { customThemes = it }
        }
        scope.launch {
            // Per-novel direction wins when this open resolved one;
            // unregistered opens track the global pref as before.
            val key = novelDirectionKey
            if (key != null) {
                settings.verticalWritingFor(key).collect { verticalWriting = it ?: verticalWriting }
            } else {
                settings.verticalWriting.collect { verticalWriting = it }
            }
        }
        scope.launch {
            val key = novelDirectionKey
            if (key != null) {
                settings.rtlReadingFor(key).collect { rtlReading = it ?: rtlReading }
            } else {
                settings.rtlReading.collect { rtlReading = it }
            }
        }
        scope.launch {
            settings.characterSpacing.collect { characterSpacing = it }
        }
        scope.launch {
            settings.paragraphSpacing.collect { paragraphSpacing = it }
        }
        scope.launch {
            settings.avoidPageBreak.collect { avoidPageBreak = it }
        }
        scope.launch {
            settings.readerHideFurigana.collect { hideFurigana = it }
        }
        scope.launch {
            settings.chapterTapZones.collect { tapZonePercent = it }
        }
        scope.launch {
            settings.tapHudZone.collect { tapHudZone = it }
        }
        scope.launch {
            settings.invertTapZones.collect { invertTapZones = it }
        }
        scope.launch {
            settings.showPageNumber.collect { showPageNumber = it }
        }
        scope.launch {
            settings.progressFormat.collect { progressFormat = it }
        }
        scope.launch {
            settings.showProgressPercentage.collect { showProgressPercentage = it }
        }
        scope.launch {
            settings.showProgressSpeed.collect { showProgressSpeed = it }
        }
        scope.launch {
            settings.showProgressTimeLeft.collect { showProgressTimeLeft = it }
        }
        scope.launch {
            settings.justifyText.collect { justifyText = it }
        }
        scope.launch {
            settings.layoutAdvanced.collect { layoutAdvanced = it }
        }
        scope.launch {
            settings.keepScreenOn.collect { keepScreenOn = it }
        }
        scope.launch {
            settings.systemLightSepia.collect { systemLightSepia = it }
        }
        scope.launch {
            settings.einkRefreshOnPageTurn.collect { einkRefreshOnPageTurn = it }
        }
        scope.launch {
            settings.einkRefreshOnScroll.collect { einkRefreshOnScroll = it }
        }
        scope.launch {
            settings.einkRefreshDurationMillis.collect { einkRefreshDurationMillis = it }
        }
        scope.launch {
            settings.einkRefreshDelayMillis.collect { einkRefreshDelayMillis = it }
        }
        scope.launch {
            settings.einkRefreshPageInterval.collect { einkRefreshPageInterval = it }
        }
        scope.launch {
            settings.einkRefreshColor.collect { einkRefreshColor = it }
        }
        scope.launch {
            settings.chapterCacheSizeMb.collect { chapterCacheSizeMb = it }
        }
        scope.launch {
            settings.statisticsAutostartMode.collect { statisticsAutostartMode = it }
        }
    }

    fun updateTheme(value: Theme) = scope.launch { settings.setTheme(value) }
    fun updateFontSize(value: Double) = scope.launch { settings.setFontSize(value) }
    fun updateLineHeight(value: Double) = scope.launch { settings.setLineHeight(value) }
    fun updateHorizontalPadding(value: Double) = scope.launch { settings.setHorizontalPadding(value) }
    fun updateVerticalPadding(value: Double) = scope.launch { settings.setVerticalPadding(value) }
    fun updateSelectedFont(value: String) = scope.launch { settings.setSelectedFont(value) }
    fun updateContinuousMode(value: Boolean) = scope.launch { settings.setContinuousMode(value) }
    fun updateCustomBackgroundColor(value: Int) = scope.launch { settings.setCustomBackgroundColor(value) }
    fun updateCustomTextColor(value: Int) = scope.launch { settings.setCustomTextColor(value) }
    fun applyCustomTheme(value: CustomReaderTheme) = scope.launch { settings.setCustomTheme(value) }
    fun addCustomTheme(value: CustomReaderTheme) = scope.launch { settings.addCustomTheme(value) }
    fun deleteCustomTheme(value: CustomReaderTheme) = scope.launch { settings.deleteCustomTheme(value) }
    fun renameCustomTheme(value: CustomReaderTheme, newName: String) = scope.launch { settings.renameCustomTheme(value, newName) }
    fun updateVerticalWriting(value: Boolean) = scope.launch {
        // Per-novel when this open resolved one; the global settings
        // screen keeps writing the global key through the same call shape.
        val key = novelDirectionKey
        if (key != null) {
            settings.setVerticalWritingFor(key, value)
            if (value) settings.setRtlReadingFor(key, false)
        } else {
            settings.setVerticalWriting(value)
            if (value) settings.setRtlReading(false)
        }
    }
    fun updateRtlReading(value: Boolean) = scope.launch {
        val key = novelDirectionKey
        if (key != null) {
            if (value) settings.setVerticalWritingFor(key, false)
            settings.setRtlReadingFor(key, value)
        } else {
            if (value) settings.setVerticalWriting(false)
            settings.setRtlReading(value)
        }
    }
    fun updateJustifyText(value: Boolean) = scope.launch { settings.setJustifyText(value) }
    fun updateAvoidPageBreak(value: Boolean) = scope.launch { settings.setAvoidPageBreak(value) }
    fun updateHideFurigana(value: Boolean) = scope.launch { settings.setReaderHideFurigana(value) }
    fun updateCharacterSpacing(value: Double) = scope.launch { settings.setCharacterSpacing(value) }
    fun updateParagraphSpacing(value: Double) = scope.launch { settings.setParagraphSpacing(value) }
    fun updateLayoutAdvanced(value: Boolean) = scope.launch { settings.setLayoutAdvanced(value) }
    fun updateTapZonePercent(value: Int) = scope.launch { settings.setChapterTapZones(value) }
    fun updateTapHudZone(value: chimahon.novel.data.NovelTapHudZone) = scope.launch { settings.setTapHudZone(value) }
    fun updateInvertTapZones(value: Boolean) = scope.launch { settings.setInvertTapZones(value) }
    fun updateShowPageNumber(value: Boolean) = scope.launch { settings.setShowPageNumber(value) }
    fun updateProgressFormat(value: chimahon.novel.data.NovelProgressFormat) = scope.launch { settings.setProgressFormat(value) }
    fun updateShowProgressPercentage(value: Boolean) = scope.launch { settings.setShowProgressPercentage(value) }
    fun updateShowProgressSpeed(value: Boolean) = scope.launch { settings.setShowProgressSpeed(value) }
    fun updateShowProgressTimeLeft(value: Boolean) = scope.launch { settings.setShowProgressTimeLeft(value) }
    fun updateKeepScreenOn(value: Boolean) = scope.launch { settings.setKeepScreenOn(value) }
    fun updateSystemLightSepia(value: Boolean) = scope.launch { settings.setSystemLightSepia(value) }
    fun updateEinkRefreshOnPageTurn(value: Boolean) = scope.launch { settings.setEinkRefreshOnPageTurn(value) }

    fun updateEinkRefreshOnScroll(value: Boolean) = scope.launch { settings.setEinkRefreshOnScroll(value) }
    fun updateEinkRefreshDurationMillis(value: Int) = scope.launch { settings.setEinkRefreshDurationMillis(value) }
    fun updateEinkRefreshDelayMillis(value: Int) = scope.launch { settings.setEinkRefreshDelayMillis(value) }
    fun updateEinkRefreshPageInterval(value: Int) = scope.launch { settings.setEinkRefreshPageInterval(value) }
    fun updateEinkRefreshColor(value: String) = scope.launch { settings.setEinkRefreshColor(value) }
    fun updateChapterCacheSizeMb(value: Int) = scope.launch { settings.setChapterCacheSizeMb(value) }
    fun updateStatisticsAutostartMode(value: StatisticsAutostartMode) = scope.launch { settings.setStatisticsAutostartMode(value) }

    fun onPageTurned() {
        if (statisticsAutostartMode == StatisticsAutostartMode.PAGETURN) {
            statisticsTracker.startForPageTurnIfNeeded(totalExploredCharCount)
        }
    }

    fun getReaderSettings(context: Context): ReaderSettings {
        val fontUrl = if (FontManager.isCustomFont(context, selectedFont)) {
            FontManager.getFontUri(context, selectedFont)
        } else {
            null
        }

        val (bg, txt) = when (theme) {
            Theme.LIGHT -> 0xFFFFFFFF.toInt() to 0xFF000000.toInt()
            Theme.DARK -> 0xFF121212.toInt() to 0xFFE0E0E0.toInt()
            Theme.SEPIA -> 0xFFF2E2C9.toInt() to 0xFF3C2C1C.toInt()
            Theme.PURE_BLACK -> 0xFF000000.toInt() to 0xFFE0E0E0.toInt()
            Theme.CUSTOM -> customBackgroundColor to customTextColor
            Theme.SYSTEM -> {
                val isDark = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
                if (isDark) {
                    if (systemLightSepia) {
                        0xFF1C140C.toInt() to 0xFFF2E2C9.toInt() // Inverted Sepia
                    } else {
                        0xFF121212.toInt() to 0xFFE0E0E0.toInt()
                    }
                } else {
                    if (systemLightSepia) {
                        0xFFF2E2C9.toInt() to 0xFF3C2C1C.toInt() // Sepia
                    } else {
                        0xFFFFFFFF.toInt() to 0xFF000000.toInt()
                    }
                }
            }
        }

        return ReaderSettings(
            fontSize = fontSize,
            lineHeight = lineHeight,
            characterSpacing = characterSpacing,
            paragraphSpacing = paragraphSpacing,
            horizontalPadding = horizontalPadding,
            verticalPadding = verticalPadding,
            selectedFont = selectedFont,
            fontUrl = fontUrl?.toString(),
            theme = theme.name.lowercase(),
            backgroundColor = bg,
            textColor = txt,
            verticalWriting = verticalWriting,
            rtlReading = rtlReading,
            justifyText = justifyText,
            avoidPageBreak = avoidPageBreak,
            hideFurigana = hideFurigana,
            layoutAdvanced = layoutAdvanced,
            tapZonePercent = tapZonePercent,
            tapHudZone = tapHudZone,
            invertTapZones = invertTapZones,
            continuousMode = continuousMode,
        )
    }

    fun getCurrentChapterTitle(): String? {
        return getChapterTitle(index)
    }

    fun getChapterTitle(chapterIndex: Int): String? {
        if (!isLocalBook) {
            document.tableOfContents.getOrNull(chapterIndex)?.label?.let { return it }
            val href = document.getChapterHref(chapterIndex) ?: return null
            return href.substringAfterLast("/").substringBefore(".")
        }
        val href = document.getChapterHref(chapterIndex) ?: return null
        // Exact normalized path / spine match first so p-1.xhtml never matches p-10.xhtml.
        val tocLabel = findTocLabel(document.tableOfContents, href, chapterIndex)
        if (tocLabel != null) return tocLabel
        // Fallback to file name without path
        return href.substringAfterLast("/").substringBefore(".")
    }

    private fun normalizeSpinePath(raw: String): String {
        val withoutFragment = raw.substringBefore('#').substringBefore('?').removePrefix("file://")
        val decoded = runCatching {
            java.net.URLDecoder.decode(withoutFragment.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(withoutFragment).replace('\\', '/')
        val stack = ArrayDeque<String>()
        for (seg in decoded.split('/')) {
            when {
                seg.isEmpty() || seg == "." -> Unit
                seg == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(seg)
            }
        }
        return stack.joinToString("/")
    }

    private fun normalizeHref(raw: String): String = normalizeSpinePath(raw)

    private fun findTocLabel(
        toc: List<chimahon.novel.data.epub.TocEntry>,
        href: String,
        chapterIndex: Int,
    ): String? {
        val targetPath = normalizeHref(href)
        val targetFile = targetPath.substringAfterLast('/')
        var fileMatch: String? = null
        var spineMatch: String? = null
        var bestPrecedingSpine = -1
        var bestPrecedingLabel: String? = null

        fun scan(entries: List<chimahon.novel.data.epub.TocEntry>): String? {
            for (entry in entries) {
                val entryHref = entry.href
                if (entryHref != null) {
                    val entryPath = normalizeHref(entryHref)
                    if (entryPath.equals(targetPath, ignoreCase = true) ||
                        targetPath.endsWith("/$entryPath", ignoreCase = true) ||
                        entryPath.endsWith("/$targetPath", ignoreCase = true)
                    ) {
                        return entry.label
                    }
                    if (fileMatch == null && entryPath.substringAfterLast('/').equals(targetFile, ignoreCase = true)) {
                        fileMatch = entry.label
                    }
                    val entrySpine = getSpineIndexForHref(entryHref)
                    if (entrySpine != null) {
                        if (spineMatch == null && entrySpine == chapterIndex) {
                            spineMatch = entry.label
                        }
                        if (entrySpine <= chapterIndex && entrySpine >= bestPrecedingSpine) {
                            bestPrecedingSpine = entrySpine
                            bestPrecedingLabel = entry.label
                        }
                    }
                }
                scan(entry.children)?.let { return it }
            }
            return null
        }

        // Fall back to the nearest preceding TOC entry for multi-file chapters
        // (e.g. p-003.xhtml belonging to a chapter whose TOC entry starts at p-001.xhtml).
        return scan(toc) ?: fileMatch ?: spineMatch ?: bestPrecedingLabel
    }

    fun getFlattenedToc(): List<chimahon.novel.data.epub.TocEntry> {
        val flat = mutableListOf<chimahon.novel.data.epub.TocEntry>()
        fun flatten(entries: List<chimahon.novel.data.epub.TocEntry>, depth: Int = 0) {
            for (e in entries) {
                // Add depth indentation to label if it's nested
                val indent = "  ".repeat(depth)
                flat.add(e.copy(label = "$indent${e.label}"))
                flatten(e.children, depth + 1)
            }
        }
        flatten(document.tableOfContents)
        return flat
    }

    fun getSpineIndexForHref(href: String): Int? {
        val target = normalizeSpinePath(href)
        if (target.isEmpty()) return null
        val targetFile = target.substringAfterLast('/')
        var suffixMatch: Int? = null
        var basenameMatch: Int? = null

        for (i in 0 until document.linearSpineItems.size) {
            val rawChapter = document.getChapterHref(i) ?: continue
            val chapterPath = normalizeSpinePath(rawChapter)
            if (chapterPath == target) return i
            if (suffixMatch == null &&
                (chapterPath.endsWith("/$target") || target.endsWith("/$chapterPath"))
            ) {
                suffixMatch = i
            }
            if (basenameMatch == null && chapterPath.substringAfterLast('/') == targetFile) {
                basenameMatch = i
            }
        }
        return suffixMatch ?: basenameMatch
    }

    fun saveBookmark(progress: Double, updateTracker: Boolean = true, force: Boolean = false) {
        // Unclamped/NaN fractions (JS edge cases) must never reach the sidecar,
        // stats, or DB — the writer side already guards, this guards the reader.
        if (!progress.isFinite()) return
        val safeProgress = progress.coerceIn(0.0, 1.0)
        currentProgress = safeProgress
        bridge.updateProgress(safeProgress)
        persistBookmark(safeProgress, force)
        if (updateTracker && !trackingLocked && !appBackgrounded) {
            statisticsTracker.update(totalExploredCharCount)
        }
        // No per-tick stats flush: the 60s loop + flushReaderState cover durability.
    }

    fun flushReaderState() {
        closeSearchHandleAsync()
        if (incognitoMode) return
        if (progressChangedInSession) {
            persistBookmark(currentProgress, force = true)
        }
        if (!trackingLocked && !appBackgrounded) {
            statisticsTracker.update(totalExploredCharCount)
        }
        // Leaving (background/dispose/close): close the chapter visit like a
        // turn — synchronously. On dispose the composition scope is already
        // dying, so the fire-and-forget launches used mid-session would die
        // with it; a session with no chapter turn would otherwise save
        // nothing (no history row at all).
        val exitedIndex = index
        val now = System.currentTimeMillis()
        val started = chapterSessionStartMs
        chapterSessionStartMs = now
        val durationMs = if (started > 0L) (now - started).coerceAtLeast(0L) else 0L
        val stats = statisticsTracker.statisticsForPersistence()
        runCatching { BookStorage.saveStatistics(stats, rootUrl) }
        runBlocking(Dispatchers.IO) {
            if (progressChangedInSession) {
                runCatching { persistChapterRow(exitedIndex, currentProgress, totalExploredCharCount) }
                    .onFailure { Log.w("NovelReader", "close chapter persist failed", it) }
                runCatching { persistHistoryVisit(exitedIndex, durationMs) }
                    .onFailure { Log.w("NovelReader", "close history persist failed", it) }
            }
            runCatching { flushStatsToDb(stats) }
                .onFailure { Log.w("NovelReader", "close stats persist failed", it) }
        }
    }

    // TTU sync entry points.

    private fun ttuBookRef(): TtuBookRef {
        val folder = rootUrl.name
        return TtuBookRef(folder, document.title ?: folder)
    }

    /** Import-only sync after returning from background (activity-gated). */
    fun syncAfterForeground() {
        if (incognitoMode) return
        val sync = ttuSyncManager?.takeIf { it.isEnabled && it.autoSyncEnabled } ?: return
        if (isSyncing) return
        isSyncing = true
        scope.launch(Dispatchers.IO) {
            try {
                val result = sync.syncBook(ttuBookRef(), importOnly = true)
                if (result is SyncResult.Imported) {
                    reseedFromStorage()
                    reloadCurrentChapter()
                }
            } catch (e: Exception) {
                Log.w("NovelReader", "foreground sync failed", e)
            } finally {
                isSyncing = false
            }
        }
    }

    /** Export-on-close: persist position first, then push. */
    fun flushSyncExport() {
        if (incognitoMode) return
        val sync = ttuSyncManager ?: return
        if (!sync.isEnabled || !sync.autoSyncOnClose) return
        if (totalExploredCharCount <= 0 && currentProgress <= 0.0 && index == 0) return
        if (!progressChangedInSession) return
        ttuSyncExportJob?.cancel()
        ttuSyncExportJob = scope.launch(Dispatchers.IO) {
            runCatching { persistChapterRow(index, currentProgress, totalExploredCharCount) }
            runCatching { sync.syncBook(ttuBookRef()) }
                .onFailure { Log.w("NovelReader", "close sync export failed", it) }
        }
    }

    private suspend fun loadPersistedStatistics(): List<Statistics>? {
        val novel = openNovel
        if (novel != null) {
            val dbStats = ttuStatsRepository?.let { repo ->
                runCatching { repo.getByNovelId(novel.id) }.getOrNull()
                    ?.map {
                        Statistics(
                            title = document.title ?: "Unknown",
                            dateKey = it.dateKey,
                            charactersRead = it.charactersRead,
                            readingTime = it.readingTime,
                            minReadingSpeed = it.minReadingSpeed,
                            altMinReadingSpeed = it.altMinReadingSpeed,
                            lastReadingSpeed = it.lastReadingSpeed,
                            maxReadingSpeed = it.maxReadingSpeed,
                            completedBook = it.completedBook,
                        )
                    }
            }
            if (!dbStats.isNullOrEmpty()) return dbStats
        }
        return BookStorage.loadStatistics(rootUrl)
    }

    /** Re-seeds position + statistics views from durable storage after an import. */
    private suspend fun reseedFromStorage() {
        val bookmark = withContext(Dispatchers.IO) {
            dbResumeBookmark() ?: BookStorage.loadBookmark(rootUrl)
        }
        if (bookmark != null) {
            index = bookmark.chapterIndex.coerceIn(0, (chapterCount - 1).coerceAtLeast(0))
            currentProgress = bookmark.progress.coerceIn(0.0, 1.0)
            totalExploredCharCount = bookmark.characterCount
            bookmarkLastModified = bookmark.lastModified ?: 0L
            progressChangedInSession = false
            lastSavedChapterIndex = index
            lastSavedProgress = currentProgress
            lastSavedCharacterCount = totalExploredCharCount
            statisticsTracker.resetBaseline(totalExploredCharCount)
            bridge.updateProgress(currentProgress)
        }
        val history = withContext(Dispatchers.IO) { loadPersistedStatistics() }
        history?.let { statisticsTracker.replaceHistory(it) }
    }

    /** Re-renders the current chapter at the (possibly imported) position. */
    private fun reloadCurrentChapter() {
        scope.launch {
            runCatching {
                val html = loadChapterContent(index)
                document.contentOverride[index] = html
                withContext(Dispatchers.IO) { refreshAccumulatedCounts() }
                sendChapter(html)
            }.onFailure { Log.w("NovelReader", "reload after sync import failed", it) }
        }
    }

    /** Chapter content (downloads/cache/network); null standalone → files. */
    private val chapterLoader by lazy {
        runCatching { Injekt.get<NovelChapterLoader>() }.getOrNull()
    }

    /**
     * Manga-path identity: open book -> DB novel + number-ordered chapter ids.
     * The init-threaded row wins; legacy metadata/location fallbacks cover
     * unregistered opens. Fresh resolve per call so mid-session list edits
     * can't silently shift indices onto the wrong chapter.
     */
    private suspend fun resolveOwnNovelChapters(): Pair<Long, List<Long>>? {
        val repos = novelRepos ?: return null
        openNovel?.let { novel ->
            val chapterIds = repos.second.getChaptersByNovelId(novel.id)
                .sortedBy { it.chapterNumber }
                .map { it.id }
            return novel.id to chapterIds
        }
        val metadata = try {
            BookStorage.loadMetadata(rootUrl)
        } catch (_: Exception) {
            null
        }
        val sourceId = metadata?.novelSourceId
        val novelUrl = metadata?.novelUrl
        val maybeNovel = if (sourceId != null && novelUrl != null) {
            repos.first.getNovelByUrlAndSourceId(novelUrl, sourceId)
        } else if (!rootUrl.name.startsWith("src_")) {
            // Local homes resolve like source rows (manga-local parity);
            // "local://" is the NovelLocalSource URL scheme.
            repos.first.getNovelByUrlAndSourceId("local://${rootUrl.name}", Novel.LOCAL_SOURCE_ID)
        } else {
            null
        }
        val dbNovel = maybeNovel ?: return null
        // chapterNumber order: bookmark indices are written against the
        // number-sorted spine everywhere (open, sync, bridge, loader).
        val chapterIds = repos.second.getChaptersByNovelId(dbNovel.id)
            .sortedBy { it.chapterNumber }
            .map { it.id }
        return dbNovel.id to chapterIds
    }

    /** Manga per-page `updateChapter`: chapter row only, never history. */
    private suspend fun persistChapterRow(chapterIndex: Int, progress: Double, characterCount: Int) {
        if (incognitoMode) return
        val repos = novelRepos ?: return
        val volChapterId = resolvedVolumeChapterId
        if (volChapterId != null) {
            val chapter = repos.second.getChapterById(volChapterId) ?: return
            val safeProgress = if (progress.isFinite()) progress.coerceIn(0.0, 1.0) else chapter.progress
            val isLastSpine = chapterIndex >= (chapterCount - 1).coerceAtLeast(0)
            val markRead = isLastSpine && safeProgress.isNovelReadComplete() && !chapter.read
            val newCharCount = max(characterCount.toLong(), chapter.lastPageRead)
            val bookChars = totalCharacters.toLong().takeIf { it > 0L }
            val charsChanged = bookChars != null && bookChars != chapter.totalCharacters
            if (markRead || newCharCount != chapter.lastPageRead || safeProgress != chapter.progress ||
                chapterIndex != chapter.spineIndex || charsChanged
            ) {
                repos.second.update(
                    NovelChapterUpdate(
                        id = chapter.id,
                        read = if (markRead) true else null,
                        lastPageRead = newCharCount,
                        progress = safeProgress,
                        spineIndex = chapterIndex,
                        totalCharacters = if (charsChanged) bookChars else null,
                    ),
                )
                triggerNovelSync(markRead)
            }
            return
        }
        val chapterId = resolveOwnNovelChapters()?.second?.getOrNull(chapterIndex) ?: return
        if (progress.isNovelReadComplete() || characterCount > 0) {
            val chapter = repos.second.getChapterById(chapterId) ?: return
            val markRead = progress.isNovelReadComplete() && !chapter.read
            val newCharCount = max(characterCount.toLong(), chapter.lastPageRead)
            val safeProgress = if (progress.isFinite()) progress.coerceIn(0.0, 1.0) else chapter.progress
            if (markRead || newCharCount != chapter.lastPageRead || safeProgress != chapter.progress) {
                repos.second.update(
                    NovelChapterUpdate(
                        id = chapter.id,
                        read = if (markRead) true else null,
                        lastPageRead = newCharCount,
                        progress = safeProgress,
                    ),
                )
                triggerNovelSync(markRead)
            }
        }
    }

    private fun triggerNovelSync(chapterFinished: Boolean) {
        val syncPreferences = runCatching { Injekt.get<eu.kanade.domain.sync.SyncPreferences>() }.getOrNull() ?: return
        if (!syncPreferences.isSyncEnabled()) return
        val triggers = syncPreferences.getSyncTriggerOptions()
        if (chapterFinished && triggers.syncOnChapterRead) {
            if (eu.kanade.tachiyomi.data.sync.SyncManager.SyncService.fromInt(syncPreferences.syncService().get()) ==
                eu.kanade.tachiyomi.data.sync.SyncManager.SyncService.GOOGLE_DRIVE
            ) {
                runCatching { Injekt.get<chimahon.sync.drive.DriveSyncDebouncer>() }.getOrNull()
                    ?.scheduleSync(delayMs = 1_500L)
            } else {
                eu.kanade.tachiyomi.data.sync.SyncDataJob.startNow(Injekt.get<android.app.Application>())
            }
        } else if (triggers.syncOnPageChange) {
            runCatching { Injekt.get<chimahon.sync.drive.DriveSyncDebouncer>() }.getOrNull()
                ?.scheduleSync(delayMs = chimahon.sync.drive.DriveSyncDebouncer.PAGE_TURN_DEBOUNCE_MS)
        }
    }

    fun triggerSyncOnReaderExit(context: Context) {
        if (incognitoMode) return
        val syncPreferences = runCatching { Injekt.get<eu.kanade.domain.sync.SyncPreferences>() }.getOrNull() ?: return
        if (!syncPreferences.isSyncEnabled()) return
        if (syncPreferences.getSyncTriggerOptions().syncOnReaderExit) {
            eu.kanade.tachiyomi.data.sync.SyncDataJob.startNow(context.applicationContext)
        }
    }

    /** Manga per-visit `updateHistory`: when + how-long only, never position. */
    private suspend fun persistHistoryVisit(chapterIndex: Int, durationMs: Long) {
        if (incognitoMode) return
        val repos = novelRepos ?: return
        val chapterId = resolvedVolumeChapterId
            ?: resolveOwnNovelChapters()?.second?.getOrNull(chapterIndex)
            ?: return
        repos.third.upsertHistory(
            chapterId = chapterId,
            lastRead = System.currentTimeMillis(),
            timeRead = maxOf(0L, durationMs),
        )
    }

    /**
     * Ends the visit for [exitedIndex] with its measured stay, manga
     * `updateHistory` parity: single history row per visit, skipped when the
     * stay is zero. Timing restarts so a later return measures fresh.
     */
    private fun endChapterSession(exitedIndex: Int) {
        val now = System.currentTimeMillis()
        val started = chapterSessionStartMs
        chapterSessionStartMs = now
        if (started <= 0L) return
        val durationMs = now - started
        if (durationMs <= 0) return
        scope.launch(Dispatchers.IO) {
            runCatching { persistHistoryVisit(exitedIndex, durationMs) }
                .onFailure { Log.w("NovelReader", "history visit failed", it) }
        }
    }

    /** Routes page turns through the active chapter transition if one is showing. */
    fun paginate(forward: Boolean) {
        if (chapterTransition != null) {
            onChapterEdge(if (forward) NovelTurnDirection.NEXT else NovelTurnDirection.PREV)
        } else {
            bridge.paginate(forward)
        }
    }

    /**
     * User-initiated turn past a chapter edge (swipe, tap zone, keys). Shows
     * the between-chapters transition instead of jumping silently, unless
     * the shared pref is off — then it navigates directly. Local books always
     * navigate directly (content is on disk; no overlay). Programmatic callers
     * (TTS, chapter list, links) keep using next/previous/jump directly.
     */
    fun onChapterEdge(direction: NovelTurnDirection): Boolean {
        val existing = chapterTransition
        if (existing != null) {
            if (existing.isLoading) return false
            if (existing.isInitialOpen) {
                if (existing.error != null && direction == existing.direction) {
                    retryTransitionLoad()
                }
                return false
            }
            if (existing.direction == direction) {
                when {
                    existing.error != null -> retryTransitionLoad()
                    existing.toIndex != null -> confirmTransition()
                    else -> dismissTransition()
                }
            } else {
                dismissTransition()
            }
            return false
        }
        val target = if (direction == NovelTurnDirection.NEXT) index + 1 else index - 1
        if (target !in 0 until chapterCount) {
            // The final chapter has no destination to confirm, but paging past
            // its end still completes it even if the last page reports < 100%.
            if (direction == NovelTurnDirection.NEXT && index in 0 until chapterCount) {
                saveBookmark(1.0)
            }
            if (!isLocalBook) chapterTransition = NovelChapterTransition(index, null, direction)
            return false
        }
        if (!alwaysShowChapterTransition || isLocalBook) {
            return if (direction == NovelTurnDirection.NEXT) nextChapter() else previousChapter()
        }
        chapterTransition = NovelChapterTransition(index, target, direction)
        if (!isChapterContentCached(target)) {
            val loader = chapterLoader
            if (loader != null) {
                scope.launch(Dispatchers.IO) { runCatching { loader.loadChapterHtml(rootUrl.name, target, openNovel?.id) } }
            }
        }
        return false
    }

    fun confirmTransition() {
        val target = chapterTransition?.toIndex
        chapterTransition = null
        if (target == null) return
        if (target > index) nextChapter() else previousChapter()
    }

    fun dismissTransition() {
        transitionEnsureJob?.cancel()
        transitionEnsureJob = null
        chapterTransition = null
    }

    fun nextChapter(): Boolean {
        if (index !in 0 until chapterCount) return false
        // Paging past the last page genuinely finishes the chapter.
        saveBookmark(1.0)
        if (index >= chapterCount - 1) return false
        loadChapter(index + 1, 0.0)
        return true
    }

    fun previousChapter(): Boolean {
        if (index <= 0) return false
        // Going back never finishes the chapter: keep the real position, or a
        // briefly-opened chapter gets marked read and resumes at its end.
        saveBookmark(currentProgress)
        loadChapter(index - 1, 1.0)
        return true
    }

    private var chapterJumpToken = 0

    fun jumpToChapter(spineIndex: Int, fragment: String? = null) {
        chapterTransition = null
        val token = ++chapterJumpToken
        if (spineIndex == index) {
            if (!fragment.isNullOrEmpty()) {
                bridge.send(ReaderCommand.JumpToFragment(fragment))
            } else {
                bridge.send(ReaderCommand.SeekPage(0))
            }
            return
        }
        // Jumping away (list, links) is not finishing: same rule as above.
        saveBookmark(currentProgress)
        if (!fragment.isNullOrEmpty()) {
            loadChapter(spineIndex, 0.0, fragment)
            return
        }
        // Manga `requestedPage` parity: land on the stored position, not zero.
        scope.launch {
            val stored = storedProgressFor(spineIndex)
            if (token != chapterJumpToken) return@launch
            loadChapter(spineIndex, stored, fragment)
        }
    }

    private suspend fun storedProgressFor(spineIndex: Int): Double {
        return try {
            withContext(Dispatchers.IO) {
                val chapterId = resolveOwnNovelChapters()?.second?.getOrNull(spineIndex) ?: return@withContext null
                novelRepos?.second?.getChapterById(chapterId)?.progress
            }
        } catch (_: Exception) {
            null
        } ?: 0.0
    }

    /**
     * Resolves a raw `file://` URL (possibly carrying a #fragment) that came from an in-page
     * link tap in the reader, finds the matching spine index, saves the current progress
     * bookmark, and then delegates to [jumpToChapter].
     *
     * If the URL cannot be matched to any spine item (e.g. external http link) the call is
     * silently ignored: the reader only forwards in-book targets.
     */
    fun jumpToUrl(url: String) {
        val raw = url.trim()
        if (raw.isEmpty()) return
        // Ignore external web/mailto links.
        if (raw.startsWith("http://", ignoreCase = true) ||
            raw.startsWith("https://", ignoreCase = true) ||
            raw.startsWith("mailto:", ignoreCase = true)
        ) return
        val fragment = runCatching {
            java.net.URLDecoder.decode(raw.substringAfter("#", missingDelimiterValue = ""), "UTF-8")
        }.getOrDefault(raw.substringAfter("#", missingDelimiterValue = ""))
        val rawPath = runCatching {
            java.net.URLDecoder.decode(raw.substringBefore("#"), "UTF-8")
        }.getOrDefault(raw.substringBefore("#"))
            .removePrefix("file://")
            .replace("\\", "/")

        // Same-chapter fragment link (e.g. "#fn1").
        if (rawPath.isEmpty()) {
            if (fragment.isNotEmpty()) {
                bridge.send(ReaderCommand.JumpToFragment(fragment))
            }
            return
        }

        // Resolve relative hrefs (e.g. "p-002.xhtml" or "../xhtml/p-002.xhtml")
        // against the current chapter's href, normalizing "." and "..".
        val normalizedTarget = if (rawPath.startsWith("/")) {
            rawPath
        } else {
            val baseHref = currentChapterUrl().replace("\\", "/")
            val baseDir = baseHref.substringBeforeLast("/", "")
            val combined = if (baseDir.isEmpty()) rawPath else "$baseDir/$rawPath"
            val stack = ArrayDeque<String>()
            for (seg in combined.split('/')) {
                when {
                    seg.isEmpty() || seg == "." -> Unit
                    seg == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                    else -> stack.addLast(seg)
                }
            }
            stack.joinToString("/")
        }

        val spineCount = document.linearSpineItems.size
        for (i in 0 until spineCount) {
            val chapterPath = document.chapterAbsolutePath(i.toUInt())
                ?.replace("\\", "/")
            val href = document.getChapterHref(i)?.replace("\\", "/")
            val matched = (chapterPath != null && (chapterPath == rawPath || chapterPath.endsWith("/$normalizedTarget"))) ||
                (href != null && (normalizedTarget == href || rawPath == href || rawPath.endsWith("/$href") || href.endsWith("/$normalizedTarget")))
            if (matched) {
                if (i == index) {
                    if (fragment.isNotEmpty()) {
                        bridge.send(ReaderCommand.JumpToFragment(fragment))
                    }
                } else {
                    saveBookmark(currentProgress)
                    jumpToChapter(i, fragment.ifEmpty { null })
                }
                return
            }
        }
        android.util.Log.w("ReaderViewModel", "jumpToUrl: no spine match for $url (resolved=$normalizedTarget)")
    }

    /**
     * Manga `last_page_read` parity: no sidecar (wiped cache, fresh restore)
     * → resume from the DB chapter row and heal the sidecar, instead of
     * restarting at chapter 0. Standalone books have no rows: null. Local
     * homes resolve like source rows. Runs inside init's IO block.
     */
    private suspend fun dbResumeBookmark(): Bookmark? {
        val repos = novelRepos ?: return null
        val volChapterId = resolvedVolumeChapterId
        if (volChapterId != null) {
            val chapter = runCatching { repos.second.getChapterById(volChapterId) }.getOrNull() ?: return null
            val history = runCatching { repos.third.getHistoryByChapterId(volChapterId) }.getOrNull()
            return Bookmark(
                chapterIndex = chapter.spineIndex,
                progress = chapter.progress.coerceIn(0.0, 1.0),
                characterCount = chapter.lastPageRead.toInt(),
                lastModified = history?.lastRead,
            )
        }
        val (novelId, chapterIds) = runCatching { resolveOwnNovelChapters() }.getOrNull() ?: return null
        val history = runCatching { repos.third.getLatestHistoryByNovelId(novelId) }.getOrNull() ?: return null
        val chapters = runCatching { repos.second.getChaptersByNovelId(novelId) }
            .getOrNull()?.sortedBy { it.chapterNumber } ?: return null
        val index = chapters.indexOfFirst { it.id == history.chapterId }.takeIf { it >= 0 } ?: return null
        // Sanity: history chapter must be in the resolved spine.
        if (chapterIds.getOrNull(index) != history.chapterId) return null
        val chapter = chapters[index]
        return Bookmark(
            chapterIndex = index,
            progress = chapter.progress.coerceIn(0.0, 1.0),
            characterCount = chapter.lastPageRead.toInt(),
            lastModified = history.lastRead,
        )
    }

    /** Sync probe for overlay badges: real file content on disk, nothing more. */
    fun isChapterContentCached(chapterIndex: Int): Boolean = try {
        document.chapterAbsolutePath(chapterIndex.toUInt())
            ?.let { java.io.File(it) }
            ?.takeIf { it.isFile && it.length() > 0L }
            ?.let { file ->
                // Same marker the builder writes (its const is app-private).
                file.bufferedReader().use { reader ->
                    val buf = CharArray(1024)
                    val read = reader.read(buf, 0, buf.size)
                    read > 0 && !String(buf, 0, read).contains("novel-placeholder")
                }
            } ?: false
    } catch (_: Exception) {
        false
    }

    fun retryTransitionLoad() {
        val transition = chapterTransition ?: return
        val target = transition.toIndex ?: return
        if (transition.isInitialOpen) {
            loadInitialChapter()
        } else {
            loadChapter(target, if (target > index) 0.0 else 1.0)
        }
    }

    /** First open through the loader (content or error, never a placeholder). Host calls once, post-construction. */
    fun startInitialChapter() {
        scope.launch { loadInitialChapter() }
    }

    /**
     * Recomputes prefix sums from memoized per-chapter counts (override-aware).
     * Computes off-Main into a plain map, then publishes in a single batch so
     * long web novels (400+ chapters) don't trigger 400+ Compose snapshot writes.
     */
    private suspend fun refreshAccumulatedCounts() {
        val next = withContext(Dispatchers.IO) {
            val map = HashMap<Int, Int>(document.linearSpineItems.size + 1)
            var runningTotal = 0
            for (i in 0 until document.linearSpineItems.size) {
                map[i] = runningTotal
                runningTotal += document.getChapterCharacters(i)
            }
            map[document.linearSpineItems.size] = runningTotal
            map
        }
        withContext(Dispatchers.Main) {
            accumulatedCharCounts.putAll(next)
        }
    }

    private fun loadInitialChapter() {
        transitionEnsureJob?.cancel()
        transitionEnsureJob = scope.launch {
            // Ready files send immediately (no overlay flash); anything else
            // holds the transition overlay while the loader fills.
            if (isChapterContentCached(index)) {
                try {
                    val html = loadChapterContent(index)
                    document.contentOverride[index] = html
                    sendChapter(html)
                    chapterSessionStartMs = System.currentTimeMillis()
                    scope.launch { refreshAccumulatedCounts() }
                    prefetchAround(index)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    chapterTransition = NovelChapterTransition(index, index, NovelTurnDirection.NEXT, error = "Couldn't load chapter")
                }
                return@launch
            }
            chapterTransition = NovelChapterTransition(index, index, NovelTurnDirection.NEXT, isLoading = true)
            try {
                val html = loadChapterContent(index)
                document.contentOverride[index] = html
                chapterTransition = null
                chapterSessionStartMs = System.currentTimeMillis()
                sendChapter(html)
                scope.launch { refreshAccumulatedCounts() }
                prefetchAround(index)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                chapterTransition = NovelChapterTransition(index, index, NovelTurnDirection.NEXT, error = "Couldn't load chapter")
            }
        }
    }

    /**
     * Chapter HTML via the host loader (downloads, cache, network), falling back
     * to the package file for standalone mode. Throws when nothing can supply it;
     * callers map that to their loading/error states. No readiness polling.
     */
    private suspend fun loadChapterContent(spineIndex: Int): String {
        if (!isLocalBook) {
            try {
                chapterLoader?.loadChapterHtml(rootUrl.name, spineIndex, openNovel?.id)?.let { return it }
            } catch (_: Exception) {
            }
        }
        return readPackageFile(spineIndex) ?: throw IllegalStateException("Couldn't load chapter")
    }

    private fun readPackageFile(spineIndex: Int): String? = runCatching {
        document.chapterAbsolutePath(spineIndex.toUInt())
            ?.let { java.io.File(it) }
            ?.takeIf { it.isFile }
            ?.readText()
            // Placeholders are never content: a stale shell must surface as an
            // error card (with retry), never as a blank "loading" page.
            ?.takeUnless { it.contains("novel-placeholder") }
    }.getOrNull()

    /**
     * Identity URL for a spine chapter. Pure string math, no file existence:
     * file books resolve to their real path, virtual books to the stable
     * package-shaped URL the view, dedupe and link matching all share.
     */
    internal fun chapterFileUrl(spineIndex: Int): String? {
        val href = document.getChapterHref(spineIndex) ?: return null
        val baseDir = document.extractedDir ?: rootUrl
        return "file://${File(baseDir, href).absolutePath.replace("\\", "/")}"
    }

    internal fun cachedChapterHtml(index: Int): String? = document.contentOverride[index] ?: readPackageFile(index)

    private fun sendChapter(html: String) {
        // Throw (don't silently drop): callers map failure to the error card,
        // otherwise the overlay would spin on loading forever.
        val fileUrl = chapterFileUrl(index) ?: throw IllegalStateException("Couldn't load chapter")
        val chapterTitle = getCurrentChapterTitle()
        bridge.updateState(fileUrl, currentProgress, chapterTitle)
        bridge.send(ReaderCommand.LoadChapterHtml(fileUrl, sanitizeReaderHtml(html), currentProgress))
    }

    private fun prefetchAround(center: Int) {
        if (isLocalBook) return
        val loader = chapterLoader ?: return
        prefetchJob?.cancel()
        prefetchJob = scope.launch(Dispatchers.IO) {
            listOf(center + 1, center + 2, center - 1)
                .filter { it in 0 until chapterCount }
                .forEach { runCatching { loader.loadChapterHtml(rootUrl.name, it, openNovel?.id) } }
        }
    }

    private fun loadChapter(newIndex: Int, progress: Double, fragment: String? = null) {
        // Flush any accumulated session delta to persistent statistics BEFORE we
        // change the index. persistBookmark() calls calculateExploredCharCount()
        // which uses the current index — if we change it first the delta is lost.
        persistBookmark(currentProgress)
        if (!trackingLocked && !appBackgrounded) {
            statisticsTracker.update(totalExploredCharCount)
        }

        val fromIndex = index
        val direction = if (newIndex >= fromIndex) NovelTurnDirection.NEXT else NovelTurnDirection.PREV
        // Image-only chapters are single views (manga single-image parity):
        // landing on one counts as complete so it reads as viewed.
        val effectiveProgress =
            if (document.linearSpineItems.getOrNull(newIndex)?.type == SpineItemType.IMAGE_ONLY) {
                1.0
            } else {
                progress
            }
        // Local books skip the loading overlay too (instant disk reads); the
        // error overlay below still shows for both when a fill actually fails.
        if (!isLocalBook) {
            chapterTransition = NovelChapterTransition(fromIndex, newIndex, direction, isLoading = true)
        }
        transitionEnsureJob?.cancel()
        transitionEnsureJob = scope.launch {
            try {
                val html = loadChapterContent(newIndex)
                document.contentOverride[newIndex] = html
                withContext(Dispatchers.IO) { refreshAccumulatedCounts() }
                index = newIndex
                // The departed chapter's visit ends here (manga chapter-change
                // history); same-index reloads (retry) continue the visit, and
                // start timing if a failed initial open left it unset.
                if (newIndex != fromIndex) {
                    endChapterSession(fromIndex)
                } else if (chapterSessionStartMs <= 0L) {
                    chapterSessionStartMs = System.currentTimeMillis()
                }
                // Reset tracker baseline to the new position so neither the timer loop
                // nor the saveBookmark call below register a false delta from the jump.
                statisticsTracker.resetBaseline(calculateExploredCharCount(effectiveProgress))
                saveBookmark(effectiveProgress, updateTracker = false, force = true)
                chapterTransition = null
                sendChapter(html)
                if (!fragment.isNullOrEmpty()) {
                    bridge.send(ReaderCommand.JumpToFragment(fragment))
                }
                prefetchAround(newIndex)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                chapterTransition = NovelChapterTransition(fromIndex, newIndex, direction, error = "Couldn't load chapter")
            }
        }
    }

    private fun calculateExploredCharCount(progress: Double): Int {
        // Prefix sums when available (init walk, refreshed per fill); the loop
        // below covers gaps with memoized per-chapter counts.
        val base = accumulatedCharCounts[index]
        val next = accumulatedCharCounts[index + 1]
        if (base != null && next != null) {
            return base + ((next - base) * progress).toInt()
        }
        var count = 0
        for (i in 0 until index) {
            count += document.getChapterCharacters(i)
        }
        val currentChapterChars = document.getChapterCharacters(index)
        count += (currentChapterChars * progress).toInt()
        return count
    }

    fun addHighlight(spine: Int, begin: Int, end: Int, text: String, color: Int = 0xFFFFC107.toInt()) {
        if (incognitoMode || end <= begin || text.isBlank()) return
        val now = System.currentTimeMillis()
        val chapterHref = document.getChapterHref(spine) ?: currentChapterUrl()
        val entry = tachiyomi.domain.novel.model.NovelHighlight(
            id = 0L,
            novelId = openNovel?.id ?: -1L,
            chapterUrl = chapterHref,
            spine = spine,
            begin = begin,
            end = end,
            text = text,
            color = color,
            createdAt = now,
            updatedAt = now,
            version = 0L,
            deleted = false,
        )
        scope.launch(Dispatchers.IO) {
            val novelId = openNovel?.id
            val repo = highlightRepository
            if (novelId != null && repo != null) {
                runCatching {
                    // Revive/update an existing (or soft-deleted) row with the
                    // same identity key instead of creating duplicate sync rows.
                    val existing = repo.getByNovelIdIncludingDeleted(novelId).firstOrNull {
                        it.chapterUrl == chapterHref && it.spine == spine &&
                            it.begin == begin && it.end == end && it.text == text
                    }
                    if (existing != null) {
                        repo.update(existing.copy(color = color, updatedAt = now, deleted = false))
                    } else {
                        repo.insert(entry)
                    }
                }
            } else {
                val filtered = highlights.filterNot {
                    it.chapterUrl == chapterHref && it.spine == spine &&
                        it.begin == begin && it.end == end && it.text == text
                }
                highlights = filtered + entry.copy(id = -System.nanoTime())
                runCatching { BookStorage.saveHighlights(highlights, rootUrl) }
                bridge.send(ReaderCommand.SetHighlights(highlights))
            }
        }
    }

    fun deleteHighlight(id: Long) {
        scope.launch(Dispatchers.IO) {
            val repo = highlightRepository
            if (openNovel != null && repo != null) {
                runCatching { repo.softDelete(id) }
            } else {
                highlights = highlights.filter { it.id != id }
                runCatching { BookStorage.saveHighlights(highlights, rootUrl) }
                bridge.send(ReaderCommand.SetHighlights(highlights))
            }
        }
    }

    fun jumpToHighlight(highlight: tachiyomi.domain.novel.model.NovelHighlight) {
        if (highlight.spine != index) {
            scope.launch(Dispatchers.IO) {
                val progress = currentProgressForChapter(highlight.spine)
                withContext(Dispatchers.Main) {
                    loadChapter(highlight.spine, progress)
                    bridge.send(ReaderCommand.JumpToOffset(highlight.spine, highlight.begin))
                }
            }
        } else {
            bridge.send(ReaderCommand.JumpToOffset(highlight.spine, highlight.begin))
        }
    }

    private fun currentChapterUrl(): String =
        document.getChapterHref(index) ?: document.getChapterHref(0) ?: ""

    private suspend fun currentProgressForChapter(spine: Int): Double {
        val chapters = runCatching {
            novelRepos?.second?.getChaptersByNovelId(openNovel?.id ?: -1L)
        }.getOrNull()?.sortedBy { it.chapterNumber }.orEmpty()
        return chapters.getOrNull(spine)?.progress?.coerceIn(0.0, 1.0) ?: 0.0
    }

    private fun persistBookmark(progress: Double, force: Boolean = false) {
        // Image-only chapters have no scroll position (manga single-image
        // parity: viewed = complete): sub-complete ticks carry nothing to
        // persist, so the stuck 0.0 can never poison resume or counts.
        if (isCurrentChapterImageOnly && progress < 1.0) return
        val characterCount = calculateExploredCharCount(progress)
        totalExploredCharCount = characterCount
        if (needsInitialCharBaseline) {
            statisticsTracker.syncBaseline(characterCount)
            needsInitialCharBaseline = false
        }
        if (incognitoMode) return

        val hasMoved = index != lastSavedChapterIndex ||
            characterCount != lastSavedCharacterCount ||
            abs(progress - lastSavedProgress) > BOOKMARK_PROGRESS_EPSILON

        if (hasMoved) {
            progressChangedInSession = true
            bookmarkLastModified = System.currentTimeMillis()
        }

        val changed = force || hasMoved

        if (!changed) return

        if (openNovel == null) {
            val snapshot = Bookmark(
                chapterIndex = index,
                progress = progress,
                characterCount = characterCount,
                lastModified = bookmarkLastModified,
            )
            if (force) {
                BookStorage.save(snapshot, rootUrl, FileNames.bookmark)
            } else {
                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { BookStorage.save(snapshot, rootUrl, FileNames.bookmark) }
                }
            }
        }
        lastSavedChapterIndex = index
        lastSavedProgress = progress
        lastSavedCharacterCount = characterCount

        // Manga per-page `updateChapter`: mirror position + read flag into the
        // chapter row (repos absent standalone → sidecar only).
        if (novelRepos != null && hasMoved) {
            val chapterIndex = index
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { persistChapterRow(chapterIndex, progress, characterCount) }
                    .onFailure { Log.w("NovelReader", "persist failed", it) }
            }
        }

        // No per-tick stats flush: the 60s loop + flushReaderState cover durability.
    }

    fun setTrackingLocked(locked: Boolean) {
        if (locked) {
            if (statisticsTracker.state.isTracking) {
                statisticsTracker.update(totalExploredCharCount)
            }
            trackingLocked = true
        } else {
            statisticsTracker.resetBaseline(totalExploredCharCount)
            trackingLocked = false
        }
    }

    fun togglePause() {
        statisticsTracker.togglePause(totalExploredCharCount)
    }

    fun onAppBackgrounded() {
        flushReaderState()
        appBackgrounded = true
    }

    fun onAppForegrounded() {
        statisticsTracker.resetBaseline(totalExploredCharCount)
        appBackgrounded = false
    }

    private fun persistToDisk() {
        if (incognitoMode) return
        val stats = statisticsTracker.statisticsForPersistence()
        runCatching { BookStorage.saveStatistics(stats, rootUrl) }
        persistStatsToDb(stats)
    }

    /** Last flushed per-day totals, so the additive DB upsert gets deltas. */
    @Volatile
    private var flushedStatsByDate: Map<String, Pair<Int, Double>>? = null

    /** Serializes stats flushes: the seed-read/delta/upsert sequence must be atomic. */
    private val statsFlushMutex = Mutex()

    private fun persistStatsToDb(stats: List<Statistics>) {
        scope.launch(Dispatchers.IO) {
            runCatching { flushStatsToDb(stats) }
                .onFailure { Log.w("NovelReader", "stats persist failed", it) }
        }
    }

    /** Additive per-day upsert (deltas against the last flush); suspends for the close path. */
    private suspend fun flushStatsToDb(stats: List<Statistics>) {
        if (incognitoMode) return
        val novelId = openNovel?.id ?: return
        val repo = runCatching {
            Injekt.get<tachiyomi.domain.novel.repository.NovelReadingStatsRepository>()
        }.getOrNull() ?: return
        statsFlushMutex.withLock {
            runCatching {
                val seed = flushedStatsByDate ?: repo.getByNovelId(novelId)
                    .associate { it.dateKey to (it.charactersRead to it.readingTime) }
                    .also { flushedStatsByDate = it }
                val deltas = stats.mapNotNull { entry ->
                    val (prevChars, prevTime) = seed[entry.dateKey] ?: (0 to 0.0)
                    val charDelta = (entry.charactersRead - prevChars).coerceAtLeast(0)
                    val timeDelta = (entry.readingTime - prevTime).coerceAtLeast(0.0)
                    if (charDelta == 0 && timeDelta == 0.0) {
                        null
                    } else {
                        entry to (charDelta to timeDelta)
                    }
                }
                flushedStatsByDate = seed + stats.associate {
                    it.dateKey to (it.charactersRead to it.readingTime)
                }
                deltas.forEach { (entry, delta) ->
                    repo.upsert(
                        novelId = novelId,
                        dateKey = entry.dateKey,
                        charactersRead = delta.first,
                        readingTime = delta.second,
                        minReadingSpeed = entry.minReadingSpeed,
                        altMinReadingSpeed = entry.altMinReadingSpeed,
                        lastReadingSpeed = entry.lastReadingSpeed,
                        maxReadingSpeed = entry.maxReadingSpeed,
                        completedBook = entry.completedBook,
                    )
                }
            }.onFailure { Log.w("NovelReader", "stats persist failed", it) }
        }
    }

    companion object {
        private const val BOOKMARK_PROGRESS_EPSILON = 0.0001
    }
}
