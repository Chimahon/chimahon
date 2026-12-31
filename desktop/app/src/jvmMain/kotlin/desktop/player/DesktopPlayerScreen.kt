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
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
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
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.data.cache.AnimeCoverCache
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.ui.dictionary.DictionaryNativeWarmup
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryPaths
import android.net.Uri
import dev.vivvvek.seeker.Segment
import eu.kanade.domain.episode.model.toDbEpisode
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.ui.player.AniyomiMPVView
import eu.kanade.tachiyomi.ui.player.Decoder
import eu.kanade.tachiyomi.ui.player.Dialogs
import eu.kanade.tachiyomi.ui.player.Panels
import eu.kanade.tachiyomi.ui.player.PlayerViewModel.JimakuState
import eu.kanade.tachiyomi.ui.player.PlayerViewModel.SubtitleCue
import eu.kanade.tachiyomi.ui.player.PlayerViewModel.VideoTrack
import eu.kanade.tachiyomi.ui.player.Sheets
import eu.kanade.tachiyomi.ui.player.controls.NativeSubtitleGeometry
import eu.kanade.tachiyomi.ui.player.controls.NativeSubtitleRectangle
import eu.kanade.tachiyomi.ui.player.controls.SubtitleLookupRequest
import eu.kanade.tachiyomi.ui.player.controls.components.IndexedSegment
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import eu.kanade.tachiyomi.ui.player.controls.mergedHighlightBounds
import eu.kanade.tachiyomi.ui.player.controls.showPlayerAnkiMediaWarnings
import eu.kanade.tachiyomi.ui.player.getDecoderFromValue
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import eu.kanade.tachiyomi.ui.player.loader.HosterLoader
import eu.kanade.tachiyomi.ui.player.mining.MediaCaptureService
import eu.kanade.tachiyomi.ui.player.mining.SentenceAudioMpvPropertyReader
import eu.kanade.tachiyomi.ui.player.mining.SentenceAudioMpvSnapshotReader
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.AudioChannels
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import eu.kanade.tachiyomi.ui.player.sync.SubtitleAutoSync
import eu.kanade.tachiyomi.ui.player.sync.SubtitleSyncMode
import eu.kanade.tachiyomi.ui.player.utils.AniSkipApi
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils.Companion.getStringRes
import eu.kanade.tachiyomi.ui.player.utils.SubtitleBlurShader
import eu.kanade.tachiyomi.ui.player.utils.SubtitleListEmptyReason
import eu.kanade.tachiyomi.ui.player.utils.SubtitleListTiming
import eu.kanade.tachiyomi.ui.player.utils.SubtitleListTrack
import eu.kanade.tachiyomi.ui.player.utils.applySubtitleRegexFilters
import eu.kanade.tachiyomi.ui.player.utils.decodeSubtitleCues
import eu.kanade.tachiyomi.ui.player.utils.findActiveSubtitleCueMatch
import eu.kanade.tachiyomi.ui.player.utils.isImageSubtitleCodec
import eu.kanade.tachiyomi.ui.player.utils.maxSubtitleCueDuration
import eu.kanade.tachiyomi.ui.player.utils.prepareSubtitleCues
import eu.kanade.tachiyomi.ui.player.utils.subtitleRegexFilterOptions
import kotlinx.serialization.json.Json
import tachiyomi.core.common.i18n.stringResource as contextStringResource
import tachiyomi.domain.track.anime.interactor.GetAnimeTracks
import tachiyomi.i18n.MR
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import tachiyomi.domain.custombuttons.interactor.GetCustomButtons
import tachiyomi.domain.custombuttons.model.CustomButton
import java.io.InputStream
import java.time.format.DateTimeFormatter
import eu.kanade.tachiyomi.ui.player.utils.JimakuApi
import eu.kanade.tachiyomi.ui.player.utils.JimakuEntry
import eu.kanade.tachiyomi.ui.player.utils.JimakuFile
import eu.kanade.tachiyomi.ui.player.utils.JimakuMediaGuess
import eu.kanade.tachiyomi.ui.player.utils.displayName
import eu.kanade.tachiyomi.ui.player.utils.guessJimakuMedia
import eu.kanade.tachiyomi.ui.player.utils.matchedSubtitleFiles
import eu.kanade.tachiyomi.ui.player.utils.selectJimakuEntries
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
    val lang: String? = null,
    val codec: String? = null,
    val externalFilename: String? = null,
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
    val cueStartSeconds: Double? = null,
    val cueEndSeconds: Double? = null,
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

    // Write user mpv.conf / input.conf into configDir (matching Android PlayerActivity.setupPlayerMPV).
    runCatching {
        val advancedPrefs = Injekt.get<AdvancedPlayerPreferences>()
        val mpvConfFile = File(configDir, "mpv.conf")
        mpvConfFile.writeText("sub-auto=fuzzy\nsub-file-paths=ass:srt:sub:subs:subtitles\n${advancedPrefs.mpvConf().get()}")
        val mpvInputFile = File(configDir, "input.conf")
        mpvInputFile.writeText(advancedPrefs.mpvInput().get())
    }

    // Copy aniyomi.lua bridge into scripts dirs so custom buttons can `require 'aniyomi'`.
    runCatching {
        val luaText = context.assets.open("aniyomi.lua").bufferedReader().use { it.readText() }
        listOf(File(configDir, "scripts"), File(context.filesDir, "scripts")).forEach { dir ->
            dir.mkdirs()
            File(dir, "aniyomi.lua").writeText(luaText)
        }
    }

    return configDir
}

private fun setupDesktopCustomButtons(
    context: Context,
    configDir: File,
    buttons: List<CustomButton>,
    primaryButtonId: Long,
) {
    if (buttons.isEmpty()) return
    runCatching {
        val scriptsDir = File(configDir, "scripts").apply { mkdirs() }
        val luaScriptsPath = scriptsDir.absolutePath.replace('\\', '/')
        val customButtonsContent = buildString {
            append(
                """
                    local lua_modules = mp.find_config_file('scripts')
                    if lua_modules then
                        package.path = package.path .. ';' .. lua_modules .. '/?.lua;' .. lua_modules .. '/?/init.lua;' .. '$luaScriptsPath' .. '/?.lua'
                    else
                        package.path = package.path .. ';' .. '$luaScriptsPath' .. '/?.lua'
                    end
                    local aniyomi = require 'aniyomi'
                """.trimIndent(),
            )
            append('\n')
            buttons.forEach { button ->
                append(
                    """
                        ${button.getButtonOnStartup(primaryButtonId)}
                        function button${button.id}()
                            ${button.getButtonContent(primaryButtonId)}
                        end
                        mp.register_script_message('call_button_${button.id}', button${button.id})
                        function button${button.id}long()
                            ${button.getButtonLongPressContent(primaryButtonId)}
                        end
                        mp.register_script_message('call_button_${button.id}_long', button${button.id}long)
                    """.trimIndent(),
                )
                append('\n')
            }
        }
        val scriptFile = File(scriptsDir, "custombuttons.lua")
        scriptFile.writeText(customButtonsContent)
        MPVLib.command(arrayOf("load-script", scriptFile.absolutePath))
    }.onFailure { err ->
        System.err.println("[desktop-player] setupDesktopCustomButtons failed: $err")
    }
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
    val subtitleSync = remember { SubtitleAutoSync(context, scope) }
    val subtitleSyncRunning by subtitleSync.running.collectAsState()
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
    var activeSecondarySid by remember { mutableIntStateOf(-1) }

    var playerWindow by remember { mutableStateOf<JFrame?>(null) }
    var sheetShown by remember { mutableStateOf(Sheets.None) }
    var panelShown by remember { mutableStateOf(Panels.None) }
    var dialogShown by remember { mutableStateOf<Dialogs>(Dialogs.None) }
    var jimakuState by remember { mutableStateOf<JimakuState>(JimakuState.Idle) }
    var jimakuTitleOverride by remember { mutableStateOf("") }
    var lookupRequest by remember { mutableStateOf<PlayerSubtitleLookupUi?>(null) }
    var resumeAfterLookup by remember { mutableStateOf(false) }

    // Hosters / quality switcher state
    var activeSource by remember { mutableStateOf<AnimeSource?>(null) }
    var isLoadingHosters by remember { mutableStateOf(false) }
    var loadedHosters by remember { mutableStateOf<List<Hoster>>(emptyList()) }
    var hosterState by remember { mutableStateOf<List<HosterState>>(emptyList()) }
    var expandedHosters by remember { mutableStateOf<List<Boolean>>(emptyList()) }
    var selectedVideoIndex by remember { mutableStateOf(Pair(-1, -1)) }

    // More sheet / Screenshot / Subtitle Side List state
    var currentDecoder by remember { mutableStateOf(Decoder.AutoCopy) }
    var sleepTimerRemaining by remember { mutableIntStateOf(0) }
    val getCustomButtons = remember { runCatching { Injekt.get<GetCustomButtons>() }.getOrNull() }
    val uiPreferences = remember { runCatching { Injekt.get<UiPreferences>() }.getOrNull() }
    val advancedPlayerPreferences = remember { runCatching { Injekt.get<AdvancedPlayerPreferences>() }.getOrNull() }
    val audioPreferences = remember { runCatching { Injekt.get<AudioPreferences>() }.getOrNull() }
    val getAnimeTracks = remember { runCatching { Injekt.get<GetAnimeTracks>() }.getOrNull() }
    val trackerManager = remember { runCatching { Injekt.get<TrackerManager>() }.getOrNull() }
    val subtitleJson = remember { Json { ignoreUnknownKeys = true } }
    var customButtons by remember { mutableStateOf<List<CustomButton>>(emptyList()) }
    var primaryCustomButtonTitleOverride by remember { mutableStateOf<String?>(null) }
    var primaryCustomButtonHidden by remember { mutableStateOf(false) }
    var showScreenshotSubtitles by remember { mutableStateOf(true) }
    var subtitleListTrack by remember { mutableStateOf(SubtitleListTrack.Primary) }
    var subtitleCues by remember { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var secondaryLiveCues by remember { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var maxSubtitleCueDurationSeconds by remember { mutableDoubleStateOf(0.0) }
    var activeVideo by remember { mutableStateOf<Video?>(null) }
    var mpvConfigDir by remember { mutableStateOf<File?>(null) }
    var videoOcrScreenshot by remember { mutableStateOf<Bitmap?>(null) }
    var resumeAfterVideoOcr by remember { mutableStateOf(false) }

    // AniSkip state
    var aniSkipStamps by remember { mutableStateOf<List<TimeStamp>>(emptyList()) }
    var skipIntroText by remember { mutableStateOf<String?>(null) }
    var waitingSkipIntro by remember { mutableIntStateOf(0) }
    var lastAniSkipTickSec by remember { mutableIntStateOf(-1) }

    val mediaCapture = remember {
        MediaCaptureService(
            context = context,
            cachePath = context.cacheDir.path,
            getVideo = { activeVideo },
            getSource = { activeSource },
            getTimeSeconds = { timePos },
            getOcrPaddingSeconds = { dictionaryPreferences.videoOcrSentenceAudioPaddingSeconds().get().toDouble() },
            getSubtitleAudioPaddingMillis = {
                subtitlePreferences.subtitleAudioPaddingBeforeMillis().get() to
                    subtitlePreferences.subtitleAudioPaddingAfterMillis().get()
            },
            readMpvSnapshot = {
                SentenceAudioMpvSnapshotReader(object : SentenceAudioMpvPropertyReader {
                    override fun string(name: String): String? = MPVLib.getPropertyString(name)
                    override fun int(name: String): Int? = MPVLib.getPropertyInt(name)
                }).read()
            },
        )
    }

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
    var playerUpdateText by remember { mutableStateOf<String?>(null) }

    var mpvInitialized by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (getCustomButtons != null) {
            runCatching {
                customButtons = withContext(Dispatchers.IO) { getCustomButtons.getAll() }
            }
        }
    }

    LaunchedEffect(mpvInitialized, customButtons, mpvConfigDir) {
        val dir = mpvConfigDir ?: return@LaunchedEffect
        if (mpvInitialized && customButtons.isNotEmpty()) {
            val primaryId = customButtons.firstOrNull { it.isFavorite }?.id ?: 0L
            withContext(Dispatchers.IO) {
                setupDesktopCustomButtons(context, dir, customButtons, primaryId)
            }
        }
    }

    LaunchedEffect(playerUpdateText) {
        if (playerUpdateText != null) {
            delay(1400)
            playerUpdateText = null
        }
    }

    LaunchedEffect(sleepTimerRemaining) {
        if (sleepTimerRemaining > 0) {
            delay(1000)
            val next = sleepTimerRemaining - 1
            sleepTimerRemaining = next
            if (next == 0 && mpvInitialized) {
                MPVLib.setPropertyBoolean("pause", true)
                playerUpdateText = "Sleep timer finished"
            }
        }
    }

    LaunchedEffect(controlsShown, isPaused, isSeekingSlider, userActivityTick, sheetShown, panelShown, dialogShown, lookupRequest, videoOcrScreenshot) {
        val anyOverlay = sheetShown != Sheets.None ||
            panelShown != Panels.None ||
            dialogShown != Dialogs.None ||
            lookupRequest != null ||
            videoOcrScreenshot != null
        if (controlsShown && !isPaused && !isSeekingSlider && !anyOverlay) {
            val timeoutMs = playerPreferences?.playerTimeToDisappear()?.get()?.toLong()?.coerceAtLeast(1500L) ?: 4000L
            delay(timeoutMs)
            controlsShown = false
        }
    }

    fun pokeControls() {
        controlsShown = true
        userActivityTick++
    }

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
        val durSec = duration.roundToLong().coerceAtLeast(0L)
        val posSec = timePos.roundToLong().coerceAtLeast(0L)
        // Unknown until the file is loaded; before that, the position is still the previous episode's.
        if (durSec <= 0L) return
        val seen = ep.seen || (durSec > 0L && posSec.toDouble() / durSec.toDouble() >= 0.85)
        val durMs = durSec * 1000L
        val posMs = posSec * 1000L
        val progress = EpisodeUpdate(
            id = ep.id,
            lastSecondSeen = if (seen && durSec > 0L && posSec >= durSec - 2L) 0L else posMs,
            totalSeconds = if (durMs > 0L) durMs else ep.totalSeconds,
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
            val codec = MPVLib.getPropertyString("track-list/$i/codec")?.takeIf { it.isNotBlank() }
            val extFile = MPVLib.getPropertyString("track-list/$i/external-filename")?.takeIf { it.isNotBlank() }
            val selected = MPVLib.getPropertyBoolean("track-list/$i/selected") ?: false
            val label = when {
                title != null && lang != null -> "$title ($lang)"
                title != null -> title
                lang != null -> lang
                else -> "Track $id"
            }
            list.add(
                MpvTrackItem(
                    id = id,
                    type = type,
                    label = label,
                    selected = selected,
                    lang = lang,
                    codec = codec,
                    externalFilename = extFile,
                ),
            )
        }
        tracks = list
        activeAid = MPVLib.getPropertyString("aid")?.toIntOrNull() ?: -1
        activeSid = MPVLib.getPropertyString("sid")?.toIntOrNull() ?: -1
        activeSecondarySid = MPVLib.getPropertyString("secondary-sid")?.toIntOrNull() ?: -1
    }

    fun exitPlayer() {
        persistProgress()
        onBack()
    }

    fun seekBy(deltaSeconds: Double) {
        if (!mpvInitialized) return
        MPVLib.command(arrayOf("seek", deltaSeconds.toString(), "relative"))
        val sign = if (deltaSeconds >= 0) "+" else ""
        playerUpdateText = "$sign${deltaSeconds.toInt()}s"
    }

    fun adjustVolume(delta: Int) {
        if (!mpvInitialized) return
        val next = (volume + delta).coerceIn(0, 150)
        volume = next
        isMuted = false
        MPVLib.setPropertyBoolean("mute", false)
        MPVLib.setPropertyInt("volume", next)
        playerUpdateText = "Volume: $next%"
    }

    fun setVolumeDirect(nextVol: Int) {
        val clamped = nextVol.coerceIn(0, 150)
        volume = clamped
        isMuted = clamped == 0
        if (mpvInitialized) {
            MPVLib.setPropertyBoolean("mute", isMuted)
            MPVLib.setPropertyInt("volume", clamped)
        }
    }

    fun toggleMute() {
        if (!mpvInitialized) return
        val next = !isMuted
        isMuted = next
        MPVLib.setPropertyBoolean("mute", next)
        playerUpdateText = if (next) "Muted" else "Volume: $volume%"
    }

    fun togglePause() {
        if (!mpvInitialized) return
        val eof = MPVLib.getPropertyBoolean("eof-reached") == true
        if (eof) {
            MPVLib.command(arrayOf("seek", "0", "absolute"))
            MPVLib.setPropertyBoolean("pause", false)
            isPaused = false
            return
        }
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
            .matchedSubtitleFiles(guess, episodeFiltered = guess.episode != null)
            .ifEmpty {
                if (guess.episode == null) {
                    emptyList()
                } else {
                    jimakuApi.getFiles(apiKey, entry.id, null)
                        .matchedSubtitleFiles(guess, episodeFiltered = false)
                }
            }
            .distinctBy { it.url }
    }

    fun searchJimakuSubtitles() {
        val apiKey = subtitlePreferences.jimakuApiKey().get().trim()
        if (apiKey.isBlank()) {
            jimakuState = JimakuState.ApiKeyRequired
            return
        }
        val guess = currentJimakuGuess()
        if (guess.title.isBlank()) {
            jimakuState = JimakuState.Error("Set a Jimaku title before searching")
            return
        }
        jimakuState = JimakuState.Searching(guess.displayName())
        scope.launch {
            try {
                val entries = withContext(Dispatchers.IO) { jimakuApi.searchEntries(apiKey, guess.title) }
                if (entries.isEmpty()) {
                    jimakuState = JimakuState.Error("No Jimaku entries found for \"${guess.title}\"")
                    return@launch
                }
                val entry = selectJimakuEntries(entries, guess.title).firstOrNull() ?: entries.first()
                jimakuState = JimakuState.LoadingFiles(entry)
                val files = withContext(Dispatchers.IO) { loadJimakuFilesForGuess(apiKey, entry, guess) }
                jimakuState = if (files.isEmpty()) {
                    JimakuState.Error("No matching SRT Jimaku subtitles found for ${entry.name}")
                } else {
                    JimakuState.FileResults(entry, files)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                jimakuState = JimakuState.Error(e.message ?: "Jimaku search failed")
            }
        }
    }

    fun loadJimakuEntryFiles(entry: JimakuEntry) {
        val apiKey = subtitlePreferences.jimakuApiKey().get().trim()
        val guess = currentJimakuGuess()
        jimakuState = JimakuState.LoadingFiles(entry)
        scope.launch {
            try {
                val files = withContext(Dispatchers.IO) { loadJimakuFilesForGuess(apiKey, entry, guess) }
                jimakuState = if (files.isEmpty()) {
                    JimakuState.Error("No matching SRT Jimaku subtitles found for ${entry.name}")
                } else {
                    JimakuState.FileResults(entry, files)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                jimakuState = JimakuState.Error(e.message ?: "Failed to load Jimaku subtitles")
            }
        }
    }

    fun saveJimakuApiKeyAndSearch(apiKey: String) {
        val trimmed = apiKey.trim()
        if (trimmed.isBlank()) return
        subtitlePreferences.jimakuApiKey().set(trimmed)
        jimakuState = JimakuState.Idle
        searchJimakuSubtitles()
    }

    fun selectSubtitleById(id: Int) {
        mpvView.sid = id
        activeSid = id
    }

    /** Matches Android's dual-subtitle selection toggle in SubtitlesSheet. */
    fun toggleSubtitleTrack(id: Int) {
        if (!mpvInitialized) return
        when {
            id == -1 -> {
                mpvView.sid = -1
                mpvView.secondarySid = -1
                activeSid = -1
                activeSecondarySid = -1
            }
            activeSid == id -> {
                mpvView.sid = activeSecondarySid
                mpvView.secondarySid = -1
                activeSid = activeSecondarySid
                activeSecondarySid = -1
            }
            activeSecondarySid == id -> {
                mpvView.secondarySid = -1
                activeSecondarySid = -1
            }
            activeSid == -1 -> {
                mpvView.sid = id
                activeSid = id
            }
            else -> {
                mpvView.secondarySid = id
                activeSecondarySid = id
            }
        }
        refreshTracks()
    }

    fun addSubtitleFromUri(uri: Uri) {
        if (!mpvInitialized) return
        val path = uri.path?.takeIf { File(it).isFile } ?: uri.toString()
        MPVLib.command(arrayOf("sub-add", path, "select"))
        refreshTracks()
        context.toast("Loaded subtitle: ${File(path).name}")
    }

    fun addAudioFromUri(uri: Uri) {
        if (!mpvInitialized) return
        val path = uri.path?.takeIf { File(it).isFile } ?: uri.toString()
        MPVLib.command(arrayOf("audio-add", path, "select"))
        refreshTracks()
        context.toast("Loaded audio: ${File(path).name}")
    }

    fun selectHosterVideo(hosterIdx: Int, videoIdx: Int) {
        val hoster = loadedHosters.getOrNull(hosterIdx) ?: return
        val rawVideo = hoster.videoList?.getOrNull(videoIdx) ?: return
        val source = activeSource ?: return
        val resumeAt = timePos
        selectedVideoIndex = Pair(hosterIdx, videoIdx)
        sheetShown = Sheets.None
        loadingMessage = "Switching quality..."
        scope.launch {
            val resolvedVideo = withContext(Dispatchers.IO) {
                if (rawVideo.videoUrl.isNotBlank()) rawVideo else HosterLoader.getResolvedVideo(source, rawVideo)
            }
            if (resolvedVideo == null || resolvedVideo.videoUrl.isBlank()) {
                loadingMessage = null
                context.toast("Failed to resolve selected stream")
                return@launch
            }
            val headerPairs = resolvedVideo.headers?.let { h ->
                (0 until h.size).map { i -> h.name(i) to h.value(i) }
            } ?: emptyList()
            val prev = currentPlayback
            val nextPlayback = ResolvedPlayback(
                url = resolvedVideo.videoUrl,
                title = prev?.title ?: displayTitle,
                subtitle = prev?.subtitle ?: displaySubtitle,
                headers = headerPairs,
                externalAudio = resolvedVideo.audioTracks,
                externalSubs = resolvedVideo.subtitleTracks,
                resumeSeconds = resumeAt,
                sourceLang = prev?.sourceLang.orEmpty(),
                localSubs = prev?.localSubs.orEmpty(),
            )
            currentPlayback = nextPlayback
            activeVideo = resolvedVideo
            pendingPlayback = nextPlayback
        }
    }

    fun captureScreenshotStream(cacheDirPath: String, includeSubtitles: Boolean): InputStream? {
        if (!mpvInitialized) return null
        val outFile = File(cacheDirPath, "desktop_screenshot_${System.nanoTime()}.png")
        val flag = if (includeSubtitles) "subtitles" else "video"
        MPVLib.command(arrayOf("screenshot-to-file", outFile.absolutePath, flag))
        return if (outFile.isFile && outFile.length() > 0L) outFile.inputStream() else null
    }

    fun saveScreenshotFromStream(provider: () -> InputStream) {
        kotlin.concurrent.thread(isDaemon = true, name = "desktop-save-screenshot") {
            runCatching {
                val bytes = provider().use { it.readBytes() }
                val destDir = File(System.getProperty("user.home"), "Pictures/Chimahon").apply { mkdirs() }
                val safeTitle = displayTitle.replace(Regex("[^a-zA-Z0-9._-]+"), "_").take(40)
                val outFile = File(destDir, "${safeTitle}_${System.currentTimeMillis()}.png")
                outFile.writeBytes(bytes)
                SwingUtilities.invokeLater {
                    context.toast("Saved screenshot: ${outFile.absolutePath}")
                    playerUpdateText = "Screenshot saved"
                }
            }.onFailure { err ->
                SwingUtilities.invokeLater { context.toast("Failed to save screenshot: ${err.message}") }
            }
        }
    }

    fun setCoverFromStream(provider: () -> InputStream) {
        val currentAnime = anime ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val coverCache = Injekt.get<AnimeCoverCache>()
                provider().use { stream -> coverCache.setCustomCoverToCache(currentAnime, stream) }
                withContext(Dispatchers.Main) {
                    context.toast("Updated anime cover")
                    playerUpdateText = "Cover updated"
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) { context.toast("Failed to set cover: ${err.message}") }
            }
        }
    }

    fun copyScreenshotToClipboard(provider: () -> InputStream) {
        kotlin.concurrent.thread(isDaemon = true, name = "desktop-copy-screenshot") {
            runCatching {
                val buffered: BufferedImage = provider().use { ImageIO.read(it) }
                    ?: error("Could not decode screenshot image")
                val transferable = object : Transferable {
                    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.imageFlavor)
                    override fun isDataFlavorSupported(flavor: DataFlavor): Boolean =
                        DataFlavor.imageFlavor.equals(flavor)
                    override fun getTransferData(flavor: DataFlavor): Any {
                        if (!isDataFlavorSupported(flavor)) throw UnsupportedFlavorException(flavor)
                        return buffered
                    }
                }
                Toolkit.getDefaultToolkit().systemClipboard.setContents(transferable, null)
                SwingUtilities.invokeLater {
                    context.toast("Screenshot copied to clipboard")
                    playerUpdateText = "Copied to clipboard"
                }
            }.onFailure { err ->
                SwingUtilities.invokeLater { context.toast("Failed to copy screenshot: ${err.message}") }
            }
        }
    }

    fun openVideoOcr() {
        if (!mpvInitialized) return
        if (videoOcrScreenshot != null) {
            videoOcrScreenshot = null
            if (resumeAfterVideoOcr) {
                MPVLib.setPropertyBoolean("pause", false)
            }
            resumeAfterVideoOcr = false
            return
        }
        resumeAfterVideoOcr = !isPaused
        if (!isPaused) {
            MPVLib.setPropertyBoolean("pause", true)
        }
        sheetShown = Sheets.None
        panelShown = Panels.None
        dialogShown = Dialogs.None
        lookupRequest = null
        scope.launch {
            val frame = mediaCapture.captureVideoFrameForOcr()
            if (frame != null) {
                videoOcrScreenshot = frame
            } else {
                context.toast("Failed to capture frame for OCR")
                if (resumeAfterVideoOcr && mpvInitialized) {
                    MPVLib.setPropertyBoolean("pause", false)
                }
                resumeAfterVideoOcr = false
            }
        }
    }

    fun closeVideoOcr() {
        videoOcrScreenshot = null
        if (resumeAfterVideoOcr && mpvInitialized) {
            MPVLib.setPropertyBoolean("pause", false)
        }
        resumeAfterVideoOcr = false
    }

    fun refreshSubtitleCues() {
        if (!mpvInitialized) return
        val activeTrack = if (subtitleListTrack == SubtitleListTrack.Secondary && activeSecondarySid <= 0) {
            SubtitleListTrack.Primary
        } else {
            subtitleListTrack
        }
        val activeTrackId = if (activeTrack == SubtitleListTrack.Secondary) activeSecondarySid else activeSid
        if (activeTrackId <= 0) {
            subtitleCues = emptyList()
            maxSubtitleCueDurationSeconds = 0.0
            return
        }
        val options = subtitlePreferences.subtitleRegexFilterOptions()
        val rawJson = if (activeTrack == SubtitleListTrack.Primary) {
            runCatching { MPVLib.getPropertyString("sub-lines") }.getOrNull()
        } else {
            runCatching { MPVLib.getPropertyString("secondary-sub-lines") }.getOrNull()
        }
        val liveFallback = if (activeTrack == SubtitleListTrack.Secondary) secondaryLiveCues else subtitleCues
        scope.launch(Dispatchers.Default) {
            val rawCues = if (!rawJson.isNullOrBlank()) {
                decodeSubtitleCues(rawJson, subtitleJson)
            } else {
                liveFallback
            }
            val prepared = prepareSubtitleCues(rawCues, options)
            val maxDur = maxSubtitleCueDuration(prepared)
            withContext(Dispatchers.Main) {
                subtitleCues = prepared
                maxSubtitleCueDurationSeconds = maxDur
            }
        }
    }

    fun fetchAniSkipForCurrentEpisode(durationSec: Double) {
        val loadedAnime = anime ?: return
        val loadedEp = currentEpisode ?: return
        val dur = durationSec.toLong()
        if (dur <= 0L) return
        if (playerPreferences?.enableSkipIntro()?.get() != true) return
        val tracksInteractor = getAnimeTracks ?: return
        val tm = trackerManager ?: return
        val epNum = loadedEp.episodeNumber.toInt()
        scope.launch(Dispatchers.IO) {
            val stamps = runCatching {
                val animeTracks = tracksInteractor.await(loadedAnime.id)
                for (track in animeTracks) {
                    val tracker = tm.get(track.trackerId)
                    val malId = when (tracker) {
                        is MyAnimeList -> track.remoteId
                        is Anilist -> AniSkipApi().getMalIdFromAL(track.remoteId)
                        else -> null
                    }
                    if (malId != null && malId > 0L) {
                        val res = AniSkipApi().getResult(malId.toInt(), epNum, dur)
                        if (!res.isNullOrEmpty()) return@runCatching res
                    }
                }
                emptyList<TimeStamp>()
            }.getOrDefault(emptyList())
            if (stamps.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    if (currentEpisode?.id == loadedEp.id) {
                        aniSkipStamps = stamps
                    }
                }
            }
        }
    }

    fun appendLiveSubtitleCue(rawText: String, posSec: Double, isSecondary: Boolean = false) {
        val options = subtitlePreferences.subtitleRegexFilterOptions()
        val cleaned = rawText.applySubtitleRegexFilters(options).trim()
        if (cleaned.isBlank() || cleaned.length > 2000) return
        val start = runCatching {
            MPVLib.getPropertyDouble(if (isSecondary) "secondary-sub-start" else "sub-start")
        }.getOrNull()?.takeIf { it.isFinite() } ?: posSec
        val end = runCatching {
            MPVLib.getPropertyDouble(if (isSecondary) "secondary-sub-end" else "sub-end")
        }.getOrNull()?.takeIf { it.isFinite() && it >= start }
        if (isSecondary) {
            val existing = secondaryLiveCues
            val last = existing.lastOrNull()
            if (last != null && last.text == cleaned && abs(start - last.positionSeconds) < 3.0) return
            secondaryLiveCues = (existing + SubtitleCue(index = existing.size, text = cleaned, positionSeconds = start, endPositionSeconds = end))
                .takeLast(500)
            if (subtitleListTrack == SubtitleListTrack.Secondary && panelShown == Panels.SubtitleSideList) {
                refreshSubtitleCues()
            }
        } else {
            val existing = subtitleCues
            val last = existing.lastOrNull()
            if (last != null && last.text == cleaned && abs(start - last.positionSeconds) < 3.0) return
            subtitleCues = (existing + SubtitleCue(index = existing.size, text = cleaned, positionSeconds = start, endPositionSeconds = end))
                .takeLast(500)
        }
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
        val playback = currentPlayback
        jimakuState = JimakuState.Downloading(file)
        scope.launch {
            try {
                val targetDir = if (epId != null && epId > 0) {
                    File(context.filesDir, "jimaku_subtitles/$epId")
                } else {
                    File(context.cacheDir, "jimaku_subtitles")
                }
                val saved = withContext(Dispatchers.IO) { jimakuApi.downloadFile(apiKey, file, targetDir) }
                if (currentEpisode?.id == epId && currentPlayback === playback) {
                    MPVLib.command(arrayOf("sub-add", saved.absolutePath, "cached", file.name))
                    if (subtitlePreferences.autoSyncJimaku().get()) {
                        subtitleSync.start(
                            SubtitleListTrack.Primary,
                            activeVideo,
                            playback?.headers.orEmpty(),
                            saved.absolutePath,
                        )
                    } else {
                        selectSubtitleByTitle(file.name)
                    }
                }
                refreshTracks()
                jimakuState = JimakuState.Idle
                context.toast("Jimaku subtitle added: ${file.name}")
                playerUpdateText = "Jimaku subtitle added"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                jimakuState = JimakuState.Error(e.message ?: "Failed to download Jimaku subtitle")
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
        val cueStart = request.cueStartSeconds ?: runCatching { MPVLib.getPropertyDouble("sub-start") }.getOrNull()?.takeIf { it.isFinite() }
        val cueEnd = request.cueEndSeconds ?: runCatching { MPVLib.getPropertyDouble("sub-end") }.getOrNull()?.takeIf { it.isFinite() }
        lookupRequest = PlayerSubtitleLookupUi(
            lookupString = request.lookupString,
            fullText = request.fullText,
            charOffset = request.charOffset,
            anchorX = request.anchorX,
            anchorY = request.anchorY,
            anchorWidth = request.anchorWidth,
            anchorHeight = request.anchorHeight,
            geometry = request.nativeRectangles,
            cueStartSeconds = cueStart,
            cueEndSeconds = cueEnd,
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

    fun dismissActiveOverlayOrExit() {
        when {
            videoOcrScreenshot != null -> closeVideoOcr()
            lookupRequest != null -> closeSubtitleLookup()
            dialogShown != Dialogs.None -> dialogShown = Dialogs.None
            sheetShown != Sheets.None -> {
                sheetShown = Sheets.None
                jimakuState = JimakuState.Idle
            }
            panelShown != Panels.None -> panelShown = Panels.None
            isFullscreen -> onToggleFullscreen()
            else -> exitPlayer()
        }
    }

    fun handleLuaInvocation(property: String, value: String) {
        val data = value.removePrefix("\"").removeSuffix("\"").ifEmpty { return }
        when (property.substringAfterLast("/")) {
            "show_text" -> playerUpdateText = data
            "toggle_ui" -> when (data) {
                "show" -> pokeControls()
                "toggle" -> {
                    controlsShown = !controlsShown
                    if (controlsShown) userActivityTick++
                }
                "hide" -> {
                    sheetShown = Sheets.None
                    panelShown = Panels.None
                    dialogShown = Dialogs.None
                    controlsShown = false
                }
            }
            "show_panel" -> {
                sheetShown = Sheets.None
                panelShown = when (data) {
                    "subtitle_side_list" -> Panels.SubtitleSideList
                    "subtitle_settings" -> Panels.SubtitleSettings
                    "subtitle_delay" -> Panels.SubtitleDelay
                    "subtitle_regex" -> Panels.SubtitleRegex
                    "audio_delay" -> Panels.AudioDelay
                    "video_filters" -> Panels.VideoFilters
                    else -> panelShown
                }
            }
            "set_button_title" -> primaryCustomButtonTitleOverride = data
            "reset_button_title" -> primaryCustomButtonTitleOverride = null
            "toggle_button" -> when (data) {
                "show" -> primaryCustomButtonHidden = false
                "hide" -> primaryCustomButtonHidden = true
                "toggle" -> primaryCustomButtonHidden = !primaryCustomButtonHidden
            }
            "switch_episode" -> {
                val idx = episodeList.indexOfFirst { it.id == activeEpisodeId }
                val target = when (data) {
                    "n" -> if (idx in 0 until episodeList.lastIndex) episodeList[idx + 1] else null
                    "p" -> if (idx > 0) episodeList[idx - 1] else null
                    else -> null
                }
                if (target != null) {
                    persistProgress()
                    activeEpisodeId = target.id
                }
            }
            "pause" -> when (data) {
                "pause" -> if (mpvInitialized) MPVLib.setPropertyBoolean("pause", true)
                "unpause" -> if (mpvInitialized) MPVLib.setPropertyBoolean("pause", false)
                "pauseunpause" -> togglePause()
            }
            "seek_by" -> data.toDoubleOrNull()?.let { seekBy(it) }
            "seek_to" -> data.toDoubleOrNull()?.let { target ->
                if (mpvInitialized) MPVLib.command(arrayOf("seek", target.toString(), "absolute"))
            }
            "seek_by_with_text" -> {
                val parts = data.split("|", limit = 2)
                parts.firstOrNull()?.toDoubleOrNull()?.let { seekBy(it) }
                parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { playerUpdateText = it }
            }
            "seek_to_with_text" -> {
                val parts = data.split("|", limit = 2)
                parts.firstOrNull()?.toDoubleOrNull()?.let { target ->
                    if (mpvInitialized) MPVLib.command(arrayOf("seek", target.toString(), "absolute"))
                }
                parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { playerUpdateText = it }
            }
            "launch_int_picker" -> {
                val parts = data.split("|")
                if (parts.size >= 6) {
                    val title = parts[0]
                    val nameFormat = parts[1]
                    val start = parts[2]
                    val stop = parts[3]
                    val step = parts[4]
                    val pickerProperty = parts[5]
                    val defaultValue = MPVLib.getPropertyInt(pickerProperty) ?: start.toIntOrNull() ?: 0
                    dialogShown = Dialogs.IntegerPicker(
                        defaultValue = defaultValue,
                        minValue = start.toIntOrNull() ?: 0,
                        maxValue = stop.toIntOrNull() ?: 100,
                        step = step.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                        nameFormat = nameFormat,
                        title = title,
                        onChange = { MPVLib.setPropertyInt(pickerProperty, it) },
                        onDismissRequest = { dialogShown = Dialogs.None },
                    )
                }
            }
        }
    }

    BackHandler { dismissActiveOverlayOrExit() }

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
                when (property) {
                    "track-list" -> SwingUtilities.invokeLater { refreshTracks() }
                    "chapter-list" -> SwingUtilities.invokeLater { refreshChapters() }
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
                        "eof-reached" -> if (value) {
                            persistProgress()
                            if (autoplayEnabled) {
                                val idx = episodeList.indexOfFirst { it.id == activeEpisodeId }
                                val next = if (idx in 0 until episodeList.lastIndex) episodeList[idx + 1] else null
                                if (next != null) activeEpisodeId = next.id
                            }
                        }
                    }
                }
            }

            override fun eventProperty(property: String, value: String) {
                SwingUtilities.invokeLater {
                    when {
                        property == "aid" -> activeAid = value.toIntOrNull() ?: -1
                        property == "sid" -> {
                            activeSid = value.toIntOrNull() ?: -1
                            if (panelShown == Panels.SubtitleSideList) refreshSubtitleCues()
                        }
                        property == "secondary-sid" -> {
                            activeSecondarySid = value.toIntOrNull() ?: -1
                            if (panelShown == Panels.SubtitleSideList) refreshSubtitleCues()
                        }
                        property == "sub-text" -> if (value.isNotBlank()) appendLiveSubtitleCue(value, timePos, isSecondary = false)
                        property == "secondary-sub-text" -> if (value.isNotBlank()) appendLiveSubtitleCue(value, timePos, isSecondary = true)
                        property == "hwdec-current" -> currentDecoder = getDecoderFromValue(value)
                        property.startsWith("user-data/aniyomi/") -> handleLuaInvocation(property, value)
                    }
                }
            }

            override fun eventProperty(property: String, value: Double) {
                SwingUtilities.invokeLater {
                    when (property) {
                        "time-pos" -> if (!isSeekingSlider) timePos = value.coerceAtLeast(0.0)
                        "demuxer-cache-time" -> readAheadPos = value.coerceAtLeast(0.0)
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
                        val loadedDuration = MPVLib.getPropertyDouble("duration") ?: 0.0
                        if (loaded.resumeSeconds > 5.0 && (loadedDuration <= 0.0 || loaded.resumeSeconds < loadedDuration - 2.0)) {
                            MPVLib.command(arrayOf("seek", loaded.resumeSeconds.toString(), "absolute"))
                        }
                    }
                    MPVLib.setPropertyBoolean("pause", false)
                    SwingUtilities.invokeLater {
                        loadingMessage = null
                        errorMessage = null
                        isPaused = false
                        val loadedDur = MPVLib.getPropertyDouble("duration") ?: duration
                        duration = loadedDur
                        refreshTracks()
                        refreshChapters()
                        if (panelShown == Panels.SubtitleSideList) refreshSubtitleCues()
                        fetchAniSkipForCurrentEpisode(loadedDur)
                        currentDecoder = getDecoderFromValue(MPVLib.getPropertyString("hwdec-current").orEmpty())
                    }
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
            mpvConfigDir = configDir
            val cacheDir = File(context.cacheDir, "mpv").apply { mkdirs() }
            MPVLib.addObserver(observer)
            mpvView.initialize(configDir.absolutePath, cacheDir.absolutePath, logLvl = "warn")
            MPVLib.observeProperty("secondary-sid", MPVLib.mpvFormat.MPV_FORMAT_STRING)
            MPVLib.observeProperty("secondary-sub-text", MPVLib.mpvFormat.MPV_FORMAT_STRING)
            MPVLib.observeProperty("demuxer-cache-time", MPVLib.mpvFormat.MPV_FORMAT_DOUBLE)
            MPVLib.observeProperty("sub-text", MPVLib.mpvFormat.MPV_FORMAT_STRING)
            MPVLib.observeProperty("chapter-list", MPVLib.mpvFormat.MPV_FORMAT_NONE)
            MPVLib.observeProperty("hwdec-current", MPVLib.mpvFormat.MPV_FORMAT_STRING)
            listOf(
                "user-data/aniyomi/show_text",
                "user-data/aniyomi/toggle_ui",
                "user-data/aniyomi/show_panel",
                "user-data/aniyomi/set_button_title",
                "user-data/aniyomi/reset_button_title",
                "user-data/aniyomi/toggle_button",
                "user-data/aniyomi/switch_episode",
                "user-data/aniyomi/pause",
                "user-data/aniyomi/seek_by",
                "user-data/aniyomi/seek_to",
                "user-data/aniyomi/seek_by_with_text",
                "user-data/aniyomi/seek_to_with_text",
                "user-data/aniyomi/launch_int_picker",
            ).forEach { prop ->
                MPVLib.observeProperty(prop, MPVLib.mpvFormat.MPV_FORMAT_STRING)
            }
            // Apply saved audio channels preference on init.
            audioPreferences?.audioChannels()?.get()?.let { channels ->
                if (channels == AudioChannels.ReverseStereo) {
                    MPVLib.setPropertyString(AudioChannels.AutoSafe.property, AudioChannels.AutoSafe.value)
                } else {
                    MPVLib.setPropertyString(AudioChannels.ReverseStereo.property, "")
                }
                MPVLib.setPropertyString(channels.property, channels.value)
            }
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
            subtitleSync.reset()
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

    val anyModalOpen = sheetShown != Sheets.None ||
        panelShown != Panels.None ||
        dialogShown != Dialogs.None ||
        lookupRequest != null ||
        videoOcrScreenshot != null

    val currentIdx = episodeList.indexOfFirst { it.id == activeEpisodeId }
    val prevEp = if (currentIdx > 0) episodeList[currentIdx - 1] else null
    val nextEp = if (currentIdx in 0 until episodeList.lastIndex) episodeList[currentIdx + 1] else null

    val mergedChapters = remember(chapters, aniSkipStamps, duration) {
        val base = chapters.mapIndexed { idx, ch ->
            IndexedSegment(name = ch.name, start = ch.start.toFloat(), index = idx)
        }
        if (aniSkipStamps.isEmpty()) {
            base.toImmutableList()
        } else {
            ChapterUtils.mergeChapters(
                currentChapters = base,
                stamps = aniSkipStamps,
                duration = duration.toInt().takeIf { it > 0 },
            ).toImmutableList()
        }
    }

    val chapterSegments = remember(mergedChapters) {
        mergedChapters.map { Segment(name = it.name, start = it.start, color = it.color) }.toImmutableList()
    }

    val currentIndexedChapter = remember(mergedChapters, timePos) {
        mergedChapters.withIndex()
            .filter { it.value.start <= timePos.toFloat() }
            .maxByOrNull { it.value.start }
    }
    // Never cleared, as on Android: the label still reads it while it fades out.
    var currentChapter by remember { mutableStateOf<Segment?>(null) }
    currentIndexedChapter?.let {
        currentChapter = Segment(name = it.value.name, start = it.value.start, color = it.value.color)
    }

    fun onSkipIntro() {
        val (chapterIdx, chapter) = currentIndexedChapter ?: return
        val netflixStyle = playerPreferences?.enableNetflixStyleIntroSkip()?.get() == true
        if (waitingSkipIntro > 0 && netflixStyle) {
            waitingSkipIntro = -1
            skipIntroText = chapter.chapterType.getStringRes()?.let { res ->
                context.contextStringResource(MR.strings.player_skip_action, context.contextStringResource(res))
            }
            return
        }
        val nextPos = mergedChapters.getOrNull(chapterIdx + 1)?.start?.toDouble() ?: return
        if (mpvInitialized) {
            MPVLib.command(arrayOf("seek", nextPos.toString(), "absolute"))
            playerUpdateText = context.contextStringResource(MR.strings.player_aniskip_skip, chapter.name)
            skipIntroText = null
        }
    }

    // AniSkip chapter watcher (updates skip button, handles auto-skip & Netflix countdown).
    LaunchedEffect(timePos.toInt(), currentIndexedChapter) {
        val posSec = timePos.toInt()
        if (posSec == lastAniSkipTickSec) return@LaunchedEffect
        lastAniSkipTickSec = posSec
        if (playerPreferences?.enableSkipIntro()?.get() != true) {
            skipIntroText = null
            return@LaunchedEffect
        }
        val match = currentIndexedChapter
        if (match == null || match.value.chapterType == ChapterType.Other) {
            skipIntroText = null
            waitingSkipIntro = playerPreferences.waitingTimeIntroSkip().get()
            return@LaunchedEffect
        }
        val (chapterIdx, chapter) = match
        val nextPos = mergedChapters.getOrNull(chapterIdx + 1)?.start?.toDouble()
        if (nextPos == null || !mpvInitialized) return@LaunchedEffect
        val autoSkip = playerPreferences.autoSkipIntro().get()
        val netflixStyle = playerPreferences.enableNetflixStyleIntroSkip().get()
        val defaultWait = playerPreferences.waitingTimeIntroSkip().get()
        if (netflixStyle) {
            if (waitingSkipIntro == defaultWait && defaultWait > 0) {
                context.toast(
                    "Skip Intro: ${context.contextStringResource(MR.strings.player_aniskip_dontskip_toast, chapter.name, waitingSkipIntro)}",
                )
            }
            if (waitingSkipIntro > 0) {
                skipIntroText = context.contextStringResource(MR.strings.player_aniskip_dontskip)
                waitingSkipIntro--
            } else if (waitingSkipIntro == 0) {
                MPVLib.command(arrayOf("seek", nextPos.toString(), "absolute"))
                playerUpdateText = context.contextStringResource(MR.strings.player_aniskip_skip, chapter.name)
                skipIntroText = null
                waitingSkipIntro = -1
            } else {
                skipIntroText = chapter.chapterType.getStringRes()?.let { res ->
                    context.contextStringResource(MR.strings.player_skip_action, context.contextStringResource(res))
                }
            }
        } else if (autoSkip) {
            MPVLib.command(arrayOf("seek", nextPos.toString(), "absolute"))
            playerUpdateText = context.contextStringResource(MR.strings.player_intro_skipped, chapter.name)
            skipIntroText = null
        } else {
            skipIntroText = chapter.chapterType.getStringRes()?.let { res ->
                context.contextStringResource(MR.strings.player_skip_action, context.contextStringResource(res))
            }
        }
    }

    fun handlePlayerKey(
        key: Key,
        isShift: Boolean = false,
        isCtrl: Boolean = false,
        isAlt: Boolean = false,
    ): Boolean {
        if (key == Key.Escape) {
            dismissActiveOverlayOrExit()
            return true
        }
        if (anyModalOpen || isAlt) return false
        if (isCtrl) {
            return when (key) {
                Key.S -> {
                    if (mpvInitialized) sheetShown = Sheets.Screenshot
                    true
                }
                Key.DirectionLeft -> {
                    val idx = currentIndexedChapter?.index ?: return false
                    val prevChap = mergedChapters.getOrNull((idx - 1).coerceAtLeast(0)) ?: return false
                    if (mpvInitialized) {
                        MPVLib.command(arrayOf("seek", prevChap.start.toString(), "absolute"))
                        playerUpdateText = prevChap.name.ifBlank { "Previous chapter" }
                    }
                    true
                }
                Key.DirectionRight -> {
                    val idx = currentIndexedChapter?.index ?: -1
                    val nextChap = mergedChapters.getOrNull(idx + 1) ?: return false
                    if (mpvInitialized) {
                        MPVLib.command(arrayOf("seek", nextChap.start.toString(), "absolute"))
                        playerUpdateText = nextChap.name.ifBlank { "Next chapter" }
                    }
                    true
                }
                else -> false
            }
        }
        if (isShift) {
            return when (key) {
                Key.DirectionLeft -> { seekBy(-1.0); pokeControls(); true }
                Key.DirectionRight -> { seekBy(1.0); pokeControls(); true }
                Key.S -> {
                    panelShown = if (panelShown == Panels.SubtitleSideList) Panels.None else Panels.SubtitleSideList
                    true
                }
                else -> false
            }
        }
        return when (key) {
            Key.Spacebar, Key.K -> { togglePause(); pokeControls(); true }
            Key.DirectionLeft -> { seekBy(-5.0); pokeControls(); true }
            Key.DirectionRight -> { seekBy(5.0); pokeControls(); true }
            Key.J -> { seekBy(-10.0); pokeControls(); true }
            Key.Comma -> {
                if (mpvInitialized) {
                    MPVLib.command(arrayOf("frame-back-step"))
                    playerUpdateText = "Previous frame"
                }
                true
            }
            Key.Period -> {
                if (mpvInitialized) {
                    MPVLib.command(arrayOf("frame-step"))
                    playerUpdateText = "Next frame"
                }
                true
            }
            Key.DirectionUp -> { adjustVolume(5); true }
            Key.DirectionDown -> { adjustVolume(-5); true }
            Key.M -> { toggleMute(); true }
            Key.F, Key.F11 -> { onToggleFullscreen(); true }
            Key.LeftBracket -> {
                val next = (speed - 0.25).coerceIn(0.25, 4.0)
                speed = next
                if (mpvInitialized) MPVLib.setPropertyDouble("speed", next)
                playerPreferences?.playerSpeed()?.set(next.toFloat())
                playerUpdateText = "${trimSpeed(next)}x"
                true
            }
            Key.RightBracket -> {
                val next = (speed + 0.25).coerceIn(0.25, 4.0)
                speed = next
                if (mpvInitialized) MPVLib.setPropertyDouble("speed", next)
                playerPreferences?.playerSpeed()?.set(next.toFloat())
                playerUpdateText = "${trimSpeed(next)}x"
                true
            }
            Key.Backspace -> {
                speed = 1.0
                if (mpvInitialized) MPVLib.setPropertyDouble("speed", 1.0)
                playerPreferences?.playerSpeed()?.set(1.0f)
                playerUpdateText = "1x"
                true
            }
            Key.L -> { lookupCurrentSubtitle(); true }
            Key.O -> { openVideoOcr(); true }
            Key.S -> { sheetShown = Sheets.SubtitleTracks; true }
            Key.A -> { sheetShown = Sheets.AudioTracks; true }
            Key.Q -> { if (hosterState.isNotEmpty()) sheetShown = Sheets.QualityTracks; true }
            Key.C -> { if (chapterSegments.isNotEmpty()) sheetShown = Sheets.Chapters; true }
            Key.I -> {
                if (mpvInitialized) {
                    val curPage = advancedPlayerPreferences?.playerStatisticsPage()?.get() ?: 0
                    val nextPage = if (curPage == 0) 1 else 0
                    MPVLib.command(arrayOf("script-binding", "stats/display-stats-toggle"))
                    if (nextPage != 0) {
                        MPVLib.command(arrayOf("script-binding", "stats/display-page-$nextPage"))
                    }
                    advancedPlayerPreferences?.playerStatisticsPage()?.set(nextPage)
                    playerUpdateText = if (nextPage != 0) "Stats: Page $nextPage" else "Stats: Off"
                }
                true
            }
            Key.B -> {
                if (mpvInitialized) {
                    val nextBlur = !subtitlePreferences.subtitleBlurEnabled().get()
                    subtitlePreferences.subtitleBlurEnabled().set(nextBlur)
                    SubtitleBlurShader.applyFromPreferences(context, subtitlePreferences)
                    playerUpdateText = if (nextBlur) "Subtitle blur: On" else "Subtitle blur: Off"
                }
                true
            }
            Key.V -> { cycleAspect(); true }
            Key.R -> {
                cycleRotate()
                playerUpdateText = "Rotate: ${videoRotateDeg}°"
                true
            }
            Key.N, Key.PageDown -> {
                if (nextEp != null) {
                    persistProgress()
                    activeEpisodeId = nextEp.id
                }
                true
            }
            Key.P, Key.PageUp -> {
                if (prevEp != null) {
                    persistProgress()
                    activeEpisodeId = prevEp.id
                }
                true
            }
            Key.Tab, Key.Enter -> {
                if (skipIntroText != null) {
                    onSkipIntro()
                    true
                } else {
                    false
                }
            }
            else -> false
        }
    }

    fun handlePlayerKeyEvent(keyEvent: KeyEvent): Boolean {
        if (keyEvent.type != KeyEventType.KeyDown) return false
        return handlePlayerKey(
            key = keyEvent.key,
            isShift = keyEvent.isShiftPressed,
            isCtrl = keyEvent.isCtrlPressed,
            isAlt = keyEvent.isAltPressed,
        )
    }

    // Keyboard shortcuts while player is active (main window fallback).
    DisposableEffect(mpvInitialized, isPaused, volume, isMuted, anyModalOpen, isFullscreen, skipIntroText, nextEp, prevEp) {
        val prev = DesktopReaderInput.keyHandler
        DesktopReaderInput.keyHandler = { k -> handlePlayerKey(k) }
        onDispose {
            DesktopReaderInput.keyHandler = prev
        }
    }

    // Resolve standalone URL or anime episode URL whenever activeEpisodeId changes.
    LaunchedEffect(animeId, activeEpisodeId, standaloneUrl) {
        if (!mpvInitialized) return@LaunchedEffect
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
            activeSource = source
            activeVideo = video
            loadedHosters = hosters
            hosterState = hosters.map { h ->
                val vids = h.videoList.orEmpty()
                HosterState.Ready(
                    name = h.hosterName,
                    videoList = vids,
                    videoState = vids.map { v ->
                        if (v.videoUrl.isNotBlank()) Video.State.READY else Video.State.QUEUE
                    },
                )
            }
            expandedHosters = List(hosters.size) { it == (initialHostIndex ?: 0) }
            selectedVideoIndex = Pair(initialHostIndex ?: 0, initialVidIndex ?: 0)
            jimakuTitleOverride = subtitlePreferences.jimakuTitleForAnime(loadedAnime.id).get()
            subtitleCues = emptyList()
            secondaryLiveCues = emptyList()
            aniSkipStamps = emptyList()
            skipIntroText = null
            lastAniSkipTickSec = -1
            val localSubs = resolveLocalSubtitles(loadedAnime, loadedEp, loadedEpisodes, source)

            val headerPairs = video.headers?.let { h ->
                (0 until h.size).map { i -> h.name(i) to h.value(i) }
            } ?: emptyList()
            // Aniyomi/Chimahon stores lastSecondSeen & totalSeconds in milliseconds.
            val resumeSec = if (!loadedEp.seen && loadedEp.lastSecondSeen > 5_000L) {
                loadedEp.lastSecondSeen / 1000.0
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
        subtitleSync.reset()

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

    val audioTracks = remember(tracks) {
        tracks.filter { it.type == "audio" }
            .map { VideoTrack(it.id, it.label, it.lang, it.externalFilename, it.codec) }
            .toImmutableList()
    }
    val subTracks = remember(tracks) {
        tracks.filter { it.type == "sub" }
            .map { VideoTrack(it.id, it.label, it.lang, it.externalFilename, it.codec) }
            .toImmutableList()
    }
    val selectedSubtitles = remember(activeSid, activeSecondarySid) {
        persistentListOf(activeSid, activeSecondarySid)
    }
    val dbEpisodes = remember(episodeList) {
        episodeList.map { it.toDbEpisode() }
    }
    val dateFormat = remember(uiPreferences) {
        val pattern = uiPreferences?.dateFormat()?.get().orEmpty()
        if (pattern.isNotBlank()) {
            runCatching { DateTimeFormatter.ofPattern(pattern) }.getOrDefault(DateTimeFormatter.ISO_LOCAL_DATE)
        } else {
            DateTimeFormatter.ISO_LOCAL_DATE
        }
    }
    val dateRelativeTime = remember(uiPreferences) {
        uiPreferences?.relativeTime()?.get() ?: true
    }
    val primaryCustomButton = remember(customButtons, primaryCustomButtonHidden) {
        if (primaryCustomButtonHidden) null else customButtons.firstOrNull { it.isFavorite }
    }
    val primaryCustomButtonTitle = primaryCustomButtonTitleOverride ?: primaryCustomButton?.name.orEmpty()

    LaunchedEffect(panelShown, activeSid, activeSecondarySid, subtitleListTrack, mpvInitialized) {
        if (panelShown == Panels.SubtitleSideList && mpvInitialized) {
            refreshSubtitleCues()
        }
    }

    val subtitleListTiming = remember(subtitleListTrack, speed, mpvInitialized, timePos.toInt()) {
        if (subtitleListTrack == SubtitleListTrack.Secondary) {
            val delay = if (mpvInitialized) {
                runCatching { MPVLib.getPropertyDouble("secondary-sub-delay") }.getOrNull()?.takeIf { it.isFinite() } ?: 0.0
            } else {
                0.0
            }
            SubtitleListTiming(speed = 1.0, delaySeconds = delay)
        } else {
            val subSpd = if (mpvInitialized) {
                runCatching { MPVLib.getPropertyDouble("sub-speed") }.getOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
            } else {
                1.0
            }
            val delay = if (mpvInitialized) {
                runCatching { MPVLib.getPropertyDouble("sub-delay") }.getOrNull()?.takeIf { it.isFinite() } ?: 0.0
            } else {
                0.0
            }
            SubtitleListTiming(speed = subSpd, delaySeconds = delay)
        }
    }

    val activeCueMatch = remember(subtitleCues, timePos, maxSubtitleCueDurationSeconds, subtitleListTiming, mpvInitialized) {
        val subStart = if (mpvInitialized) {
            runCatching {
                MPVLib.getPropertyDouble(
                    if (subtitleListTrack == SubtitleListTrack.Secondary) "secondary-sub-start" else "sub-start",
                )
            }.getOrNull()?.takeIf { it.isFinite() }
        } else {
            null
        }
        findActiveSubtitleCueMatch(
            cues = subtitleCues,
            maxCueDuration = maxSubtitleCueDurationSeconds,
            subStart = subStart,
            playbackPosSeconds = timePos,
            timing = subtitleListTiming,
        )
    }
    val activeCueIndex = activeCueMatch.anchorCueIndex
    val activeCueIndices = remember(activeCueMatch) { activeCueMatch.activeIndices.toImmutableSet() }
    val nearestCueIndex = activeCueMatch.nearestCueIndex

    val subtitleEmptyReason = remember(activeSid, activeSecondarySid, subtitleListTrack, subTracks) {
        val sid = if (subtitleListTrack == SubtitleListTrack.Secondary) activeSecondarySid else activeSid
        if (sid <= 0) {
            SubtitleListEmptyReason.NoTrackSelected
        } else {
            val meta = subTracks.firstOrNull { it.id == sid }
            if (isImageSubtitleCodec(meta?.codec)) {
                SubtitleListEmptyReason.ImageBasedTrack
            } else {
                SubtitleListEmptyReason.WaitingForCues
            }
        }
    }
    val shownPos = if (isSeekingSlider) sliderPos else timePos

    // Full-bleed GPU video surface (HWND / X11 ID -> mpv --wid).
    // All HUD controls, sheets, side panels, dialogs, and lookup popups live in
    // the always-on transparent PlayerOverlayWindow above this HWND.
    Box(
        modifier = Modifier
            .fillMaxSize()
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
                    onUserActivity = ::pokeControls,
                    onTap = { x, y, w, h ->
                        if (!lookupSubtitleAt(x, y, w, h)) {
                            controlsShown = !controlsShown
                            if (controlsShown) userActivityTick++
                        }
                    },
                    onDoubleTap = { _, _, _, _ -> onToggleFullscreen() },
                    onWheel = { delta -> adjustVolume(delta * 5) },
                ).also { canvas ->
                    canvas.addHierarchyListener {
                        playerWindow = SwingUtilities.getWindowAncestor(canvas) as? JFrame
                    }
                }
            },
        )
    }

    val overlayOwner = playerWindow ?: return
    PlayerOverlayWindow(
        owner = overlayOwner,
        focusable = true,
        // Not a function reference: those are equal whatever they capture, so it would never update.
        onPreviewKeyEvent = { handlePlayerKeyEvent(it) },
    ) {
        DesktopPlayerOverlayContent(
            animeId = anime?.id,
            episodeId = currentEpisode?.id,
            animeDisplayMode = anime?.displayMode,
            displayTitle = displayTitle,
            displaySubtitle = displaySubtitle,
            loadingMessage = loadingMessage,
            errorMessage = errorMessage,
            mpvInitialized = mpvInitialized,
            isPaused = isPaused,
            timePos = shownPos,
            duration = duration,
            readAheadPos = readAheadPos,
            volume = volume,
            isMuted = isMuted,
            speed = speed.toFloat(),
            isFullscreen = isFullscreen,
            hasPrevious = prevEp != null,
            hasNext = nextEp != null,
            controlsShown = controlsShown,
            controlsLocked = controlsLocked,
            autoPlayEnabled = autoplayEnabled,
            invertDuration = invertDuration,
            playerUpdateText = playerUpdateText,
            sheetShown = sheetShown,
            panelShown = panelShown,
            dialogShown = dialogShown,
            hasLookupPopup = lookupRequest != null,
            hasVideoOcrOverlay = videoOcrScreenshot != null,
            subtitles = subTracks,
            selectedSubtitles = selectedSubtitles,
            audioTracks = audioTracks,
            selectedAudio = activeAid,
            jimakuState = jimakuState,
            jimakuTitle = jimakuTitleOverride,
            currentJimakuTitle = currentJimakuGuess().title,
            isLoadingHosters = isLoadingHosters,
            hosterState = hosterState,
            expandedHosters = expandedHosters,
            selectedVideoIndex = selectedVideoIndex,
            displayHosters = Pair(true, loadedHosters.size > 1),
            currentChapter = currentChapter,
            chapters = chapterSegments,
            decoder = currentDecoder,
            sleepTimerRemaining = sleepTimerRemaining,
            customButtons = customButtons.toImmutableList(),
            primaryCustomButton = primaryCustomButton,
            primaryCustomButtonTitle = primaryCustomButtonTitle,
            skipIntroButton = skipIntroText,
            showScreenshotSubtitles = showScreenshotSubtitles,
            cachePath = context.cacheDir.path,
            subtitleCues = subtitleCues.toImmutableList(),
            activeSubtitleCueIndices = activeCueIndices,
            activeSubtitleCueIndex = activeCueIndex,
            nearestSubtitleCueIndex = nearestCueIndex,
            subtitleListTrack = subtitleListTrack,
            hasSecondarySubtitle = activeSecondarySid > 0,
            subtitleListEmptyReason = subtitleEmptyReason,
            subtitleListTiming = subtitleListTiming,
            episodeList = dbEpisodes,
            currentEpisodeIndex = currentIdx.coerceAtLeast(0),
            dateRelativeTime = dateRelativeTime,
            dateFormat = dateFormat,
            onPokeControls = ::pokeControls,
            onToggleControls = {
                controlsShown = !controlsShown
                if (controlsShown) userActivityTick++
            },
            onToggleLock = {
                controlsLocked = !controlsLocked
                playerUpdateText = if (controlsLocked) "Controls locked" else "Controls unlocked"
                pokeControls()
            },
            onBack = ::exitPlayer,
            onToggleFullscreen = onToggleFullscreen,
            onTogglePause = ::togglePause,
            onSeekTo = { target ->
                isSeekingSlider = true
                sliderPos = target.toDouble()
                pokeControls()
            },
            onSeekFinished = {
                val target = sliderPos
                isSeekingSlider = false
                timePos = target
                if (mpvInitialized) {
                    MPVLib.command(arrayOf("seek", target.toString(), "absolute"))
                }
            },
            onSeekBy = ::seekBy,
            onPrevEpisode = {
                if (prevEp != null) {
                    persistProgress()
                    activeEpisodeId = prevEp.id
                }
            },
            onNextEpisode = {
                if (nextEp != null) {
                    persistProgress()
                    activeEpisodeId = nextEp.id
                }
            },
            onAdjustVolume = ::adjustVolume,
            onSetVolume = ::setVolumeDirect,
            onToggleMute = ::toggleMute,
            onToggleAutoPlay = { enabled ->
                autoplayEnabled = enabled
                playerPreferences?.autoplayEnabled()?.set(enabled)
                playerUpdateText = if (enabled) "Auto-play: On" else "Auto-play: Off"
            },
            onToggleInvertDuration = {
                invertDuration = !invertDuration
                playerPreferences?.invertDuration()?.set(invertDuration)
            },
            onCycleRotate = {
                cycleRotate()
                playerUpdateText = "Rotate: ${videoRotateDeg}°"
            },
            onCycleAspect = ::cycleAspect,
            onSpeedChange = { nextSpeed ->
                val clamped = nextSpeed.toDouble().coerceIn(0.25, 4.0)
                speed = clamped
                if (mpvInitialized) MPVLib.setPropertyDouble("speed", clamped)
                playerPreferences?.playerSpeed()?.set(clamped.toFloat())
                playerUpdateText = "${trimSpeed(clamped)}x"
            },
            onTapVideo = ::lookupSubtitleAt,
            onLookupCurrentSubtitle = ::lookupCurrentSubtitle,
            onVideoOcrClick = ::openVideoOcr,
            onPressSkipIntroButton = { onSkipIntro() },
            onOpenSheet = { sheet ->
                panelShown = Panels.None
                sheetShown = sheet
            },
            onOpenPanel = { panel ->
                sheetShown = Sheets.None
                panelShown = panel
            },
            onOpenDialog = { dialog ->
                sheetShown = Sheets.None
                dialogShown = dialog
            },
            onDismissSheet = {
                sheetShown = Sheets.None
                jimakuState = JimakuState.Idle
            },
            onDismissPanel = { panelShown = Panels.None },
            onDismissDialog = { dialogShown = Dialogs.None },
            onAddSubtitle = ::addSubtitleFromUri,
            onSelectSubtitle = ::toggleSubtitleTrack,
            onSearchJimaku = ::searchJimakuSubtitles,
            onSaveJimakuApiKeyAndSearch = ::saveJimakuApiKeyAndSearch,
            onSelectJimakuEntry = ::loadJimakuEntryFiles,
            onSelectJimakuFile = ::downloadJimakuFile,
            onDismissJimaku = { jimakuState = JimakuState.Idle },
            onUpdateJimakuTitle = { nextTitle ->
                jimakuTitleOverride = nextTitle
                subtitlePreferences.jimakuTitleForAnime(anime?.id).set(nextTitle)
            },
            onAddAudio = ::addAudioFromUri,
            onSelectAudio = { id ->
                if (mpvInitialized) {
                    mpvView.aid = id
                    activeAid = id
                    refreshTracks()
                }
            },
            onClickHoster = { idx ->
                expandedHosters = expandedHosters.mapIndexed { i, open -> if (i == idx) !open else open }
            },
            onClickVideo = ::selectHosterVideo,
            onSeekToChapter = { idx ->
                val chap = chapterSegments.getOrNull(idx)
                if (chap != null && mpvInitialized) {
                    MPVLib.command(arrayOf("seek", chap.start.toString(), "absolute"))
                    sheetShown = Sheets.None
                }
            },
            onUpdateDecoder = { nextDecoder ->
                currentDecoder = nextDecoder
                if (mpvInitialized) {
                    MPVLib.setPropertyString("hwdec", nextDecoder.value)
                    playerUpdateText = "Decoder: ${nextDecoder.title}"
                }
            },
            onStartSleepTimer = { seconds ->
                sleepTimerRemaining = seconds.coerceAtLeast(0)
                playerUpdateText = if (seconds > 0) "Sleep timer: ${seconds / 60}m" else "Sleep timer off"
            },
            onToggleShowScreenshotSubtitles = { showScreenshotSubtitles = it },
            onSetAsCover = ::setCoverFromStream,
            onShareScreenshot = ::copyScreenshotToClipboard,
            onSaveScreenshot = ::saveScreenshotFromStream,
            takeScreenshot = ::captureScreenshotStream,
            onSelectSubtitleListTrack = {
                subtitleListTrack = it
                refreshSubtitleCues()
            },
            onSelectSubtitleCue = { idx ->
                val cue = subtitleCues.getOrNull(idx)
                if (cue != null && mpvInitialized) {
                    MPVLib.command(arrayOf("seek", cue.positionSeconds.toString(), "absolute"))
                }
            },
            subtitleSyncRunning = subtitleSyncRunning,
            hasSubtitleSyncReference = { mpvInitialized && subtitleSync.hasReference(subtitleListTrack, activeVideo) },
            onAutoSyncSubtitle = { mode ->
                if (mpvInitialized) {
                    subtitleSync.start(subtitleListTrack, activeVideo, currentPlayback?.headers.orEmpty(), mode = mode)
                }
            },
            onCancelSubtitleSync = { subtitleSync.cancel() },
            onSyncSubtitleCue = { idx ->
                val cue = subtitleCues.getOrNull(idx)
                if (cue != null && mpvInitialized) {
                    val delta = timePos - cue.positionSeconds
                    val curDelay = MPVLib.getPropertyDouble("sub-delay") ?: 0.0
                    MPVLib.setPropertyDouble("sub-delay", curDelay + delta)
                    playerUpdateText = "Sub delay synced"
                }
            },
            onLookupSubtitleCueWord = { req -> openSubtitleLookup(req) },
            onSubtitleRegexFiltersChanged = {
                if (mpvInitialized) {
                    MPVLib.setPropertyBoolean("sub-text-filter-refresh", true)
                }
                refreshSubtitleCues()
                playerUpdateText = "Subtitle filters updated"
            },
            onBookmarkEpisode = { epId, bookmarked ->
                if (epId != null) {
                    scope.launch(Dispatchers.IO) {
                        runCatching {
                            updateEpisode.await(EpisodeUpdate(id = epId, bookmark = bookmarked))
                            episodeList = episodeList.map { if (it.id == epId) it.copy(bookmark = bookmarked) else it }
                        }
                    }
                }
            },
            onSelectEpisode = { epId ->
                dialogShown = Dialogs.None
                if (epId != null && epId != activeEpisodeId) {
                    persistProgress()
                    activeEpisodeId = epId
                }
            },
            lookupPopupContent = {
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
                    val mediaRequest = remember(lookup) {
                        mediaCapture.createSubtitleAudioMediaRequest(
                            lookup.cueStartSeconds,
                            lookup.cueEndSeconds,
                        )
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
                        onRequestScreenshot = { mediaCapture.captureVideoFrameForOcr() },
                        onRequestCover = { anime?.let { loadCoverBytes(it) } },
                        onRequestAnimatedScene = {
                            mediaCapture.captureAnimatedVideoForAnki(
                                startSeconds = lookup.cueStartSeconds,
                                endSeconds = lookup.cueEndSeconds,
                            )
                        },
                        mediaRequest = mediaRequest,
                        onAnkiMediaWarnings = context::showPlayerAnkiMediaWarnings,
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
            },
            videoOcrOverlayContent = {
                val frame = videoOcrScreenshot
                if (frame != null) {
                    DesktopPlayerVideoOcrOverlay(
                        screenshot = frame,
                        anime = anime,
                        episode = currentEpisode,
                        source = activeSource,
                        createVideoOcrAudioMediaRequest = mediaCapture::createVideoOcrAudioMediaRequest,
                        captureVideoOcrAnimatedForAnki = {
                            val center = timePos
                            val pad = dictionaryPreferences.videoOcrSentenceAudioPaddingSeconds().get().toDouble()
                            mediaCapture.captureAnimatedVideoForAnki(
                                startSeconds = (center - pad).coerceAtLeast(0.0),
                                endSeconds = center + pad,
                            )
                        },
                        loadCoverBytes = { anime?.let { loadCoverBytes(it) } },
                        onDismiss = ::closeVideoOcr,
                    )
                }
            },
        )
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
