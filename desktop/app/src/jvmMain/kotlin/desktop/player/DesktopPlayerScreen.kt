package desktop.player

import android.content.Context
import android.util.AttributeSet
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessLow
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.ModeNight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import eu.kanade.tachiyomi.ui.player.VideoAspect
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import kotlinx.coroutines.delay
import tachiyomi.presentation.core.components.material.padding as materialPadding
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import chimahon.DictionaryRepository
import chimahon.novel.data.FontManager
import chimahon.player.DownloadedSubtitleLoader
import chimahon.player.DownloadedSubtitles
import desktop.input.DesktopReaderInput
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import eu.kanade.domain.source.anime.interactor.GetAnimeIncognitoState
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.data.cache.AnimeCoverCache
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.ui.dictionary.DictionaryNativeWarmup
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryPaths
import eu.kanade.tachiyomi.ui.player.AniyomiMPVView
import eu.kanade.tachiyomi.ui.player.controls.NativeSubtitleGeometry
import eu.kanade.tachiyomi.ui.player.controls.NativeSubtitleRectangle
import eu.kanade.tachiyomi.ui.player.controls.SubtitleLookupRequest
import eu.kanade.tachiyomi.ui.player.controls.mergedHighlightBounds
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import eu.kanade.tachiyomi.ui.player.loader.HosterLoader
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import eu.kanade.tachiyomi.ui.player.utils.JimakuApi
import eu.kanade.tachiyomi.ui.player.utils.JimakuEntry
import eu.kanade.tachiyomi.ui.player.utils.JimakuFile
import eu.kanade.tachiyomi.ui.player.utils.JimakuMediaGuess
import eu.kanade.tachiyomi.ui.player.utils.displayName
import eu.kanade.tachiyomi.ui.player.utils.guessJimakuMedia
import eu.kanade.tachiyomi.ui.player.utils.matchedSrtFiles
import eu.kanade.tachiyomi.ui.player.utils.selectBestJimakuEntry
import eu.kanade.tachiyomi.ui.reader.viewer.OcrLookupPopup
import eu.kanade.tachiyomi.ui.reader.viewer.extractOcrLookupString
import eu.kanade.tachiyomi.util.system.toast
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import tachiyomi.domain.entries.anime.interactor.GetAnime
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.episode.interactor.GetEpisode
import tachiyomi.domain.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.domain.episode.interactor.UpdateEpisode
import tachiyomi.domain.episode.model.Episode
import tachiyomi.domain.episode.model.EpisodeUpdate
import tachiyomi.domain.history.interactor.UpsertAnimeHistory
import tachiyomi.domain.history.model.AnimeHistoryUpdate
import tachiyomi.domain.source.anime.service.AnimeSourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.awt.Canvas
import java.awt.Color as AwtColor
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import java.awt.event.MouseWheelEvent
import java.awt.event.MouseWheelListener
import java.io.File
import java.util.Date
import javax.swing.JFileChooser
import javax.swing.JFrame
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val EMPTY_ATTRS = object : AttributeSet {}

private val PLAYBACK_SPEEDS = listOf(0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0)

private data class MpvTrackItem(
    val id: Int,
    val type: String,
    val label: String,
    val selected: Boolean,
)

private data class LocalSubtitleFile(
    val path: String,
    val title: String,
)

private data class ResolvedPlayback(
    val url: String,
    val title: String,
    val subtitle: String = "",
    val headers: List<Pair<String, String>> = emptyList(),
    val externalAudio: List<Track> = emptyList(),
    val externalSubs: List<Track> = emptyList(),
    val resumeSeconds: Double = 0.0,
    val sourceLang: String = "",
    val localSubs: List<LocalSubtitleFile> = emptyList(),
)

private sealed interface JimakuUiState {
    data object Idle : JimakuUiState
    data object ApiKeyRequired : JimakuUiState
    data class Searching(val title: String) : JimakuUiState
    data class EntryResults(val title: String, val entries: List<JimakuEntry>) : JimakuUiState
    data class LoadingFiles(val entry: JimakuEntry) : JimakuUiState
    data class FileResults(val entry: JimakuEntry, val files: List<JimakuFile>) : JimakuUiState
    data class Downloading(val file: JimakuFile) : JimakuUiState
    data class Done(val message: String) : JimakuUiState
    data class Error(val message: String) : JimakuUiState
}

private data class PlayerSubtitleLookupUi(
    val lookupString: String,
    val fullText: String,
    val charOffset: Int,
    val anchorX: Float,
    val anchorY: Float,
    val anchorWidth: Float,
    val anchorHeight: Float,
    val geometry: List<NativeSubtitleRectangle> = emptyList(),
    val matchedCharCount: Int = 0,
    val matchOffset: Int = 0,
)

private data class PlayerChapter(
    val start: Double,
    val name: String,
)

/**
 * Extracts the native window handle (HWND on Windows, X11 Window ID on Linux)
 * for a displayable heavyweight AWT [Canvas] using `java.desktop`'s peer API.
 */
object DesktopNativeWindow {
    fun getWindowHandle(canvas: Canvas): Long {
        if (!canvas.isDisplayable) return 0L
        return runCatching {
            val accessorCls = Class.forName("sun.awt.AWTAccessor")
            val compAccessorCls = Class.forName("sun.awt.AWTAccessor\$ComponentAccessor")
            val compAccessor = accessorCls.getMethod("getComponentAccessor").invoke(null)
            val getPeer = compAccessorCls.getMethod("getPeer", java.awt.Component::class.java)
            getPeer.trySetAccessible()
            val peer = getPeer.invoke(compAccessor, canvas) ?: return 0L
            for (methodName in listOf("getHWnd", "getWindow")) {
                val method = runCatching { peer.javaClass.getMethod(methodName) }.getOrNull()
                if (method != null) {
                    method.trySetAccessible()
                    val value = method.invoke(peer)
                    if (value is Number) return value.toLong()
                }
            }
            0L
        }.onFailure { err ->
            System.err.println("[desktop-player] failed to acquire native window handle: $err")
        }.getOrDefault(0L)
    }
}

/**
 * Ensures `cacert.pem` and `subfont.ttf` extracted from the `aniyomi-mpv-lib` AAR
 * exist inside `context.filesDir` so `tls-verify=yes` and subtitle rendering work.
 */
fun ensureMpvAssets(context: Context): File {
    val configDir = File(context.filesDir, "mpv").apply { mkdirs() }
    val fontsDir = FontManager.getFontsDir(context).apply { mkdirs() }
    val candidateDirs = buildList {
        System.getProperty("chimahon.mpvAssetsDir")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
        System.getProperty("chimahon.resDir")?.takeIf { it.isNotBlank() }?.let { add(File(it, "mpv")) }
        add(File("build/mpv-assets"))
        add(File("apprun/build/mpv-assets"))
    }
    val assetSource = candidateDirs.firstOrNull { File(it, "cacert.pem").isFile }
    if (assetSource != null) {
        val caSrc = File(assetSource, "cacert.pem")
        val caDst = File(context.filesDir, "cacert.pem")
        if (caSrc.isFile && (!caDst.isFile || caDst.length() != caSrc.length())) {
            caSrc.copyTo(caDst, overwrite = true)
        }
        val fontSrc = File(assetSource, "subfont.ttf")
        val fontDst = File(fontsDir, "subfont.ttf")
        if (fontSrc.isFile && !fontDst.isFile) {
            fontSrc.copyTo(fontDst, overwrite = true)
        }
        val configFontDst = File(configDir, "subfont.ttf")
        if (fontSrc.isFile && !configFontDst.isFile) {
            fontSrc.copyTo(configFontDst, overwrite = true)
        }
    } else {
        System.err.println("[desktop-player] mpv assets dir not found (looked in ${candidateDirs.joinToString()})")
    }
    return configDir
}

/**
 * Heavyweight AWT [Canvas] forwarding its native window handle (`HWND` / X11 ID)
 * and size changes directly into [AniyomiMPVView]'s `SurfaceHolder`.
 *
 * Mouse behavior mirrors Android's `GestureHandler`: press+drag horizontally
 * scrubs, a clean tap is delivered on release, double-click reports its zone,
 * and the wheel drives volume.
 */
private class MpvHostCanvas(
    private val mpvView: AniyomiMPVView,
    private val onReadyChanged: (Boolean) -> Unit = {},
    private val onUserActivity: () -> Unit = {},
    private val onTap: (Float, Float, Int, Int) -> Unit = { _, _, _, _ -> },
    private val onDoubleTap: (Float, Float, Int, Int) -> Unit = { _, _, _, _ -> },
    private val onDragSeek: (Float) -> Unit = {},
    private val onDragEnd: (Float) -> Unit = {},
    private val onWheel: (Int) -> Unit = {},
) : Canvas() {
    private var downX = 0f
    private var downY = 0f
    private var dragged = false

    init {
        background = AwtColor.BLACK
        isFocusable = false
        addComponentListener(
            object : ComponentAdapter() {
                override fun componentResized(e: ComponentEvent?) {
                    dispatchCurrentSize()
                }
            },
        )
        addMouseListener(
            object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) {
                    onUserActivity()
                    downX = e.x.toFloat()
                    downY = e.y.toFloat()
                    dragged = false
                }

                override fun mouseReleased(e: MouseEvent) {
                    if (e.button != MouseEvent.BUTTON1) return
                    val dx = e.x - downX
                    val dy = e.y - downY
                    if (dragged || abs(dx) > 12f || abs(dy) > 12f) {
                        onDragEnd(dx)
                    }
                }

                override fun mouseClicked(e: MouseEvent) {
                    if (e.button != MouseEvent.BUTTON1) return
                    onUserActivity()
                    if (e.clickCount >= 2) {
                        onDoubleTap(e.x.toFloat(), e.y.toFloat(), width, height)
                    } else if (!dragged && abs(e.x - downX) <= 12f && abs(e.y - downY) <= 12f) {
                        onTap(e.x.toFloat(), e.y.toFloat(), width, height)
                    }
                }
            },
        )
        addMouseMotionListener(
            object : MouseMotionAdapter() {
                override fun mouseMoved(e: MouseEvent) {
                    onUserActivity()
                }

                override fun mouseDragged(e: MouseEvent) {
                    onUserActivity()
                    val dx = e.x - downX
                    val dy = e.y - downY
                    if (abs(dx) > 8f && abs(dx) >= abs(dy)) {
                        dragged = true
                        onDragSeek(dx)
                    }
                }
            },
        )
        addMouseWheelListener(
            object : MouseWheelListener {
                override fun mouseWheelMoved(e: MouseWheelEvent) {
                    onUserActivity()
                    onWheel(e.wheelRotation)
                }
            },
        )
    }

    override fun addNotify() {
        super.addNotify()
        val handle = DesktopNativeWindow.getWindowHandle(this)
        System.err.println("[desktop-player] canvas addNotify wid=$handle size=${width}x$height")
        if (handle != 0L) {
            mpvView.dispatchSurfaceCreated(handle)
            dispatchCurrentSize()
            onReadyChanged(true)
        }
    }

    override fun removeNotify() {
        System.err.println("[desktop-player] canvas removeNotify")
        onReadyChanged(false)
        mpvView.dispatchSurfaceDestroyed()
        super.removeNotify()
    }

    private fun dispatchCurrentSize() {
        if (!isDisplayable) return
        val tx = graphicsConfiguration?.defaultTransform
        val scaleX = tx?.scaleX ?: 1.0
        val scaleY = tx?.scaleY ?: 1.0
        val pxW = (width * scaleX).toInt().coerceAtLeast(1)
        val pxH = (height * scaleY).toInt().coerceAtLeast(1)
        mpvView.dispatchSurfaceChanged(0, pxW, pxH)
    }
}

class DesktopPlayerVoyagerScreen(
    val animeId: Long? = null,
    val episodeId: Long? = null,
    val standaloneUrl: String? = null,
    val standaloneTitle: String? = null,
    val hostListJson: String? = null,
    val hostIndex: Int? = null,
    val vidIndex: Int? = null,
    private val onToggleFullscreen: () -> Unit = {},
    private val isFullscreenProvider: () -> Boolean = { false },
    private val onExitAtRoot: () -> Unit = {},
) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        DesktopPlayerScreen(
            animeId = animeId,
            episodeId = episodeId,
            standaloneUrl = standaloneUrl,
            standaloneTitle = standaloneTitle,
            initialHostListJson = hostListJson,
            initialHostIndex = hostIndex,
            initialVidIndex = vidIndex,
            onToggleFullscreen = onToggleFullscreen,
            isFullscreen = isFullscreenProvider(),
            onBack = {
                if (navigator.canPop) navigator.pop() else onExitAtRoot()
            },
        )
    }
}

@Composable
fun DesktopPlayerScreen(
    animeId: Long?,
    episodeId: Long?,
    standaloneUrl: String?,
    standaloneTitle: String?,
    initialHostListJson: String? = null,
    initialHostIndex: Int? = null,
    initialVidIndex: Int? = null,
    onToggleFullscreen: () -> Unit = {},
    isFullscreen: Boolean = false,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val getAnime = remember { Injekt.get<GetAnime>() }
    val getEpisode = remember { Injekt.get<GetEpisode>() }
    val getEpisodesByAnimeId = remember { Injekt.get<GetEpisodesByAnimeId>() }
    val updateEpisode = remember { Injekt.get<UpdateEpisode>() }
    val upsertAnimeHistory = remember { Injekt.get<UpsertAnimeHistory>() }
    val getAnimeIncognitoState = remember { Injekt.get<GetAnimeIncognitoState>() }
    val sourceManager = remember { Injekt.get<AnimeSourceManager>() }
    val networkHelper = remember { Injekt.get<NetworkHelper>() }
    val streamProxy = remember { MpvStreamProxy(networkHelper.client) }
    val subtitlePreferences = remember { Injekt.get<SubtitlePreferences>() }
    val dictionaryPreferences = remember { Injekt.get<DictionaryPreferences>() }
    val dictionaryRepository = remember { Injekt.get<DictionaryRepository>() }
    val jimakuApi = remember { JimakuApi() }
    val downloadedSubtitleLoader = remember { DownloadedSubtitleLoader() }

    var activeEpisodeId by remember { mutableStateOf(episodeId) }
    var anime by remember { mutableStateOf<Anime?>(null) }
    var episodeList by remember { mutableStateOf<List<Episode>>(emptyList()) }
    var currentEpisode by remember { mutableStateOf<Episode?>(null) }

    var loadingMessage by remember { mutableStateOf<String?>("Loading video...") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var displayTitle by remember { mutableStateOf(standaloneTitle ?: "Video Player") }
    var displaySubtitle by remember { mutableStateOf("") }

    var isPaused by remember { mutableStateOf(false) }
    var timePos by remember { mutableDoubleStateOf(0.0) }
    var duration by remember { mutableDoubleStateOf(0.0) }
    var volume by remember { mutableIntStateOf(100) }
    var isMuted by remember { mutableStateOf(false) }
    var speed by remember { mutableDoubleStateOf(1.0) }
    var isSeekingSlider by remember { mutableStateOf(false) }
    var sliderPos by remember { mutableDoubleStateOf(0.0) }
    var tracks by remember { mutableStateOf<List<MpvTrackItem>>(emptyList()) }
    var activeAid by remember { mutableIntStateOf(-1) }
    var activeSid by remember { mutableIntStateOf(-1) }

    var speedMenuOpen by remember { mutableStateOf(false) }
    var speedButtonBounds by remember { mutableStateOf(Rect.Zero) }
    var playerWindow by remember { mutableStateOf<JFrame?>(null) }
    var showMoreSheet by remember { mutableStateOf(false) }
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showChaptersDialog by remember { mutableStateOf(false) }
    var showSubtitleDialog by remember { mutableStateOf(false) }
    var showAudioDialog by remember { mutableStateOf(false) }
    var showEpisodesDialog by remember { mutableStateOf(false) }
    var jimakuDialogOpen by remember { mutableStateOf(false) }
    var jimakuState by remember { mutableStateOf<JimakuUiState>(JimakuUiState.Idle) }
    var jimakuApiKeyInput by remember { mutableStateOf("") }
    var jimakuTitleInput by remember { mutableStateOf("") }
    var jimakuEditingApiKey by remember { mutableStateOf(false) }
    var lookupRequest by remember { mutableStateOf<PlayerSubtitleLookupUi?>(null) }
    var resumeAfterLookup by remember { mutableStateOf(false) }

    // Android-style overlay controls: shown on activity, auto-hide while playing.
    val playerPreferences = remember { runCatching { Injekt.get<PlayerPreferences>() }.getOrNull() }
    var controlsShown by remember { mutableStateOf(true) }
    var controlsLocked by remember { mutableStateOf(false) }
    var userActivityTick by remember { mutableIntStateOf(0) }
    var readAheadPos by remember { mutableDoubleStateOf(0.0) }
    var chapters by remember { mutableStateOf<List<PlayerChapter>>(emptyList()) }
    var aspectMode by remember { mutableStateOf(playerPreferences?.aspectState()?.get() ?: VideoAspect.Fit) }
    var autoplayEnabled by remember { mutableStateOf(playerPreferences?.autoplayEnabled()?.get() ?: false) }
    var invertDuration by remember { mutableStateOf(playerPreferences?.invertDuration()?.get() ?: false) }
    var videoRotateDeg by remember { mutableIntStateOf(0) }
    var volumePillTick by remember { mutableIntStateOf(0) }
    var brightnessPillTick by remember { mutableIntStateOf(0) }
    var seekFlashTick by remember { mutableIntStateOf(0) }
    var seekFlashForward by remember { mutableStateOf(true) }
    var gestureSeekPreview by remember { mutableStateOf<Double?>(null) }
    var playerUpdateText by remember { mutableStateOf<String?>(null) }

    fun pokeControls() {
        controlsShown = true
        userActivityTick++
    }

    var mpvInitialized by remember { mutableStateOf(false) }
    var canvasReady by remember { mutableStateOf(false) }
    var pendingPlayback by remember { mutableStateOf<ResolvedPlayback?>(null) }
    var currentPlayback by remember { mutableStateOf<ResolvedPlayback?>(null) }
    var usedInitialHostList by remember { mutableStateOf(false) }
    var currentSourceLang by remember { mutableStateOf("") }
    var videoOrigin by remember { mutableStateOf(Offset.Zero) }
    var videoSize by remember { mutableStateOf(IntSize.Zero) }

    val mpvView = remember { AniyomiMPVView(context, EMPTY_ATTRS) }

    /**
     * Mirrors Aniyomi PlayerViewModel.saveWatchingProgress()/saveEpisodeHistory():
     * saves the episode's last position/seen flag and an anime history row
     * (unless incognito). Runs synchronously on the IO dispatcher under
     * NonCancellable because it is also called from composition disposal
     * (back, next/previous episode, window close), where the composition's
     * rememberCoroutineScope is already cancelled.
     */
    fun persistProgress() {
        val ep = currentEpisode ?: return
        val dur = duration.roundToLong().coerceAtLeast(0L)
        val pos = timePos.roundToLong().coerceAtLeast(0L)
        if (dur <= 0L && pos <= 0L) return
        val seen = ep.seen || (dur > 0L && pos.toDouble() / dur.toDouble() >= 0.85)
        val progress = EpisodeUpdate(
            id = ep.id,
            lastSecondSeen = if (seen && dur > 0L && pos >= dur - 2L) 0L else pos,
            totalSeconds = if (dur > 0L) dur else ep.totalSeconds,
            seen = seen,
        )
        val source = anime?.source
        runBlocking {
            withContext(Dispatchers.IO + NonCancellable) {
                runCatching {
                    val incognito = runCatching { getAnimeIncognitoState.await(source) }.getOrDefault(false)
                    if (!incognito) {
                        updateEpisode.await(progress)
                        upsertAnimeHistory.await(AnimeHistoryUpdate(ep.id, Date(), 0))
                    }
                }.onFailure { err ->
                    System.err.println("[desktop-player] persistProgress failed: $err")
                }
            }
        }
    }

    fun refreshTracks() {
        if (!mpvInitialized) return
        val count = MPVLib.getPropertyInt("track-list/count") ?: 0
        val list = ArrayList<MpvTrackItem>(count)
        for (i in 0 until count) {
            val type = MPVLib.getPropertyString("track-list/$i/type") ?: continue
            if (type != "audio" && type != "sub") continue
            val id = MPVLib.getPropertyInt("track-list/$i/id") ?: continue
            val title = MPVLib.getPropertyString("track-list/$i/title")?.takeIf { it.isNotBlank() }
            val lang = MPVLib.getPropertyString("track-list/$i/lang")?.takeIf { it.isNotBlank() }
            val selected = MPVLib.getPropertyBoolean("track-list/$i/selected") ?: false
            val label = when {
                title != null && lang != null -> "$title ($lang)"
                title != null -> title
                lang != null -> lang
                else -> "Track $id"
            }
            list.add(MpvTrackItem(id = id, type = type, label = label, selected = selected))
        }
        tracks = list
        activeAid = MPVLib.getPropertyString("aid")?.toIntOrNull() ?: -1
        activeSid = MPVLib.getPropertyString("sid")?.toIntOrNull() ?: -1
    }

    fun exitPlayer() {
        persistProgress()
        onBack()
    }

    fun seekBy(deltaSeconds: Double) {
        if (!mpvInitialized) return
        MPVLib.command(arrayOf("seek", deltaSeconds.toString(), "relative"))
    }

    fun adjustVolume(delta: Int) {
        if (!mpvInitialized) return
        val next = (volume + delta).coerceIn(0, 150)
        volume = next
        isMuted = false
        MPVLib.setPropertyBoolean("mute", false)
        MPVLib.setPropertyInt("volume", next)
    }

    fun toggleMute() {
        if (!mpvInitialized) return
        val next = !isMuted
        isMuted = next
        MPVLib.setPropertyBoolean("mute", next)
    }

    fun togglePause() {
        if (!mpvInitialized) return
        val next = !isPaused
        MPVLib.setPropertyBoolean("pause", next)
        if (next) persistProgress()
    }

    fun cycleSpeed() {
        if (!mpvInitialized) return
        val next = if (speed >= 2.0) 0.25 else speed + 0.25
        speed = next
        MPVLib.setPropertyDouble("speed", next)
        playerPreferences?.playerSpeed()?.set(next.toFloat())
        playerUpdateText = "${trimSpeed(next)}x"
        pokeControls()
    }

    fun applyAspect(aspect: VideoAspect) {
        if (!mpvInitialized) return
        val (ratio, pan) = when (aspect) {
            VideoAspect.Crop -> -1.0 to 1.0
            VideoAspect.Fit -> -1.0 to 0.0
            VideoAspect.Stretch -> {
                val w = videoSize.width.coerceAtLeast(1)
                val h = videoSize.height.coerceAtLeast(1)
                (w.toDouble() / h.toDouble()) to 0.0
            }
        }
        MPVLib.setPropertyDouble("panscan", pan)
        MPVLib.setPropertyDouble("video-aspect-override", ratio)
        aspectMode = aspect
        playerPreferences?.aspectState()?.set(aspect)
        playerUpdateText = when (aspect) {
            VideoAspect.Crop -> "Crop"
            VideoAspect.Fit -> "Fit"
            VideoAspect.Stretch -> "Stretch"
        }
        pokeControls()
    }

    fun cycleAspect() {
        val next = when (aspectMode) {
            VideoAspect.Fit -> VideoAspect.Stretch
            VideoAspect.Stretch -> VideoAspect.Crop
            VideoAspect.Crop -> VideoAspect.Fit
        }
        applyAspect(next)
    }

    fun cycleRotate() {
        if (!mpvInitialized) return
        videoRotateDeg = (videoRotateDeg + 90) % 360
        MPVLib.setPropertyInt("video-rotate", videoRotateDeg)
        pokeControls()
    }

    fun refreshChapters() {
        if (!mpvInitialized) return
        val count = MPVLib.getPropertyInt("chapter-list/count") ?: 0
        val list = ArrayList<PlayerChapter>(count)
        for (i in 0 until count) {
            val t = MPVLib.getPropertyDouble("chapter-list/$i/time") ?: continue
            val title = MPVLib.getPropertyString("chapter-list/$i/title").orEmpty()
            list.add(PlayerChapter(start = t, name = title))
        }
        chapters = list
    }

    fun pickExternalSubtitle() {
        if (!mpvInitialized) return
        kotlin.concurrent.thread(isDaemon = true, name = "desktop-sub-picker") {
            val picked = desktop.util.NativeFileDialogs.pickFile(
                title = "Load external subtitle",
                extensions = listOf("ass", "ssa", "srt", "vtt", "sub"),
            ) ?: return@thread
            SwingUtilities.invokeLater {
                MPVLib.command(arrayOf("sub-add", picked.absolutePath, "select"))
                context.toast("Loaded subtitle: ${picked.name}")
            }
        }
    }

    fun savedJimakuSubtitles(episodeId: Long): List<File> =
        File(context.filesDir, "jimaku_subtitles/$episodeId").listFiles()
            ?.filter {
                it.isFile && it.length() > 0 &&
                    it.extension.lowercase() in setOf("srt", "ass", "ssa", "vtt", "sub")
            }
            ?.sortedBy { it.name }
            .orEmpty()

    /**
     * Subtitle files bundled with the episode's download (`_subs` folder via
     * DownloadedSubtitleLoader, matching Android's restoreDownloadedSubtitle)
     * plus previously downloaded Jimaku subtitles for this episode.
     */
    fun resolveLocalSubtitles(
        loadedAnime: Anime,
        loadedEp: Episode,
        loadedEpisodes: List<Episode>,
        source: AnimeSource,
    ): List<LocalSubtitleFile> {
        val result = ArrayList<LocalSubtitleFile>()
        val position = DownloadedSubtitles.positionsForEpisodes(loadedEpisodes)[loadedEp.id] ?: 0
        runCatching {
            downloadedSubtitleLoader.findForPosition(loadedAnime.title, source, position)
        }.getOrNull()?.let { file ->
            val path = file.filePath ?: file.uri.path
            if (!path.isNullOrBlank() && File(path).isFile) {
                result += LocalSubtitleFile(path, file.name ?: File(path).name)
            }
        }
        savedJimakuSubtitles(loadedEp.id).forEach { file ->
            result += LocalSubtitleFile(file.absolutePath, file.name)
        }
        return result
    }

    fun currentJimakuGuess(): JimakuMediaGuess {
        val overrideTitle = subtitlePreferences.jimakuTitleForAnime(anime?.id).get().trim()
        val candidates = listOfNotNull(
            anime?.title,
            displayTitle.takeIf { it.isNotBlank() && it != "Video Player" },
            displaySubtitle.takeIf { it.isNotBlank() },
            currentEpisode?.name,
            currentPlayback?.title?.takeIf { it.isNotBlank() },
            currentPlayback?.subtitle?.takeIf { it.isNotBlank() },
        )
        val parsedCandidates = candidates.mapNotNull(::guessJimakuMedia)
        val parsed = parsedCandidates.firstOrNull { it.season != null || it.episode != null }
            ?: parsedCandidates.firstOrNull()
        val title = overrideTitle
            .ifBlank { anime?.title.orEmpty() }
            .ifBlank { parsed?.title.orEmpty() }
            .ifBlank { displayTitle }
        val episode = currentEpisode?.episodeNumber
            ?.takeIf { it >= 0f }
            ?.toInt()
            ?: parsed?.episode
        return JimakuMediaGuess(title.trim(), episode, parsed?.season)
    }

    suspend fun loadJimakuFilesForGuess(
        apiKey: String,
        entry: JimakuEntry,
        guess: JimakuMediaGuess,
    ): List<JimakuFile> {
        return jimakuApi.getFiles(apiKey, entry.id, guess.episode)
            .matchedSrtFiles(guess, episodeFiltered = guess.episode != null)
            .ifEmpty {
                if (guess.episode == null) {
                    emptyList()
                } else {
                    jimakuApi.getFiles(apiKey, entry.id, null)
                        .matchedSrtFiles(guess, episodeFiltered = false)
                }
            }
            .distinctBy { it.url }
    }

    fun searchJimakuSubtitles() {
        val apiKey = subtitlePreferences.jimakuApiKey().get().trim()
        if (apiKey.isBlank()) {
            jimakuState = JimakuUiState.ApiKeyRequired
            return
        }
        val guess = currentJimakuGuess()
        if (guess.title.isBlank()) {
            jimakuState = JimakuUiState.Error("Set a Jimaku title before searching")
            return
        }
        jimakuState = JimakuUiState.Searching(guess.displayName())
        scope.launch {
            try {
                val entries = withContext(Dispatchers.IO) { jimakuApi.searchEntries(apiKey, guess.title) }
                if (entries.isEmpty()) {
                    jimakuState = JimakuUiState.Error("No Jimaku entries found for \"${guess.title}\"")
                    return@launch
                }
                val entry = selectBestJimakuEntry(entries, guess.title) ?: entries.first()
                jimakuState = JimakuUiState.LoadingFiles(entry)
                val files = withContext(Dispatchers.IO) { loadJimakuFilesForGuess(apiKey, entry, guess) }
                jimakuState = if (files.isEmpty()) {
                    JimakuUiState.Error("No matching SRT Jimaku subtitles found for ${entry.name}")
                } else {
                    JimakuUiState.FileResults(entry, files)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                jimakuState = JimakuUiState.Error(e.message ?: "Jimaku search failed")
            }
        }
    }

    fun loadJimakuEntryFiles(entry: JimakuEntry) {
        val apiKey = subtitlePreferences.jimakuApiKey().get().trim()
        val guess = currentJimakuGuess()
        jimakuState = JimakuUiState.LoadingFiles(entry)
        scope.launch {
            try {
                val files = withContext(Dispatchers.IO) { loadJimakuFilesForGuess(apiKey, entry, guess) }
                jimakuState = if (files.isEmpty()) {
                    JimakuUiState.Error("No matching SRT Jimaku subtitles found for ${entry.name}")
                } else {
                    JimakuUiState.FileResults(entry, files)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                jimakuState = JimakuUiState.Error(e.message ?: "Failed to load Jimaku subtitles")
            }
        }
    }

    fun saveJimakuApiKeyAndSearch(apiKey: String) {
        val trimmed = apiKey.trim()
        if (trimmed.isBlank()) return
        subtitlePreferences.jimakuApiKey().set(trimmed)
        jimakuEditingApiKey = false
        jimakuState = JimakuUiState.Idle
        searchJimakuSubtitles()
    }

    fun selectSubtitleById(id: Int) {
        mpvView.sid = id
        activeSid = id
    }

    fun selectSubtitleByTitle(title: String) {
        runCatching {
            val count = MPVLib.getPropertyInt("track-list/count") ?: 0
            for (i in 0 until count) {
                if (MPVLib.getPropertyString("track-list/$i/type") != "sub") continue
                if (MPVLib.getPropertyString("track-list/$i/title") == title) {
                    val id = MPVLib.getPropertyInt("track-list/$i/id") ?: continue
                    selectSubtitleById(id)
                    return
                }
            }
        }.onFailure { System.err.println("[desktop-player] selectSubtitleByTitle failed: $it") }
    }

    fun downloadJimakuFile(file: JimakuFile) {
        val apiKey = subtitlePreferences.jimakuApiKey().get().trim()
        val epId = currentEpisode?.id
        jimakuState = JimakuUiState.Downloading(file)
        scope.launch {
            try {
                val targetDir = if (epId != null && epId > 0) {
                    File(context.filesDir, "jimaku_subtitles/$epId")
                } else {
                    File(context.cacheDir, "jimaku_subtitles")
                }
                val saved = withContext(Dispatchers.IO) { jimakuApi.downloadFile(apiKey, file, targetDir) }
                if (currentEpisode?.id == epId) {
                    MPVLib.command(arrayOf("sub-add", saved.absolutePath, "cached", file.name))
                    selectSubtitleByTitle(file.name)
                }
                refreshTracks()
                jimakuState = JimakuUiState.Done("Jimaku subtitle added: ${file.name}")
                context.toast("Jimaku subtitle added: ${file.name}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                jimakuState = JimakuUiState.Error(e.message ?: "Failed to download Jimaku subtitle")
            }
        }
    }

    fun pauseForSubtitleLookup() {
        if (!mpvInitialized) return
        resumeAfterLookup = !isPaused
        if (!isPaused) {
            MPVLib.setPropertyBoolean("pause", true)
        }
    }

    fun closeSubtitleLookup() {
        lookupRequest = null
        if (resumeAfterLookup && mpvInitialized) {
            MPVLib.setPropertyBoolean("pause", false)
        }
        resumeAfterLookup = false
    }

    fun openSubtitleLookup(request: SubtitleLookupRequest) {
        if (lookupRequest != null) {
            closeSubtitleLookup()
            return
        }
        pauseForSubtitleLookup()
        lookupRequest = PlayerSubtitleLookupUi(
            lookupString = request.lookupString,
            fullText = request.fullText,
            charOffset = request.charOffset,
            anchorX = request.anchorX,
            anchorY = request.anchorY,
            anchorWidth = request.anchorWidth,
            anchorHeight = request.anchorHeight,
            geometry = request.nativeRectangles,
        )
    }

    /**
     * Android's tap-on-native-subtitle dictionary lookup: the MPV fork exposes
     * `sub-text-geometry`; translate the canvas click into window coordinates
     * (the desktop video area sits below the top bar).
     */
    fun lookupSubtitleAt(x: Float, y: Float, width: Int, height: Int): Boolean {
        if (lookupRequest != null) {
            closeSubtitleLookup()
            return true
        }
        val request = sequenceOf("sub-text-geometry", "secondary-sub-text-geometry")
            .mapNotNull { property ->
                NativeSubtitleGeometry.parse(MPVLib.getPropertyString(property))
                    ?.lookupAt(x, y, width, height, property)
            }
            .firstOrNull() ?: return false
        openSubtitleLookup(
            request.copy(
                anchorX = request.anchorX + videoOrigin.x,
                anchorY = request.anchorY + videoOrigin.y,
                lineLeft = request.lineLeft + videoOrigin.x,
                lineTop = request.lineTop + videoOrigin.y,
            ),
        )
        return true
    }

    fun lookupCurrentSubtitle() {
        val text = sequenceOf("sub-text", "secondary-sub-text")
            .mapNotNull { property -> MPVLib.getPropertyString(property)?.takeIf { it.isNotBlank() } }
            .firstOrNull()
        if (text == null) {
            context.toast("No active subtitle line to look up")
            return
        }
        val lookup = extractOcrLookupString(text, 0).take(80).trim()
        if (lookup.isBlank()) return
        val w = videoSize.width.coerceAtLeast(1280).toFloat()
        val h = videoSize.height.coerceAtLeast(720).toFloat()
        openSubtitleLookup(
            SubtitleLookupRequest(
                lookupString = lookup,
                fullText = text,
                charOffset = 0,
                tapCharOffset = 0,
                lineText = text,
                lineIndex = 0,
                lineStartOffset = 0,
                anchorX = videoOrigin.x + w * 0.25f,
                anchorY = videoOrigin.y + h * 0.80f,
                anchorWidth = w * 0.5f,
                anchorHeight = h * 0.1f,
                lineLeft = videoOrigin.x + w * 0.25f,
                lineTop = videoOrigin.y + h * 0.80f,
                lineWidth = w * 0.5f,
                lineHeight = h * 0.1f,
            ),
        )
    }

    BackHandler {
        when {
            lookupRequest != null -> closeSubtitleLookup()
            jimakuDialogOpen -> {
                jimakuDialogOpen = false
                jimakuState = JimakuUiState.Idle
            }
            showEpisodesDialog -> showEpisodesDialog = false
            showSubtitleDialog -> showSubtitleDialog = false
            showAudioDialog -> showAudioDialog = false
            speedMenuOpen -> speedMenuOpen = false
            isFullscreen -> onToggleFullscreen()
            else -> exitPlayer()
        }
    }

    // Initialize libmpv once and attach event observer.
    DisposableEffect(mpvView) {
        val observer = object : MPVLib.EventObserver {
            private fun addTrack(command: String, track: Track, playback: ResolvedPlayback, flag: String = "auto") {
                val useProxy = System.getProperty("os.name").lowercase().contains("win")
                val target = if (useProxy && track.url.startsWith("https://", true)) {
                    streamProxy.wrap(track.url, playback.headers)
                } else {
                    track.url
                }
                MPVLib.command(arrayOf(command, target, flag, track.lang))
            }

            override fun eventProperty(property: String) {
                if (property == "track-list") {
                    SwingUtilities.invokeLater { refreshTracks() }
                }
            }

            override fun eventProperty(property: String, value: Long) {
                SwingUtilities.invokeLater {
                    when (property) {
                        "duration" -> duration = value.toDouble().coerceAtLeast(0.0)
                        "volume" -> volume = value.toInt().coerceIn(0, 200)
                    }
                }
            }

            override fun eventProperty(property: String, value: Boolean) {
                SwingUtilities.invokeLater {
                    when (property) {
                        "pause" -> isPaused = value
                        "eof-reached" -> if (value) persistProgress()
                    }
                }
            }

            override fun eventProperty(property: String, value: String) {
                SwingUtilities.invokeLater {
                    when (property) {
                        "aid" -> activeAid = value.toIntOrNull() ?: -1
                        "sid" -> activeSid = value.toIntOrNull() ?: -1
                    }
                }
            }

            override fun eventProperty(property: String, value: Double) {
                SwingUtilities.invokeLater {
                    when (property) {
                        "time-pos" -> if (!isSeekingSlider) timePos = value.coerceAtLeast(0.0)
                        "speed" -> speed = value
                    }
                }
            }

            override fun event(eventId: Int) {
                if (eventId == MPVLib.mpvEventId.MPV_EVENT_FILE_LOADED) {
                    val loaded = currentPlayback
                    val separateAudio = !loaded?.externalAudio.isNullOrEmpty() &&
                        MPVLib.getPropertyString("aid")?.toIntOrNull() == null
                    if (loaded != null) {
                        // Streams without sound of their own come with it as a separate file.
                        if (separateAudio) addTrack("audio-add", loaded.externalAudio.first(), loaded, "select")
                        loaded.externalSubs.forEach { addTrack("sub-add", it, loaded) }
                        loaded.localSubs.forEach { sub ->
                            MPVLib.command(arrayOf("sub-add", sub.path, "auto", sub.title))
                        }
                        if (loaded.localSubs.isNotEmpty()) {
                            val localSubTitle = loaded.localSubs.first().title
                            scope.launch {
                                kotlinx.coroutines.delay(350)
                                if (activeSid == -1) {
                                    selectSubtitleByTitle(localSubTitle)
                                    refreshTracks()
                                }
                            }
                        }
                        if (loaded.resumeSeconds > 5.0) {
                            MPVLib.command(arrayOf("seek", loaded.resumeSeconds.toString(), "absolute"))
                        }
                    }
                    MPVLib.setPropertyBoolean("pause", false)
                    SwingUtilities.invokeLater {
                        loadingMessage = null
                        errorMessage = null
                        isPaused = false
                        duration = MPVLib.getPropertyDouble("duration") ?: duration
                        refreshTracks()
                    }
                    // Opening them takes a while, so the remaining ones don't hold up the playback.
                    loaded?.externalAudio?.drop(if (separateAudio) 1 else 0)
                        ?.forEach { addTrack("audio-add", it, loaded) }
                } else if (eventId == MPVLib.mpvEventId.MPV_EVENT_END_FILE) {
                    SwingUtilities.invokeLater {
                        persistProgress()
                    }
                }
            }

            override fun efEvent(err: String?) {
                if (!err.isNullOrBlank()) {
                    SwingUtilities.invokeLater {
                        loadingMessage = null
                        errorMessage = "Playback failed: $err"
                    }
                }
            }
        }

        val ok = runCatching {
            val configDir = ensureMpvAssets(context)
            val cacheDir = File(context.cacheDir, "mpv").apply { mkdirs() }
            MPVLib.addObserver(observer)
            mpvView.initialize(configDir.absolutePath, cacheDir.absolutePath, logLvl = "warn")
            // Ensure an audible default volume on desktop.
            volume = MPVLib.getPropertyInt("volume") ?: 100
            mpvInitialized = true
        }.onFailure { err ->
            System.err.println("[desktop-player] MPV init failed: $err")
            err.printStackTrace()
            loadingMessage = null
            errorMessage = "MPV failed to initialize: ${err.message ?: err}"
        }.isSuccess

        onDispose {
            persistProgress()
            streamProxy.close()
            if (ok) {
                MPVLib.removeObserver(observer)
                runCatching {
                    mpvView.isExiting = true
                    mpvView.dispatchSurfaceDestroyed()
                    mpvView.destroyPlayer()
                }.onFailure { err ->
                    System.err.println("[desktop-player] MPV destroy error: $err")
                }
            }
        }
    }

    val dialogOpen = showEpisodesDialog || showSubtitleDialog || showAudioDialog || jimakuDialogOpen

    // Keyboard shortcuts while player is active.
    DisposableEffect(mpvInitialized, isPaused, volume, isMuted, dialogOpen) {
        val prev = DesktopReaderInput.keyHandler
        DesktopReaderInput.keyHandler = { key ->
            if (dialogOpen) false else when (key) {
                Key.Spacebar -> { togglePause(); true }
                Key.DirectionLeft -> { seekBy(-5.0); true }
                Key.DirectionRight -> { seekBy(5.0); true }
                Key.DirectionUp -> { adjustVolume(5); true }
                Key.DirectionDown -> { adjustVolume(-5); true }
                Key.M -> { toggleMute(); true }
                Key.L -> { lookupCurrentSubtitle(); true }
                Key.F, Key.F11 -> { onToggleFullscreen(); true }
                else -> false
            }
        }
        onDispose {
            DesktopReaderInput.keyHandler = prev
        }
    }

    // Resolve standalone URL or anime episode URL whenever activeEpisodeId changes.
    LaunchedEffect(animeId, activeEpisodeId, standaloneUrl) {
        errorMessage = null
        loadingMessage = "Resolving stream..."
        timePos = 0.0
        duration = 0.0
        tracks = emptyList()

        if (!standaloneUrl.isNullOrBlank()) {
            val resolved = ResolvedPlayback(
                url = standaloneUrl,
                title = standaloneTitle ?: standaloneUrl.substringAfterLast('/').substringAfterLast('\\'),
            )
            displayTitle = resolved.title
            displaySubtitle = ""
            currentPlayback = resolved
            pendingPlayback = resolved
            return@LaunchedEffect
        }

        val targetAnimeId = animeId
        val targetEpisodeId = activeEpisodeId
        if (targetAnimeId == null || targetEpisodeId == null) {
            loadingMessage = null
            errorMessage = "Missing anime/episode target."
            return@LaunchedEffect
        }

        val resolved = withContext(Dispatchers.IO) {
            val loadedAnime = anime ?: getAnime.await(targetAnimeId)
                ?: return@withContext Result.failure<ResolvedPlayback>(IllegalStateException("Anime not found."))
            val loadedEpisodes = if (episodeList.isEmpty()) {
                getEpisodesByAnimeId.await(targetAnimeId).sortedBy { it.episodeNumber }
            } else {
                episodeList
            }
            val loadedEp = getEpisode.await(targetEpisodeId)
                ?: loadedEpisodes.firstOrNull { it.id == targetEpisodeId }
                ?: return@withContext Result.failure(IllegalStateException("Episode not found."))
            val source = sourceManager.getOrStub(loadedAnime.source)

            val hosters: List<Hoster> = if (!usedInitialHostList && !initialHostListJson.isNullOrBlank()) {
                usedInitialHostList = true
                runCatching { initialHostListJson.toHosterList() }.getOrDefault(emptyList())
            } else {
                EpisodeLoader.getHosters(loadedEp, loadedAnime, source)
            }
            if (hosters.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("No streams returned by source."))
            }

            val video: Video? = if (initialHostIndex != null && initialVidIndex != null) {
                val selectedHoster = hosters.getOrNull(initialHostIndex)
                val selectedVideo = selectedHoster?.videoList?.getOrNull(initialVidIndex)
                if (selectedVideo != null) {
                    if (selectedVideo.videoUrl.isNotBlank()) selectedVideo else HosterLoader.getResolvedVideo(source, selectedVideo)
                } else {
                    HosterLoader.getBestVideo(source, hosters)
                }
            } else {
                HosterLoader.getBestVideo(source, hosters)
            }

            if (video == null || video.videoUrl.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Could not resolve a playable video URL."))
            }

            anime = loadedAnime
            episodeList = loadedEpisodes
            currentEpisode = loadedEp
            val localSubs = resolveLocalSubtitles(loadedAnime, loadedEp, loadedEpisodes, source)

            val headerPairs = video.headers?.let { h ->
                (0 until h.size).map { i -> h.name(i) to h.value(i) }
            } ?: emptyList()
            val resumeSec = if (!loadedEp.seen && loadedEp.lastSecondSeen > 5L) {
                loadedEp.lastSecondSeen.toDouble()
            } else {
                0.0
            }
            Result.success(
                ResolvedPlayback(
                    url = video.videoUrl,
                    title = loadedAnime.title,
                    subtitle = loadedEp.name,
                    headers = headerPairs,
                    externalAudio = video.audioTracks,
                    externalSubs = video.subtitleTracks,
                    resumeSeconds = resumeSec,
                    sourceLang = source.lang.orEmpty(),
                    localSubs = localSubs,
                ),
            )
        }

        resolved.onSuccess { playback ->
            displayTitle = playback.title
            displaySubtitle = playback.subtitle
            currentPlayback = playback
            currentSourceLang = playback.sourceLang
            pendingPlayback = playback
        }.onFailure { err ->
            loadingMessage = null
            errorMessage = err.message ?: "Failed to load episode."
        }
    }

    // Load the resolved URL once both libmpv and the native AWT Canvas HWND are ready.
    LaunchedEffect(mpvInitialized, canvasReady, pendingPlayback) {
        val playback = pendingPlayback ?: return@LaunchedEffect
        if (!mpvInitialized || !canvasReady) return@LaunchedEffect
        pendingPlayback = null

        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        val targetUrl = if (isWindows && playback.url.startsWith("https://", ignoreCase = true)) {
            streamProxy.clearSession()
            MPVLib.setOptionString("http-header-fields", "")
            streamProxy.wrap(playback.url, playback.headers)
        } else {
            val headerLines = playback.headers.joinToString(",") { (k, v) -> "$k: $v" }
            MPVLib.setOptionString("http-header-fields", headerLines)
            playback.url
        }
        loadingMessage = "Buffering..."
        mpvView.loadFileWhenSurfaceReady(targetUrl)
    }

    val currentIdx = episodeList.indexOfFirst { it.id == activeEpisodeId }
    val prevEp = if (currentIdx > 0) episodeList[currentIdx - 1] else null
    val nextEp = if (currentIdx in 0 until episodeList.lastIndex) episodeList[currentIdx + 1] else null
    val audioTracks = tracks.filter { it.type == "audio" }
    val subTracks = tracks.filter { it.type == "sub" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0C0D10)),
    ) {
        // Top app bar (Android player overlay style).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = ::exitPlayer) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White,
                )
            }
            Column(modifier = Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(
                    text = displayTitle,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (displaySubtitle.isNotBlank()) {
                    Text(
                        text = displaySubtitle,
                        color = Color(0xFFB9BCC8),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(
                onClick = ::lookupCurrentSubtitle,
                enabled = mpvInitialized && subTracks.isNotEmpty(),
            ) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = "Look up subtitle line",
                    tint = if (mpvInitialized && subTracks.isNotEmpty()) Color.White else Color(0xFF555762),
                )
            }
            IconButton(onClick = onToggleFullscreen) {
                Icon(
                    if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                    contentDescription = "Toggle fullscreen",
                    tint = Color.White,
                )
            }
        }

        // Video surface hosted in a heavyweight AWT Canvas (native HWND / X11 ID -> mpv wid).
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.Black)
                .onGloballyPositioned { coords ->
                    videoOrigin = coords.positionInRoot()
                    videoSize = coords.size
                },
        ) {
            SwingPanel(
                modifier = Modifier.fillMaxSize(),
                factory = {
                    MpvHostCanvas(
                        mpvView = mpvView,
                        onReadyChanged = { ready -> canvasReady = ready },
                        onTap = { x, y, w, h ->
                            if (!lookupSubtitleAt(x, y, w, h)) {
                                togglePause()
                            }
                        },
                        onDoubleTap = { _, _, _, _ -> onToggleFullscreen() },
                    ).also { canvas ->
                        canvas.addHierarchyListener {
                            playerWindow = SwingUtilities.getWindowAncestor(canvas) as? JFrame
                        }
                    }
                },
            )
        }

        // Status strip while resolving / buffering / failed.
        val statusLine = when {
            errorMessage != null -> errorMessage
            loadingMessage != null -> loadingMessage
            else -> null
        }
        if (statusLine != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF15161C))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (errorMessage == null) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = statusLine,
                    color = if (errorMessage != null) MaterialTheme.colorScheme.error else Color(0xFFD0D2DC),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Bottom control panel (seek bar + transport + tracks/volume).
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF111218))
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
        ) {
            val shownPos = if (isSeekingSlider) sliderPos else timePos
            val maxDur = duration.coerceAtLeast(1.0)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatTime(shownPos),
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.width(56.dp),
                )
                Slider(
                    value = shownPos.toFloat().coerceIn(0f, maxDur.toFloat()),
                    onValueChange = {
                        isSeekingSlider = true
                        sliderPos = it.toDouble()
                    },
                    onValueChangeFinished = {
                        val target = sliderPos
                        isSeekingSlider = false
                        timePos = target
                        if (mpvInitialized) {
                            MPVLib.command(arrayOf("seek", target.toString(), "absolute"))
                        }
                    },
                    valueRange = 0f..maxDur.toFloat(),
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = Color(0xFF3B3B47),
                    ),
                )
                Text(
                    text = formatTime(duration),
                    color = Color(0xFFB9BCC8),
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(56.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left: playback speed (Android bottom-left control).
                Box(Modifier.onGloballyPositioned { speedButtonBounds = it.boundsInRoot() }) {
                    TextButton(
                        onClick = { speedMenuOpen = true },
                        enabled = mpvInitialized,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "${trimSpeed(speed)}x",
                            color = if (mpvInitialized) Color.White else Color(0xFF6B6D77),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Center transport: previous, -10s, play/pause, +10s, next.
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerIconButton(
                        icon = Icons.Default.SkipPrevious,
                        description = "Previous episode",
                        enabled = prevEp != null,
                        size = 28.dp,
                    ) {
                        if (prevEp != null) {
                            persistProgress()
                            activeEpisodeId = prevEp.id
                        }
                    }
                    PlayerIconButton(
                        icon = Icons.Default.Replay10,
                        description = "Back 10 seconds",
                        enabled = mpvInitialized,
                        size = 26.dp,
                    ) { seekBy(-10.0) }
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 10.dp)
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(
                                if (mpvInitialized) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    Color(0xFF2A2B34)
                                },
                            )
                            .clickable(enabled = mpvInitialized, onClick = ::togglePause),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = if (isPaused) "Play" else "Pause",
                            tint = if (mpvInitialized) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                Color(0xFF6B6D77)
                            },
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    PlayerIconButton(
                        icon = Icons.Default.Forward10,
                        description = "Forward 10 seconds",
                        enabled = mpvInitialized,
                        size = 26.dp,
                    ) { seekBy(10.0) }
                    PlayerIconButton(
                        icon = Icons.Default.SkipNext,
                        description = "Next episode",
                        enabled = nextEp != null,
                        size = 28.dp,
                    ) {
                        if (nextEp != null) {
                            persistProgress()
                            activeEpisodeId = nextEp.id
                        }
                    }
                }

                // Right: episodes, audio, subtitles, mute + volume.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (episodeList.isNotEmpty()) {
                        PlayerIconButton(
                            icon = Icons.AutoMirrored.Filled.List,
                            description = "Episodes",
                            enabled = true,
                            size = 22.dp,
                        ) { showEpisodesDialog = true }
                    }
                    if (audioTracks.isNotEmpty()) {
                        PlayerIconButton(
                            icon = Icons.Default.Audiotrack,
                            description = "Audio tracks",
                            enabled = mpvInitialized,
                            size = 22.dp,
                        ) { showAudioDialog = true }
                    }
                    PlayerIconButton(
                        icon = Icons.Default.Subtitles,
                        description = "Subtitles",
                        enabled = mpvInitialized,
                        size = 22.dp,
                    ) { showSubtitleDialog = true }
                    PlayerIconButton(
                        icon = if (isMuted || volume == 0) {
                            Icons.AutoMirrored.Filled.VolumeOff
                        } else {
                            Icons.AutoMirrored.Filled.VolumeUp
                        },
                        description = "Mute",
                        enabled = mpvInitialized,
                        size = 22.dp,
                        onClick = ::toggleMute,
                    )
                    Slider(
                        value = (if (isMuted) 0 else volume).toFloat().coerceIn(0f, 150f),
                        onValueChange = {
                            val next = it.toInt()
                            volume = next
                            isMuted = next == 0
                            if (mpvInitialized) {
                                MPVLib.setPropertyBoolean("mute", isMuted)
                                MPVLib.setPropertyInt("volume", next)
                            }
                        },
                        valueRange = 0f..150f,
                        modifier = Modifier.width(84.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = Color(0xFF3B3B47),
                        ),
                    )
                }
            }
        }
    }

    val overlayOwner = playerWindow
    if (overlayOwner == null || !(dialogOpen || speedMenuOpen || lookupRequest != null)) return
    PlayerOverlayWindow(overlayOwner, focusable = dialogOpen) {
        val density = LocalDensity.current
        Box(
            Modifier
                .offset { speedButtonBounds.topLeft.round() }
                .size(with(density) { speedButtonBounds.size.toDpSize() }),
        ) {
            DropdownMenu(
                expanded = speedMenuOpen,
                onDismissRequest = { speedMenuOpen = false },
            ) {
                PLAYBACK_SPEEDS.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                "${trimSpeed(option)}x" + if (option == speed) "  ✓" else "",
                            )
                        },
                        onClick = {
                            speedMenuOpen = false
                            speed = option
                            MPVLib.setPropertyDouble("speed", option)
                        },
                    )
                }
            }
        }

        if (showEpisodesDialog) {
            AlertDialog(
                onDismissRequest = { showEpisodesDialog = false },
                title = { Text("Episodes") },
                text = {
                    Column(
                        modifier = Modifier
                            .widthIn(min = 280.dp)
                            .heightIn(max = 380.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        episodeList.forEach { ep ->
                            val selected = ep.id == activeEpisodeId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        showEpisodesDialog = false
                                        if (!selected) {
                                            persistProgress()
                                            activeEpisodeId = ep.id
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = selected, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = ep.name,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showEpisodesDialog = false }) { Text("Close") }
                },
            )
        }

        if (showSubtitleDialog) {
            AlertDialog(
                onDismissRequest = { showSubtitleDialog = false },
                title = { Text("Subtitles") },
                text = {
                    Column(
                        modifier = Modifier
                            .widthIn(min = 300.dp)
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        DialogChoiceRow(
                            label = "Off",
                            selected = activeSid == -1,
                            onClick = {
                                selectSubtitleById(-1)
                                refreshTracks()
                                showSubtitleDialog = false
                            },
                        )
                        if (subTracks.isEmpty()) {
                            Text(
                                text = "No subtitle tracks yet",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                        subTracks.forEach { track ->
                            DialogChoiceRow(
                                label = track.label,
                                selected = track.id == activeSid,
                                onClick = {
                                    selectSubtitleById(track.id)
                                    refreshTracks()
                                    showSubtitleDialog = false
                                },
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        DialogActionRow(
                            icon = Icons.Default.Subtitles,
                            label = "Add subtitle file…",
                        ) {
                            showSubtitleDialog = false
                            pickExternalSubtitle()
                        }
                        DialogActionRow(
                            icon = Icons.Default.Search,
                            label = "Look up current subtitle line",
                            enabled = subTracks.isNotEmpty(),
                        ) {
                            showSubtitleDialog = false
                            lookupCurrentSubtitle()
                        }
                        DialogActionRow(
                            icon = Icons.Default.Download,
                            label = "Search Jimaku subtitles…",
                        ) {
                            showSubtitleDialog = false
                            val storedKey = subtitlePreferences.jimakuApiKey().get()
                            jimakuApiKeyInput = ""
                            jimakuTitleInput = currentJimakuGuess().title
                            jimakuEditingApiKey = storedKey.isBlank()
                            jimakuState = if (storedKey.isBlank()) JimakuUiState.ApiKeyRequired else JimakuUiState.Idle
                            jimakuDialogOpen = true
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSubtitleDialog = false }) { Text("Close") }
                },
            )
        }

        if (showAudioDialog) {
            AlertDialog(
                onDismissRequest = { showAudioDialog = false },
                title = { Text("Audio") },
                text = {
                    Column(
                        modifier = Modifier
                            .widthIn(min = 280.dp)
                            .heightIn(max = 380.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        audioTracks.forEach { track ->
                            DialogChoiceRow(
                                label = track.label,
                                selected = track.id == activeAid,
                                onClick = {
                                    mpvView.aid = track.id
                                    activeAid = track.id
                                    refreshTracks()
                                    showAudioDialog = false
                                },
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showAudioDialog = false }) { Text("Close") }
                },
            )
        }

        if (jimakuDialogOpen) {
            val storedKey = subtitlePreferences.jimakuApiKey().get().trim()
            AlertDialog(
                onDismissRequest = {
                    jimakuDialogOpen = false
                    jimakuState = JimakuUiState.Idle
                },
                title = { Text("Jimaku subtitles") },
                text = {
                    Column(
                        modifier = Modifier
                            .widthIn(min = 340.dp)
                            .heightIn(max = 460.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (storedKey.isBlank() || jimakuEditingApiKey || jimakuState is JimakuUiState.ApiKeyRequired) {
                            OutlinedTextField(
                                value = jimakuApiKeyInput,
                                onValueChange = { jimakuApiKeyInput = it },
                                label = { Text("Jimaku API key") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = { saveJimakuApiKeyAndSearch(jimakuApiKeyInput) },
                                enabled = jimakuApiKeyInput.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Save key & search")
                            }
                            if (storedKey.isNotBlank()) {
                                TextButton(onClick = {
                                    jimakuEditingApiKey = false
                                    jimakuState = JimakuUiState.Idle
                                }) {
                                    Text("Cancel key change")
                                }
                            }
                        } else {
                            OutlinedTextField(
                                value = jimakuTitleInput,
                                onValueChange = {
                                    jimakuTitleInput = it
                                    subtitlePreferences.jimakuTitleForAnime(anime?.id).set(it)
                                },
                                label = { Text("Jimaku title") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = {
                                        subtitlePreferences.jimakuTitleForAnime(anime?.id).set(jimakuTitleInput)
                                        searchJimakuSubtitles()
                                    },
                                    enabled = jimakuState !is JimakuUiState.Searching &&
                                        jimakuState !is JimakuUiState.LoadingFiles &&
                                        jimakuState !is JimakuUiState.Downloading,
                                ) {
                                    Text("Search")
                                }
                                TextButton(onClick = {
                                    jimakuEditingApiKey = true
                                    jimakuApiKeyInput = ""
                                }) {
                                    Text("Change API key")
                                }
                            }
                        }

                        when (val st = jimakuState) {
                            JimakuUiState.Idle -> {
                                Text(
                                    text = "Search Jimaku for subtitles matching this anime/episode. " +
                                        "Downloaded subtitles are reused automatically next time.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            JimakuUiState.ApiKeyRequired -> {
                                Text(
                                    text = "Enter your Jimaku API key (jimaku.cc account) to search.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            is JimakuUiState.Searching -> JimakuStatusRow("Searching entries for ${st.title}…")
                            is JimakuUiState.LoadingFiles -> JimakuStatusRow("Loading subtitle files for ${st.entry.name}…")
                            is JimakuUiState.Downloading -> JimakuStatusRow("Downloading ${st.file.name}…")
                            is JimakuUiState.EntryResults -> {
                                Text("Pick the matching entry:", style = MaterialTheme.typography.labelLarge)
                                st.entries.forEach { entry ->
                                    val label = listOfNotNull(
                                        entry.name,
                                        entry.englishName?.takeIf { it.isNotBlank() && it != entry.name },
                                    ).joinToString(" / ")
                                    DialogActionRow(
                                        icon = Icons.Default.Subtitles,
                                        label = label,
                                    ) { loadJimakuEntryFiles(entry) }
                                }
                            }
                            is JimakuUiState.FileResults -> {
                                Text(
                                    "${st.entry.name} — pick a subtitle file:",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                st.files.forEach { file ->
                                    DialogActionRow(
                                        icon = Icons.Default.Download,
                                        label = "${file.name} (${formatFileSize(file.size)})",
                                    ) { downloadJimakuFile(file) }
                                }
                            }
                            is JimakuUiState.Done -> {
                                Text(
                                    text = st.message,
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            is JimakuUiState.Error -> {
                                Text(
                                    text = st.message,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (storedKey.isNotBlank() && jimakuTitleInput.isNotBlank()) {
                                    DialogActionRow(
                                        icon = Icons.Default.Search,
                                        label = "Retry search",
                                    ) {
                                        subtitlePreferences.jimakuTitleForAnime(anime?.id).set(jimakuTitleInput)
                                        searchJimakuSubtitles()
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        jimakuDialogOpen = false
                        jimakuState = JimakuUiState.Idle
                    }) {
                        Text("Close")
                    }
                },
            )
        }

        val lookup = lookupRequest
        if (lookup != null) {
            val activeProfile = remember(anime?.id, anime?.source, currentSourceLang) {
                dictionaryPreferences.profileResolver.resolve(
                    animeId = anime?.id ?: 0L,
                    sourceId = anime?.source ?: 0L,
                    sourceLang = currentSourceLang,
                )
            }
            LaunchedEffect(activeProfile) {
                DictionaryNativeWarmup.warm(context)
                withContext(Dispatchers.IO) {
                    runCatching {
                        dictionaryRepository.warmUp(getDictionaryPaths(context, activeProfile), activeProfile.id)
                    }
                }
            }
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { closeSubtitleLookup() } })
            OcrLookupPopup(
                visible = true,
                lookupString = lookup.lookupString,
                fullText = lookup.fullText,
                charOffset = lookup.charOffset,
                onDismiss = { closeSubtitleLookup() },
                repository = dictionaryRepository,
                anchorX = lookup.anchorX,
                anchorY = lookup.anchorY,
                anchorWidth = lookup.anchorWidth,
                anchorHeight = lookup.anchorHeight,
                isVertical = false,
                activeProfile = activeProfile,
                type = "anime",
                mediaInfo = chimahon.MediaInfo(
                    mangaTitle = anime?.title.orEmpty(),
                    chapterName = currentEpisode?.name.orEmpty(),
                ),
                onRequestScreenshot = { captureVideoFrame(context.cacheDir) },
                onRequestCover = { anime?.let { loadCoverBytes(it) } },
                usePopup = false,
                onTermMatched = { count, offset ->
                    lookupRequest = lookupRequest?.copy(
                        matchedCharCount = count,
                        matchOffset = offset,
                    )
                },
                titleId = anime?.id?.toString(),
            )
        }
    }
}

/** Current frame without subtitles, as in Android's MediaCaptureService. */
private suspend fun captureVideoFrame(cacheDir: File): Bitmap? = withContext(Dispatchers.IO) {
    val frameFile = File(cacheDir, "${System.nanoTime()}_mpv_frame.png")
    try {
        MPVLib.command(arrayOf("screenshot-to-file", frameFile.absolutePath, "video"))
        if (frameFile.isFile) BitmapFactory.decodeFile(frameFile.absolutePath) else null
    } finally {
        frameFile.delete()
    }
}

private suspend fun loadCoverBytes(anime: Anime): ByteArray? = withContext(Dispatchers.IO) {
    val coverCache = Injekt.get<AnimeCoverCache>()
    val coverFile = coverCache.getCustomCoverFile(anime.id).takeIf { it.isFile }
        ?: coverCache.getCoverFile(anime.thumbnailUrl)?.takeIf { it.isFile }
    coverFile?.readBytes()
}

private fun formatTime(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0L)
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private fun trimSpeed(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()

@Composable
private fun PlayerIconButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    size: Dp,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (enabled) Color.White else Color(0xFF555762),
            modifier = Modifier.size(size),
        )
    }
}

@Composable
private fun DialogChoiceRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DialogActionRow(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun JimakuStatusRow(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = text,
            color = Color(0xFFD0D2DC),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private fun formatFileSize(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }
}
