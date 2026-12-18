package desktop.player

import android.content.Context
import android.util.AttributeSet
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import chimahon.novel.data.FontManager
import desktop.input.DesktopReaderInput
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.ui.player.AniyomiMPVView
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import eu.kanade.tachiyomi.ui.player.loader.HosterLoader
import eu.kanade.tachiyomi.util.system.toast
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.domain.entries.anime.interactor.GetAnime
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.episode.interactor.GetEpisode
import tachiyomi.domain.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.domain.episode.interactor.UpdateEpisode
import tachiyomi.domain.episode.model.Episode
import tachiyomi.domain.episode.model.EpisodeUpdate
import tachiyomi.domain.source.anime.service.AnimeSourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.awt.Canvas
import java.awt.Color as AwtColor
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.io.File
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.math.roundToLong

private val EMPTY_ATTRS = object : AttributeSet {}

private val PLAYBACK_SPEEDS = listOf(0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0)

private data class MpvTrackItem(
    val id: Int,
    val type: String,
    val label: String,
    val selected: Boolean,
)

private data class ResolvedPlayback(
    val url: String,
    val title: String,
    val subtitle: String = "",
    val headers: List<Pair<String, String>> = emptyList(),
    val externalAudio: List<Track> = emptyList(),
    val externalSubs: List<Track> = emptyList(),
    val resumeSeconds: Double = 0.0,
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
 */
private class MpvHostCanvas(
    private val mpvView: AniyomiMPVView,
    private val onReadyChanged: (Boolean) -> Unit,
) : Canvas() {
    init {
        background = AwtColor.BLACK
        isFocusable = true
        addComponentListener(
            object : ComponentAdapter() {
                override fun componentResized(e: ComponentEvent?) {
                    dispatchCurrentSize()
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
    val sourceManager = remember { Injekt.get<AnimeSourceManager>() }
    val networkHelper = remember { Injekt.get<NetworkHelper>() }
    val streamProxy = remember { MpvStreamProxy(networkHelper.client) }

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
    var audioMenuOpen by remember { mutableStateOf(false) }
    var subMenuOpen by remember { mutableStateOf(false) }

    var mpvInitialized by remember { mutableStateOf(false) }
    var canvasReady by remember { mutableStateOf(false) }
    var pendingPlayback by remember { mutableStateOf<ResolvedPlayback?>(null) }
    var currentPlayback by remember { mutableStateOf<ResolvedPlayback?>(null) }
    var usedInitialHostList by remember { mutableStateOf(false) }

    val mpvView = remember { AniyomiMPVView(context, EMPTY_ATTRS) }

    fun persistProgress() {
        val ep = currentEpisode ?: return
        val dur = duration.roundToLong().coerceAtLeast(0L)
        val pos = timePos.roundToLong().coerceAtLeast(0L)
        if (dur <= 0L && pos <= 0L) return
        val seen = ep.seen || (dur > 0L && pos.toDouble() / dur.toDouble() >= 0.85)
        scope.launch(Dispatchers.IO) {
            updateEpisode.await(
                EpisodeUpdate(
                    id = ep.id,
                    lastSecondSeen = if (seen && dur > 0L && pos >= dur - 2L) 0L else pos,
                    totalSeconds = if (dur > 0L) dur else ep.totalSeconds,
                    seen = seen,
                ),
            )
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

    fun pickExternalSubtitle() {
        if (!mpvInitialized) return
        SwingUtilities.invokeLater {
            val chooser = JFileChooser().apply {
                dialogTitle = "Load external subtitle"
                fileFilter = FileNameExtensionFilter(
                    "Subtitles (*.ass, *.ssa, *.srt, *.vtt, *.sub)",
                    "ass", "ssa", "srt", "vtt", "sub",
                )
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                val path = chooser.selectedFile.absolutePath
                MPVLib.command(arrayOf("sub-add", path, "select"))
                context.toast("Loaded subtitle: ${chooser.selectedFile.name}")
            }
        }
    }

    BackHandler { exitPlayer() }

    // Initialize libmpv once and attach event observer.
    DisposableEffect(mpvView) {
        val observer = object : MPVLib.EventObserver {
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
                    if (loaded != null) {
                        val useProxy = System.getProperty("os.name").lowercase().contains("win")
                        loaded.externalAudio.forEach { audio ->
                            val target = if (useProxy && audio.url.startsWith("https://", true)) {
                                streamProxy.wrap(audio.url, loaded.headers)
                            } else {
                                audio.url
                            }
                            MPVLib.command(arrayOf("audio-add", target, "auto", audio.lang))
                        }
                        loaded.externalSubs.forEach { sub ->
                            val target = if (useProxy && sub.url.startsWith("https://", true)) {
                                streamProxy.wrap(sub.url, loaded.headers)
                            } else {
                                sub.url
                            }
                            MPVLib.command(arrayOf("sub-add", target, "auto", sub.lang))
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

    // Keyboard shortcuts while player is active.
    DisposableEffect(mpvInitialized, isPaused, volume, isMuted) {
        val prev = DesktopReaderInput.keyHandler
        DesktopReaderInput.keyHandler = { key ->
            when (key) {
                Key.Spacebar -> { togglePause(); true }
                Key.DirectionLeft -> { seekBy(-5.0); true }
                Key.DirectionRight -> { seekBy(5.0); true }
                Key.DirectionUp -> { adjustVolume(5); true }
                Key.DirectionDown -> { adjustVolume(-5); true }
                Key.M -> { toggleMute(); true }
                Key.F, Key.F11 -> { onToggleFullscreen(); true }
                Key.Escape -> {
                    if (isFullscreen) onToggleFullscreen() else exitPlayer()
                    true
                }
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
                ),
            )
        }

        resolved.onSuccess { playback ->
            displayTitle = playback.title
            displaySubtitle = playback.subtitle
            currentPlayback = playback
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
            .background(Color.Black),
    ) {
        // Top bar (kept outside the heavyweight HWND so Compose controls always render on top).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF141418))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = ::exitPlayer) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Column(modifier = Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(
                    text = displayTitle,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val statusLine = when {
                    errorMessage != null -> errorMessage!!
                    loadingMessage != null -> loadingMessage!!
                    displaySubtitle.isNotBlank() -> displaySubtitle
                    else -> ""
                }
                if (statusLine.isNotBlank()) {
                    Text(
                        text = statusLine,
                        color = if (errorMessage != null) Color(0xFFFF8A80) else Color(0xFFB0B0BA),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (loadingMessage != null && errorMessage == null) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp).padding(end = 6.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            IconButton(onClick = ::pickExternalSubtitle, enabled = mpvInitialized) {
                Icon(Icons.Default.Subtitles, contentDescription = "Add subtitle", tint = Color.White)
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
        Box(modifier = Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
            SwingPanel(
                modifier = Modifier.fillMaxSize(),
                factory = {
                    MpvHostCanvas(
                        mpvView = mpvView,
                        onReadyChanged = { ready -> canvasReady = ready },
                    )
                },
            )
        }

        // Bottom controls bar (non-overlapping with heavyweight Canvas).
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF141418))
                .padding(horizontal = 12.dp, vertical = 6.dp),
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
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.width(52.dp),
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
                        inactiveTrackColor = Color(0xFF3A3A44),
                    ),
                )
                Text(
                    text = formatTime(duration),
                    color = Color(0xFFB0B0BA),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.width(52.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        enabled = prevEp != null,
                        onClick = {
                            if (prevEp != null) {
                                persistProgress()
                                activeEpisodeId = prevEp.id
                            }
                        },
                    ) {
                        Icon(
                            Icons.Default.SkipPrevious,
                            contentDescription = "Previous episode",
                            tint = if (prevEp != null) Color.White else Color(0xFF55555F),
                        )
                    }
                    IconButton(onClick = { seekBy(-10.0) }, enabled = mpvInitialized) {
                        Icon(Icons.Default.Replay10, contentDescription = "Back 10s", tint = Color.White)
                    }
                    IconButton(onClick = ::togglePause, enabled = mpvInitialized) {
                        Icon(
                            if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = if (isPaused) "Play" else "Pause",
                            tint = Color.White,
                        )
                    }
                    IconButton(onClick = { seekBy(10.0) }, enabled = mpvInitialized) {
                        Icon(Icons.Default.Forward10, contentDescription = "Forward 10s", tint = Color.White)
                    }
                    IconButton(
                        enabled = nextEp != null,
                        onClick = {
                            if (nextEp != null) {
                                persistProgress()
                                activeEpisodeId = nextEp.id
                            }
                        },
                    ) {
                        Icon(
                            Icons.Default.SkipNext,
                            contentDescription = "Next episode",
                            tint = if (nextEp != null) Color.White else Color(0xFF55555F),
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        TextButton(onClick = { speedMenuOpen = true }, enabled = mpvInitialized) {
                            Icon(Icons.Default.Speed, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("${trimSpeed(speed)}x", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                        DropdownMenu(expanded = speedMenuOpen, onDismissRequest = { speedMenuOpen = false }) {
                            PLAYBACK_SPEEDS.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text("${trimSpeed(option)}x") },
                                    onClick = {
                                        speedMenuOpen = false
                                        speed = option
                                        MPVLib.setPropertyDouble("speed", option)
                                    },
                                )
                            }
                        }
                    }

                    if (audioTracks.isNotEmpty()) {
                        Box {
                            IconButton(onClick = { audioMenuOpen = true }) {
                                Icon(Icons.Default.Audiotrack, contentDescription = "Audio track", tint = Color.White)
                            }
                            DropdownMenu(expanded = audioMenuOpen, onDismissRequest = { audioMenuOpen = false }) {
                                audioTracks.forEach { track ->
                                    DropdownMenuItem(
                                        text = { Text((if (track.id == activeAid) "● " else "") + track.label) },
                                        onClick = {
                                            audioMenuOpen = false
                                            mpvView.aid = track.id
                                            activeAid = track.id
                                        },
                                    )
                                }
                            }
                        }
                    }

                    Box {
                        IconButton(onClick = { subMenuOpen = true }, enabled = mpvInitialized) {
                            Icon(Icons.Default.ClosedCaption, contentDescription = "Subtitles", tint = Color.White)
                        }
                        DropdownMenu(expanded = subMenuOpen, onDismissRequest = { subMenuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text((if (activeSid == -1) "● " else "") + "Off") },
                                onClick = {
                                    subMenuOpen = false
                                    mpvView.sid = -1
                                    activeSid = -1
                                },
                            )
                            subTracks.forEach { track ->
                                DropdownMenuItem(
                                    text = { Text((if (track.id == activeSid) "● " else "") + track.label) },
                                    onClick = {
                                        subMenuOpen = false
                                        mpvView.sid = track.id
                                        activeSid = track.id
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Load file...") },
                                onClick = {
                                    subMenuOpen = false
                                    pickExternalSubtitle()
                                },
                            )
                        }
                    }

                    IconButton(onClick = ::toggleMute, enabled = mpvInitialized) {
                        Icon(
                            if (isMuted || volume == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "Mute",
                            tint = Color.White,
                        )
                    }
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
                        modifier = Modifier.width(100.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = Color(0xFF3A3A44),
                        ),
                    )
                }
            }
        }
    }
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
