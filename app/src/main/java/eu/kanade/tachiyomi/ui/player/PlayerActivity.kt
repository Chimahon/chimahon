/*
 * Copyright 2024 Abdallah Mehiz
 * https://github.com/abdallahmehiz/mpvKt
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

/**
 * Code is a mix between PlayerActivity from mpvKt and the former
 * PlayerActivity from Aniyomi.
 */

package eu.kanade.tachiyomi.ui.player

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Configuration
import android.graphics.Rect
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Looper
import android.util.Rational
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.media.AudioAttributesCompat
import androidx.media.AudioFocusRequestCompat
import androidx.media.AudioManagerCompat
import com.hippo.unifile.UniFile
import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.HttpServer
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.serialize
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.data.connections.discord.DiscordRPCService
import eu.kanade.tachiyomi.data.connections.discord.PlayerData
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.data.torrentServer.service.TorrentServerService
import eu.kanade.tachiyomi.databinding.PlayerLayoutBinding
import eu.kanade.tachiyomi.network.NetworkPreferences
import eu.kanade.tachiyomi.torrentServer.TorrentServerApi
import eu.kanade.tachiyomi.torrentServer.TorrentServerUtils
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.ui.controller.ControllerAction
import eu.kanade.tachiyomi.ui.controller.ControllerInput
import eu.kanade.tachiyomi.ui.controller.ControllerPreferences
import eu.kanade.tachiyomi.ui.controller.Direction
import eu.kanade.tachiyomi.ui.controller.Host
import eu.kanade.tachiyomi.ui.controller.LookupCursor
import eu.kanade.tachiyomi.ui.controller.LookupCursorOverlay
import eu.kanade.tachiyomi.ui.controller.Situation
import eu.kanade.tachiyomi.ui.controller.WordFinder
import eu.kanade.tachiyomi.ui.controller.isTyping
import eu.kanade.tachiyomi.ui.controller.performNavigation
import eu.kanade.tachiyomi.ui.controller.performOrIgnore
import eu.kanade.tachiyomi.ui.controller.wordFinder
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.ScreenLookupPermissionActivity
import eu.kanade.tachiyomi.ui.dictionary.ScreenLookupService
import eu.kanade.tachiyomi.ui.dictionary.ScreenLookupServiceState
import eu.kanade.tachiyomi.ui.player.controls.PlayerControls
import eu.kanade.tachiyomi.ui.player.controls.SubtitleCursorTarget
import eu.kanade.tachiyomi.ui.player.controls.SubtitleLookup
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.GesturePreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils.Companion.getStringRes
import eu.kanade.tachiyomi.ui.player.utils.safeResumePositionMillis
import eu.kanade.tachiyomi.util.system.powerManager
import eu.kanade.tachiyomi.util.system.toShareIntent
import eu.kanade.tachiyomi.util.system.toast
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNonCancellable
import tachiyomi.core.common.util.lang.launchUI
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.core.common.util.system.UrlUtils
import tachiyomi.domain.custombuttons.model.CustomButton
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.ank.AMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Calendar
import kotlin.math.ceil
import kotlin.math.floor

class PlayerActivity : BaseActivity() {
    private val viewModel by viewModels<PlayerViewModel>(factoryProducer = { PlayerViewModelProviderFactory(this) })
    private val binding by lazy { PlayerLayoutBinding.inflate(layoutInflater) }
    private val playerObserver by lazy { PlayerObserver(this) }
    val player by lazy { binding.player }
    val windowInsetsController by lazy { WindowCompat.getInsetsController(window, window.decorView) }
    val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    private var mediaSession: MediaSession? = null
    private val gesturePreferences: GesturePreferences by lazy { viewModel.gesturePreferences }
    private val playerPreferences: PlayerPreferences by lazy { viewModel.playerPreferences }
    // AY -->
    private var httpServer: HttpServer? = null
    // <-- AY
    private val audioPreferences: AudioPreferences = Injekt.get()
    private val advancedPlayerPreferences: AdvancedPlayerPreferences = Injekt.get()
    private val connectionsPreferences: ConnectionsPreferences = Injekt.get()
    private val subtitlePreferences: SubtitlePreferences = Injekt.get()
    private val networkPreferences: NetworkPreferences = Injekt.get()
    private val storageManager: StorageManager = Injekt.get()

    // Cast -->
    val castManager: CastManager by lazy { CastManager(this, Injekt.get()) }
    // <-- Cast

    private var audioFocusRequest: AudioFocusRequestCompat? = null
    private var restoreAudioFocus: () -> Unit = {}

    private var pipRect: Rect? = null
    private val pipGuard by lazy {
        PictureInPictureGuard(
            initiallyAvailable = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
                playerPreferences.enablePip().get(),
            onRejected = { error ->
                logcat(LogPriority.WARN, error) {
                    "Picture-in-picture disabled after framework rejection"
                }
            },
        )
    }
    val isPipSupportedAndEnabled: Boolean
        get() = pipGuard.isAvailable

    private var pipReceiver: BroadcastReceiver? = null

    private val noisyReceiver = object : BroadcastReceiver() {
        var initialized = false
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                viewModel.pause()
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    private val twoFingerTapSlop by lazy { ViewConfiguration.get(this).scaledTouchSlop }
    private var twoFingerTapTracking = false
    private var twoFingerTapConsuming = false
    private var twoFingerTapStartTime = 0L
    private var twoFingerTapStartX = 0f
    private var twoFingerTapStartY = 0f
    private var twoFingerTapStartSpan = 0f

    companion object {
        private const val EXTRA_STANDALONE_VIDEO = "standaloneVideo"
        private const val EXTRA_STANDALONE_VIDEO_URL = "standaloneVideoUrl"
        private const val EXTRA_STANDALONE_VIDEO_TITLE = "standaloneVideoTitle"

        private const val EXTRA_YOUTUBE_VIDEO = "youtubeVideo"
        private const val EXTRA_YOUTUBE_VIDEO_URL = "youtubeVideoUrl"

        private val MPV_OPTION_NAME_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9_-]*$")
        private val MPV_PLAIN_OPTION_VALUE_REGEX = Regex("^[a-zA-Z0-9_.:/+-]*$")

        fun newIntent(
            context: Context,
            animeId: Long?,
            episodeId: Long?,
            hostList: List<Hoster>? = null,
            hostIndex: Int? = null,
            vidIndex: Int? = null,
        ): Intent {
            return Intent(context, PlayerActivity::class.java).apply {
                putExtra("animeId", animeId)
                putExtra("episodeId", episodeId)
                hostIndex?.let { putExtra("hostIndex", it) }
                vidIndex?.let { putExtra("vidIndex", it) }
                hostList?.let { putExtra("hostList", it.serialize()) }
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }

        fun newStandaloneIntent(
            context: Context,
            uri: Uri,
            title: String? = null,
        ): Intent {
            return Intent(context, PlayerActivity::class.java).apply {
                data = uri
                putExtra(EXTRA_STANDALONE_VIDEO, true)
                putExtra(EXTRA_STANDALONE_VIDEO_URL, uri.toString())
                title?.let { putExtra(EXTRA_STANDALONE_VIDEO_TITLE, it) }
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                if (uri.scheme.equals("content", ignoreCase = true) || uri.scheme.equals("file", ignoreCase = true)) {
                    clipData = ClipData.newUri(
                        context.contentResolver,
                        title ?: uri.lastPathSegment ?: "video",
                        uri,
                    )
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }

        fun newYoutubeIntent(
            context: Context,
            videoUrl: String,
        ): Intent
        {
            return Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_YOUTUBE_VIDEO, true)
                putExtra(EXTRA_YOUTUBE_VIDEO_URL, videoUrl)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
    }


    @SuppressLint("MissingSuperCall")
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)

        if (intent.isYoutubeVideoIntent())
        {
            player.isExiting = false
            val videoUrl = intent.getStringExtra(EXTRA_YOUTUBE_VIDEO_URL)
            if (videoUrl != null)
            {
                // Create anime and episodes
                viewModel.loadYoutubeVideo(videoUrl)
                setIntent(intent)
                return
            }
            else
            {
                toast("Failed to get youtube url")
                logcat(LogPriority.ERROR) { "Failed to get youtube url" }
                finish()
                return
            }
        }

        if (intent.isStandaloneVideoIntent()) {
            player.isExiting = false
            val standaloneVideo = intent.toStandaloneVideo()
            if (standaloneVideo != null) {
                viewModel.loadStandaloneVideo(standaloneVideo)
                setIntent(intent)
                return
            }
            finish()
            return
        }

        val animeId = intent.getLongExtra("animeId", -1)
        val episodeId = intent.getLongExtra("episodeId", -1)
        val hostList = intent.getStringExtra("hostList") ?: ""
        val hostIndex = intent.getIntExtra("hostIndex", -1)
        val vidIndex = intent.getIntExtra("vidIndex", -1)
        if (animeId == -1L || episodeId == -1L) {
            val standaloneVideo = intent.toStandaloneVideo()
            if (standaloneVideo != null) {
                viewModel.loadStandaloneVideo(standaloneVideo)
                setIntent(intent)
                return
            }
            finish()
            return
        }
        NotificationReceiver.dismissNotification(
            this,
            animeId.hashCode(),
            Notifications.ID_NEW_EPISODES,
        )

        viewModel.saveCurrentEpisodeWatchingProgress()

        lifecycleScope.launchNonCancellable {
            viewModel.updateIsLoadingEpisode(true)
            viewModel.updateIsLoadingHosters(true)

            val initResult = viewModel.init(animeId, episodeId, hostList, hostIndex, vidIndex)
            val initialized = initResult.second.getOrDefault(false)
            if (!initialized) {
                val exception = initResult.second.exceptionOrNull() ?: IllegalStateException(
                    "Unknown error",
                )
                withUIContext {
                    setInitialEpisodeError(exception)
                }
            }

            viewModel.updateIsLoadingHosters(false)

            if (initialized) {
                lifecycleScope.launch {
                    viewModel.loadHosters(
                        source = viewModel.currentSource.value!!,
                        hosterList = initResult.first.hosterList ?: emptyList(),
                        hosterIndex = initResult.first.videoIndex.first,
                        videoIndex = initResult.first.videoIndex.second,
                    )
                }
            }
        }

        setIntent(intent)
    }

    private fun Intent.isYoutubeVideoIntent(): Boolean {
        if (getBooleanExtra(EXTRA_YOUTUBE_VIDEO, false)) return true
        if (hasExtra(EXTRA_YOUTUBE_VIDEO_URL)) return true
        return false
    }

    private fun Intent.isStandaloneVideoIntent(): Boolean {
        if (getBooleanExtra(EXTRA_STANDALONE_VIDEO, false)) return true
        if (hasExtra(EXTRA_STANDALONE_VIDEO_URL)) return true
        return data != null && !hasExtra("animeId") && !hasExtra("episodeId")
    }

    private fun Intent.toStandaloneVideo(): Video? {
        val uriString = getStringExtra(EXTRA_STANDALONE_VIDEO_URL)
            ?: data?.toString()
            ?: return null
        val title = getStringExtra(EXTRA_STANDALONE_VIDEO_TITLE)
            ?: data?.let { uri ->
                runCatching { uri.getFileName(this@PlayerActivity) }.getOrNull()
                    ?: uri.lastPathSegment
            }
            ?: uriString.substringAfterLast('/').substringBefore('?')

        return Video(
            videoUrl = uriString,
            videoTitle = title,
            initialized = true
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        registerSecureActivity(this)
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        setupPlayerMPV()
        setupPlayerAudio()
        setupMediaSession()
        setupPlayerOrientation()

        Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
            runOnUiThread {
                toast(throwable.message)
            }
            logcat(LogPriority.ERROR, throwable)
            finish()
        }

        viewModel.eventFlow
            .onEach { event ->
                when (event) {
                    is PlayerViewModel.Event.SavedImage -> {
                        onSaveImageResult(event.result)
                    }
                    is PlayerViewModel.Event.ShareImage -> {
                        onShareImageResult(event.uri, event.seconds)
                    }
                    is PlayerViewModel.Event.SetCoverResult -> {
                        onSetAsCoverResult(event.result)
                    }
                    is PlayerViewModel.Event.OcrFailed -> {
                        toast("Could not capture video frame")
                    }
                }
            }
            .launchIn(lifecycleScope)

        player.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) cursor.hide()
        }

        // KMK -->
        viewModel.viewModelScope.launchIO {
            updateDiscordRPC(exitingPlayer = false)
        }
        // <-- KMK

        // Cast -->
        castManager
        // <-- Cast

        binding.controls.setContent {
            TachiyomiTheme {
                SubtitleCursor()
                PlayerControls(
                    viewModel = viewModel,
                    castManager = castManager, // Pass the castManager instance
                    subtitleLookup = subtitleLookup,
                    onBackPress = {
                        if (isPipSupportedAndEnabled && player.paused == false && playerPreferences.pipOnExit().get()) {
                            if (!enterPictureInPictureIfAvailable()) {
                                finish()
                            }
                        } else {
                            finish()
                        }
                    },
                    modifier = Modifier.onGloballyPositioned {
                        pipRect = run {
                            val boundsInWindow = it.boundsInWindow()
                            Rect(
                                boundsInWindow.left.toInt(),
                                boundsInWindow.top.toInt(),
                                boundsInWindow.right.toInt(),
                                boundsInWindow.bottom.toInt(),
                            )
                        }
                    },
                )
            }
        }

        onNewIntent(this.intent)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        return if (observeTwoFingerOcrTap(ev)) {
            true
        } else {
            super.dispatchTouchEvent(ev)
        }
    }

    private fun observeTwoFingerOcrTap(event: MotionEvent): Boolean {
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                twoFingerTapTracking = false
                twoFingerTapConsuming = false
                false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount == 2) {
                    twoFingerTapTracking = true
                    twoFingerTapConsuming = true
                    twoFingerTapStartTime = event.eventTime
                    twoFingerTapStartX = event.twoFingerFocusX()
                    twoFingerTapStartY = event.twoFingerFocusY()
                    twoFingerTapStartSpan = event.twoFingerSpan()
                    cancelChildTouchStream(event)
                } else {
                    twoFingerTapTracking = false
                }
                twoFingerTapConsuming
            }
            MotionEvent.ACTION_MOVE -> {
                if (twoFingerTapTracking && !event.isTwoFingerTapCandidate()) {
                    twoFingerTapTracking = false
                }
                twoFingerTapConsuming
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (
                    twoFingerTapTracking &&
                    event.pointerCount == 2 &&
                    event.eventTime - twoFingerTapStartTime <= ViewConfiguration.getDoubleTapTimeout().toLong() &&
                    event.isTwoFingerTapCandidate()
                ) {
                    viewModel.requestOcr()
                }
                twoFingerTapTracking = false
                twoFingerTapConsuming
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL,
            -> {
                val wasConsuming = twoFingerTapConsuming
                twoFingerTapTracking = false
                twoFingerTapConsuming = false
                wasConsuming
            }
            else -> twoFingerTapConsuming
        }
    }

    private fun cancelChildTouchStream(event: MotionEvent) {
        val cancelEvent = MotionEvent.obtain(event).apply {
            action = MotionEvent.ACTION_CANCEL
        }
        super.dispatchTouchEvent(cancelEvent)
        cancelEvent.recycle()
    }

    private fun MotionEvent.isTwoFingerTapCandidate(): Boolean {
        if (pointerCount != 2) return false
        return kotlin.math.abs(twoFingerFocusX() - twoFingerTapStartX) <= twoFingerTapSlop &&
            kotlin.math.abs(twoFingerFocusY() - twoFingerTapStartY) <= twoFingerTapSlop &&
            kotlin.math.abs(twoFingerSpan() - twoFingerTapStartSpan) <= twoFingerTapSlop
    }

    private fun MotionEvent.twoFingerFocusX(): Float {
        return (getX(0) + getX(1)) / 2f
    }

    private fun MotionEvent.twoFingerFocusY(): Float {
        return (getY(0) + getY(1)) / 2f
    }

    private fun MotionEvent.twoFingerSpan(): Float {
        return kotlin.math.hypot(getX(0) - getX(1), getY(0) - getY(1))
    }

    override fun onDestroy() {
        player.isExiting = true

        audioFocusRequest?.let {
            AudioManagerCompat.abandonAudioFocusRequest(audioManager, it)
        }
        audioFocusRequest = null

        mediaSession?.let {
            it.isActive = false
            it.release()
        }

        if (noisyReceiver.initialized) {
            unregisterReceiver(noisyReceiver)
            noisyReceiver.initialized = false
        }

        MPVLib.removeLogObserver(playerObserver)
        MPVLib.removeObserver(playerObserver)
        // Last-resort stop: the static MPVLib singleton keeps decoding after the
        // surface is gone, so an orphaned stop here prevents background audio.
        MPVLib.command(arrayOf("stop"))
        player.destroyPlayer()
        castManager.cleanup()
        // AY -->
        stopHttpServer()
        // <-- AY

        // KMK -->
        updateDiscordRPC(exitingPlayer = true)
        // <-- KMK

        super.onDestroy()
    }

    override fun onPause() {
        viewModel.saveCurrentEpisodeWatchingProgress()

        // Mantener sesión Cast activa
        castManager.maintainCastSessionBackground()

        // KMK -->
        updateDiscordRPC(exitingPlayer = true)
        // <-- KMK



        if (isInPictureInPictureMode) {
            super.onPause()
            return
        }

        player.isExiting = true
        if (isFinishing) {
            MPVLib.command(arrayOf("stop"))
        } else {
            viewModel.pause()
        }

        super.onPause()
    }

    override fun onStop() {
        window.attributes.screenBrightness.let {
            if (playerPreferences.rememberPlayerBrightness().get() && it != -1f) {
                playerPreferences.playerBrightnessValue().set(it)
            }
        }

        if (isInPictureInPictureMode) {
            if (powerManager?.isInteractive == true) {
                viewModel.deletePendingEpisodes()
            }
        } else if (isFinishing) {
            MPVLib.command(arrayOf("stop"))
        }

        super.onStop()
    }

    @SuppressLint("MissingSuperCall")
    override fun onUserLeaveHint() {
        if (isPipSupportedAndEnabled && player.paused == false && playerPreferences.pipOnExit().get()) {
            enterPictureInPictureIfAvailable()
        }
        super.onUserLeaveHint()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (isPipSupportedAndEnabled && player.paused == false && playerPreferences.pipOnExit().get()) {
            if (viewModel.sheetShown.value == Sheets.None &&
                viewModel.panelShown.value == Panels.None &&
                viewModel.dialogShown.value == Dialogs.None
            ) {
                if (!enterPictureInPictureIfAvailable()) {
                    finish()
                }
            }
        } else {
            finish()
        }
    }

    override fun onStart() {
        super.onStart()
        updatePictureInPictureParamsIfAvailable()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        binding.root.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LOW_PROFILE
        windowInsetsController.hide(WindowInsetsCompat.Type.systemBars())
        windowInsetsController.hide(WindowInsetsCompat.Type.navigationBars())
        windowInsetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode = if (playerPreferences.playerFullscreen().get()) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            }
        }

        if (playerPreferences.rememberPlayerBrightness().get()) {
            playerPreferences.playerBrightnessValue().get().let {
                if (it != -1f) viewModel.changeBrightnessTo(it)
            }
        }


        castManager.apply {
            registerSessionListener()
            if (castState.value == CastManager.CastState.CONNECTED) {
                updateCastState(CastManager.CastState.CONNECTED)
            }
            viewModel.isCasting.value = castState.value == CastManager.CastState.CONNECTED
        }
    }

    private fun executeMPVCommand(commands: Array<String>) {
        if (!player.isExiting) {
            MPVLib.command(commands)
        }
    }

    private fun loadPlayableUrl(url: String) {
        player.loadFileWhenSurfaceReady(url)
    }

    private fun setupPlayerMPV() {
        val logLevel = if (networkPreferences.verboseLogging().get()) "info" else "warn"
        val internalConfigDir = applicationContext.filesDir.path

        val configDir = resolveMpvConfigDirectory(
            internalConfigDirectory = internalConfigDir,
            useExternalConfigDirectory = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                Environment.isExternalStorageManager(),
            externalConfigDirectory = { storageManager.getMPVConfigDirectory()?.filePath },
            onExternalFailure = { error ->
                logcat(LogPriority.WARN, error) {
                    "Failed to resolve external MPV config directory; using internal storage"
                }
            },
        )

        val mpvConfFile = File("$configDir/mpv.conf")
        advancedPlayerPreferences.mpvConf().get().let {
            // User options follow the defaults so explicit subtitle settings still take priority.
            mpvConfFile.writeText("sub-auto=fuzzy\nsub-file-paths=ass:srt:sub:subs:subtitles\n$it")
        }
        val mpvInputFile = File("$configDir/input.conf")
        advancedPlayerPreferences.mpvInput().get().let { mpvInputFile.writeText(it) }

        copyScripts()
        copyAssets(internalConfigDir, "cacert.pem")
        if (configDir != internalConfigDir) {
            removeUnmodifiedAssetCopy(configDir, "cacert.pem")
        }
        writeFontsConf(configDir)

        player.initialize(
            configDir = configDir,
            cacheDir = applicationContext.cacheDir.path,
            logLvl = logLevel,
        )
        MPVLib.addLogObserver(playerObserver)
        MPVLib.addObserver(playerObserver)
    }

    private fun copyScripts() {
        // First, delete all present scripts
        val scriptsDir = {
            UniFile.fromFile(applicationContext.filesDir)?.createDirectory("scripts")
        }
        val scriptOptsDir = {
            UniFile.fromFile(applicationContext.filesDir)?.createDirectory("script-opts")
        }
        scriptsDir()?.delete()
        scriptOptsDir()?.delete()

        // Then, copy the scripts from the Aniyomi directory
        if (advancedPlayerPreferences.mpvScripts().get()) {
            val scriptDirFiles = storageManager.getScriptsDirectory()?.listFiles()
            if (scriptDirFiles != null) {
                for (uniFile in scriptDirFiles) {
                    val outFile = scriptsDir()?.createFile(uniFile.name)
                    outFile?.let {
                        uniFile.openInputStream().copyTo(it.openOutputStream())
                    }
                }
            }
            val scriptOptsDirFiles = storageManager.getScriptOptsDirectory()?.listFiles()
            if (scriptOptsDirFiles != null) {
                for (uniFile in scriptOptsDirFiles) {
                    val outFile = scriptOptsDir()?.createFile(uniFile.name)
                    outFile?.let {
                        uniFile.openInputStream().copyTo(it.openOutputStream())
                    }
                }
            }
        }

        // Copy over the bridge file
        val luaFile = scriptsDir()?.createFile("aniyomi.lua")
        val luaBridge = assets.open("aniyomi.lua")
        luaFile?.openOutputStream()?.bufferedWriter()?.use { scriptLua ->
            luaBridge.bufferedReader().use { scriptLua.write(it.readText()) }
        }
    }

    private fun copyAssets(configDir: String, vararg files: String) {
        val assetManager = this.assets
        for (filename in files) {
            var ins: InputStream? = null
            var out: OutputStream? = null
            try {
                ins = assetManager.open(filename, AssetManager.ACCESS_STREAMING)
                val outFile = File("$configDir/$filename")
                // Note that .available() officially returns an *estimated* number of bytes available
                // this is only true for generic streams, asset streams return the full file size
                if (outFile.length() == ins.available().toLong()) {
                    logcat(LogPriority.VERBOSE) { "Skipping copy of asset file (exists same size): $filename" }
                    continue
                }
                out = FileOutputStream(outFile)
                ins.copyTo(out)
                logcat(LogPriority.WARN) { "Copied asset file: $filename" }
            } catch (e: IOException) {
                logcat(LogPriority.ERROR, e) { "Failed to copy asset file: $filename" }
            } finally {
                ins?.close()
                out?.close()
            }
        }
    }

    private fun removeUnmodifiedAssetCopy(configDir: String, filename: String) {
        val file = File(configDir, filename)
        if (!file.isFile) return

        try {
            val isBundledAsset = assets.open(filename).use { asset ->
                file.inputStream().use { copiedAsset ->
                    copiedAsset.readBytes().contentEquals(asset.readBytes())
                }
            }
            if (isBundledAsset && !file.delete()) {
                logcat(LogPriority.WARN) { "Failed to remove unused asset file: $filename" }
            }
        } catch (e: IOException) {
            logcat(LogPriority.ERROR, e) { "Failed to remove unused asset file: $filename" }
        }
    }

    /**
     * Writes a fontconfig file so mpv can resolve Android system fonts in addition to
     * user-provided ones. mpv reads `<configDir>/fonts.conf` automatically at init.
     */
    private fun writeFontsConf(configDir: String) {
        val fontsDir = chimahon.novel.data.FontManager.getFontsDir(applicationContext)
        if (!fontsDir.exists()) fontsDir.mkdirs()
        val parts = listOfNotNull(
            "<fontconfig>",
            // Android system fonts reside here
            "<dir>/system/fonts/</dir>",
            "<dir>/product/fonts/</dir>",
            // User provided fonts
            "<dir>${fontsDir.path}</dir>",
            // Point fontconfig to the right cache path so that caching works
            "<cachedir>${applicationContext.cacheDir.path}</cachedir>",
            // Conveniently there is *no* Java API to query the system default fonts, but we can
            // manually specify the font families we know Android uses and provides by default.
            // (compare to 60-latin.conf shipped with fontconfig)
            "<alias><family>serif</family>",
            "<prefer><family>Noto Serif</family></prefer>",
            "</alias>",
            "<alias><family>Sans Serif</family>",
            "<prefer>",
            "<family>Roboto</family>",
            "<family>Noto Sans</family>", // other languages
            "</prefer>",
            "</alias>",
            "<alias><family>monospace</family>",
            "<prefer><family>Droid Sans Mono</family></prefer>",
            "</alias>",
            "</fontconfig>",
        )
        try {
            File("$configDir/fonts.conf").bufferedWriter().use {
                it.write(parts.joinToString("\n"))
            }
        } catch (e: IOException) {
            logcat(LogPriority.ERROR, e) { "Failed to write fonts.conf" }
        }
    }

    fun setupCustomButtons(buttons: List<CustomButton>) {
        CoroutineScope(Dispatchers.IO).launchIO {
            val scriptsDir = {
                UniFile.fromFile(applicationContext.filesDir)?.createDirectory("scripts")
            }

            val primaryButtonId = viewModel.primaryButton.value?.id ?: 0L

            val customButtonsContent = buildString {
                append(
                    """
                        local lua_modules = mp.find_config_file('scripts')
                        if lua_modules then
                            package.path = package.path .. ';' .. lua_modules .. '/?.lua;' .. lua_modules .. '/?/init.lua;' .. '${scriptsDir()!!.filePath}' .. '/?.lua'
                        end
                        local aniyomi = require 'aniyomi'
                    """.trimIndent(),
                )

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
                }
            }

            val file = scriptsDir()?.createFile("custombuttons.lua")
            file?.openOutputStream()?.bufferedWriter()?.use {
                it.write(customButtonsContent)
            }

            file?.let {
                MPVLib.command(arrayOf("load-script", it.filePath))
            }
        }
    }

    private fun setupPlayerAudio() {
        with(audioPreferences) {
            audioChannels().get().let { MPVLib.setPropertyString(it.property, it.value) }

            val request = AudioFocusRequestCompat.Builder(AudioManagerCompat.AUDIOFOCUS_GAIN).also {
                it.setAudioAttributes(
                    AudioAttributesCompat.Builder().setUsage(AudioAttributesCompat.USAGE_MEDIA)
                        .setContentType(AudioAttributesCompat.CONTENT_TYPE_MUSIC).build(),
                )
                it.setOnAudioFocusChangeListener(audioFocusChangeListener)
            }.build()
            AudioManagerCompat.requestAudioFocus(audioManager, request).let {
                if (it == AudioManager.AUDIOFOCUS_REQUEST_FAILED) return@let
                audioFocusRequest = request
            }
        }
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener {
        when (it) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            -> {
                val oldRestore = restoreAudioFocus
                val wasPlayerPaused = player.paused ?: false
                viewModel.pause()
                restoreAudioFocus = {
                    oldRestore()
                    if (!wasPlayerPaused) viewModel.unpause()
                }
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                MPVLib.command(arrayOf("multiply", "volume", "0.5"))
                restoreAudioFocus = {
                    MPVLib.command(arrayOf("multiply", "volume", "2"))
                }
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                restoreAudioFocus()
                restoreAudioFocus = {}
            }

            AudioManager.AUDIOFOCUS_REQUEST_FAILED -> {
                logcat(LogPriority.DEBUG) { "didn't get audio focus" }
            }
        }
    }

    override fun onResume() {
        // Reconectar Cast si estaba activo
        castManager.apply {
            reconnect()
            registerSessionListener()
        }

        // KMK -->
        updateDiscordRPC(exitingPlayer = false)
        // <-- KMK



        if (!player.isExiting) {
            super.onResume()
            return
        }

        player.isExiting = false
        player.retryPendingLoad()
        super.onResume()

        viewModel.currentVolume.update {
            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).also {
                if (it < viewModel.maxVolume) viewModel.changeMPVVolumeTo(100)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        if (!isInPictureInPictureMode) {
            viewModel.changeVideoAspect(playerPreferences.aspectState().get())
        } else {
            viewModel.hideControls()
        }
        super.onConfigurationChanged(newConfig)
    }

    fun showToast(message: String) {
        runOnUiThread { toast(message) }
    }

    fun openScreenLookup() {
        if (ScreenLookupServiceState.isRunning.value) {
            ScreenLookupService.capture(this)
        } else {
            startActivity(Intent(this, ScreenLookupPermissionActivity::class.java))
        }
    }

    // A bunch of observers

    internal fun onObserverEvent(property: String, value: Long) {
        if (player.isExiting) return
        when (property) {
            "demuxer-cache-time" -> viewModel.updateReadAhead(value = value)
            "volume" -> viewModel.setMPVVolume(value.toInt())
            "volume-max" -> viewModel.volumeBoostCap = value.toInt() - 100
            // "chapter" -> viewModel.updateChapter(value)
            "duration" -> viewModel.duration.update { value.toFloat() }
            "user-data/current-anime/intro-length" -> viewModel.setAnimeSkipIntroLength(value)
        }
    }

    internal fun onObserverEvent(property: String) {
        if (player.isExiting) return
        when (property) {
            "chapter-list" -> {
                viewModel.loadChapters()
                viewModel.updateChapter(0)
            }
            "track-list" -> viewModel.loadTracks()
        }
    }

    internal fun onObserverEvent(property: String, value: Boolean) {
        if (player.isExiting) return
        when (property) {
            "pause" -> {
                if (value && player.paused == true) {
                    viewModel.pause()
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else if (!value && player.paused == false) {
                    viewModel.unpause()
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }

                // KMK -->
                updateDiscordRPC(exitingPlayer = false)
                // <-- KMK

                runCatching {
                    updatePictureInPictureParamsIfAvailable()
                }

            }

            "paused-for-cache" -> {
                viewModel.isLoading.update { value }
            }

            "seeking" -> {
                viewModel.isLoading.update { value }
            }

            "eof-reached" -> {
                endFile(value)
            }
        }
    }

    val trackId: (String) -> Int? = {
        when (it) {
            "auto" -> null
            "no" -> -1
            else -> it.toInt()
        }
    }

    internal fun onObserverEvent(property: String, value: String) {
        if (player.isExiting) return
        when (property.substringBeforeLast("/")) {
            "aid" -> trackId(value)?.let { viewModel.updateAudio(it) }
            "sid" -> trackId(value)?.let { viewModel.updateSubtitle(it, viewModel.selectedSubtitles.value.second) }
            "secondary-sid" -> trackId(value)?.let {
                viewModel.updateSubtitle(viewModel.selectedSubtitles.value.first, it)
            }
            "secondary-sub-text" -> viewModel.onSecondarySubtitleTextChanged(value)
            "hwdec", "hwdec-current" -> viewModel.getDecoder()
            "user-data/aniyomi" -> viewModel.handleLuaInvocation(property, value)
        }
    }

    @SuppressLint("NewApi")
    internal fun onObserverEvent(property: String, value: Double) {
        if (player.isExiting) return
        when (property) {
            "time-pos" -> {
                viewModel.updatePlayBackPos(value.toFloat())
                // Playing on ends the wait for another subtitle, and mpv tells about the time first.
                if (cursor.active && player.paused == true) cursor.onTextChanged()
                viewModel.setChapter(value.toFloat())
            }
            "speed" -> viewModel.playbackSpeed.update { value.toFloat() }
            "video-params/aspect" -> if (isPipSupportedAndEnabled) createPipParams()
        }
    }

    internal fun event(eventId: Int) {
        if (player.isExiting) return
        when (eventId) {
            MPVLib.mpvEventId.MPV_EVENT_FILE_LOADED -> {
                viewModel.viewModelScope.launchIO { fileLoaded() }
            }
            MPVLib.mpvEventId.MPV_EVENT_SEEK -> viewModel.isLoading.update { true }
            MPVLib.mpvEventId.MPV_EVENT_PLAYBACK_RESTART -> {
                player.isExiting = false
                // After a seek, the subtitles are only there from now on.
                cursor.onTextChanged()
            }
        }
    }

    internal fun updatePictureInPictureParamsIfAvailable(): Boolean {
        return pipGuard.runIfAvailable {
            setPictureInPictureParams(createPipParams())
            true
        }
    }

    internal fun enterPictureInPictureIfAvailable(): Boolean {
        return pipGuard.runIfAvailable {
            enterPictureInPictureMode(createPipParams())
        }
    }

    fun createPipParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val anime = viewModel.currentAnime.value
            val episode = viewModel.currentEpisode.value

            if (anime != null && episode != null) {
                builder.setTitle(anime.title).setSubtitle(episode.name)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val autoEnter = playerPreferences.pipOnExit().get()
            builder.setAutoEnterEnabled(player.paused == false && autoEnter)
            builder.setSeamlessResizeEnabled(player.paused == false && autoEnter)
        }
        builder.setActions(
            createPipActions(
                context = this,
                isPaused = player.paused ?: true,
                replaceWithPrevious = playerPreferences.pipReplaceWithPrevious().get(),
                playlistCount = viewModel.currentPlaylist.value.size,
                playlistPosition = viewModel.getCurrentEpisodeIndex(),
            ),
        )
        builder.setSourceRectHint(pipRect)
        player.videoH?.let {
            val height = it
            val width = it * player.getVideoOutAspect()!!
            val rational = Rational(height, width.toInt()).toFloat()
            if (rational in 0.42..2.38) builder.setAspectRatio(Rational(width.toInt(), height))
        }
        return builder.build()
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        if (!isInPictureInPictureMode) {
            pipReceiver?.let {
                unregisterReceiver(pipReceiver)
                pipReceiver = null
            }
        } else {
            updatePictureInPictureParamsIfAvailable()
            viewModel.hideControls()
            viewModel.hideSeekBar()
            viewModel.isBrightnessSliderShown.update { false }
            viewModel.isVolumeSliderShown.update { false }
            viewModel.sheetShown.update { Sheets.None }
            pipReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent == null || intent.action != PIP_INTENTS_FILTER) return
                    when (intent.getIntExtra(PIP_INTENT_ACTION, 0)) {
                        PIP_PAUSE -> viewModel.pause()
                        PIP_PLAY -> viewModel.unpause()
                        PIP_NEXT -> viewModel.changeEpisode(false)
                        PIP_PREVIOUS -> viewModel.changeEpisode(true)
                        PIP_SKIP -> viewModel.seekBy(10)
                    }
                    updatePictureInPictureParamsIfAvailable()
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(pipReceiver, IntentFilter(PIP_INTENTS_FILTER), RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(pipReceiver, IntentFilter(PIP_INTENTS_FILTER))
            }
        }

        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
    }

    private fun setupPlayerOrientation() {
        if (player.isExiting) return
        requestedOrientation = when (playerPreferences.defaultPlayerOrientationType().get()) {
            PlayerOrientation.Free -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
            PlayerOrientation.Video -> if ((player.getVideoOutAspect() ?: 0.0) > 1.0) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }

            PlayerOrientation.Portrait -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            PlayerOrientation.ReversePortrait -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            PlayerOrientation.SensorPortrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            PlayerOrientation.Landscape -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            PlayerOrientation.ReverseLandscape -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            PlayerOrientation.SensorLandscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private val controllerPreferences: ControllerPreferences by injectLazy()

    private val subtitleLookup by lazy { SubtitleLookup(viewModel) }

    internal val cursor by lazy {
        val target = SubtitleCursorTarget(player, viewModel, subtitleLookup)
        LookupCursor(
            preferences = controllerPreferences,
            scope = lifecycleScope,
            wordFinder = ::wordFinder,
            charsPerHour = { 0 },
            target = { target },
        )
    }

    private fun wordFinder(): WordFinder {
        val source = viewModel.currentSource.value
        val profile = Injekt.get<DictionaryPreferences>().profileResolver.resolve(
            animeId = viewModel.currentAnime.value?.id ?: 0L,
            sourceId = source?.id ?: 0L,
            sourceLang = source?.lang.orEmpty(),
        )
        return wordFinder(profile)
    }

    @Composable
    private fun SubtitleCursor() {
        val anime by viewModel.currentAnime.collectAsState()
        LaunchedEffect(anime) {
            // Opens the dictionaries, so that the first word does not have to wait for them.
            if (controllerPreferences.enabled().get()) withContext(Dispatchers.IO) { wordFinder().matchLength("a", 1) }
        }
        val paused by viewModel.paused.collectAsState()
        val subtitlesVisible by viewModel.subtitlesVisible.collectAsState()
        val sheet by viewModel.sheetShown.collectAsState()
        val panel by viewModel.panelShown.collectAsState()
        val dialog by viewModel.dialogShown.collectAsState()
        // It needs subtitles that stay where they are.
        val usable = paused && subtitlesVisible &&
            sheet == Sheets.None && panel == Panels.None && dialog == Dialogs.None
        LaunchedEffect(usable) {
            if (!usable) cursor.hide()
        }
        LookupCursorOverlay(cursor, controllerPreferences, reading = false)
    }

    /** Whether the buttons are for something in front of the video. */
    private val menuShown
        get() = viewModel.sheetShown.value != Sheets.None ||
            viewModel.panelShown.value != Panels.None ||
            viewModel.dialogShown.value != Dialogs.None ||
            viewModel.ocrScreenshot.value != null

    internal val controller by lazy {
        ControllerInput(
            preferences = controllerPreferences,
            host = Host.PLAYER,
            situation = {
                when {
                    subtitleLookup.request != null ->
                        subtitleLookup.popupControls?.situation ?: Situation.DICTIONARY_POPUP
                    menuShown -> Situation.APP.takeUnless { isTyping }
                    cursor.active -> Situation.PLAYER_LOOKUP_CURSOR
                    else -> Situation.READER_PLAYER
                }
            },
            perform = ::performControllerAction,
        )
    }

    private fun performControllerAction(action: ControllerAction, direction: Direction?): Boolean {
        val popupVisible = subtitleLookup.request != null
        if (popupVisible && subtitleLookup.popupControls.performOrIgnore(action, direction)) {
            if (subtitleLookup.request == null) cursor.cancelLookup()
            return true
        }
        if (!menuShown && cursor.perform(action, direction)) return true
        when (action) {
            ControllerAction.PLAYER_PLAY_PAUSE, ControllerAction.PLAYER_CLOSE_AND_RESUME -> {
                if (popupVisible) subtitleLookup.dismiss()
                if (popupVisible || cursor.active) viewModel.unpause() else viewModel.pauseUnpause()
            }
            ControllerAction.PLAYER_CURSOR_SHOW -> {
                if (!cursor.perform(ControllerAction.CURSOR_SHOW, null)) return false
                viewModel.pause()
                // They cover the subtitles.
                viewModel.hideControls()
            }
            ControllerAction.SUBTITLE_PREV -> viewModel.seekToAdjacentSubtitle(forward = false)
            ControllerAction.SUBTITLE_NEXT -> viewModel.seekToAdjacentSubtitle(forward = true)
            ControllerAction.SUBTITLE_REPLAY -> viewModel.replayCurrentSubtitle()
            ControllerAction.SEEK_BACKWARD -> viewModel.leftSeek()
            ControllerAction.SEEK_FORWARD -> viewModel.rightSeek()
            else -> return performNavigation(action)
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        controller.dispatch(event) || super.dispatchKeyEvent(event)

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                viewModel.changeVolumeBy(1)
                viewModel.displayVolumeSlider()
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                viewModel.changeVolumeBy(-1)
                viewModel.displayVolumeSlider()
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> viewModel.handleLeftDoubleTap()
            KeyEvent.KEYCODE_DPAD_LEFT -> viewModel.handleRightDoubleTap()
            KeyEvent.KEYCODE_SPACE -> viewModel.pauseUnpause()
            KeyEvent.KEYCODE_MEDIA_STOP -> finishAndRemoveTask()

            KeyEvent.KEYCODE_MEDIA_REWIND -> viewModel.handleLeftDoubleTap()
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> viewModel.handleRightDoubleTap()

            // other keys should be bound by the user in input.conf ig
            else -> {
                event?.let { player.onKey(it) }
                super.onKeyDown(keyCode, event)
            }
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (player.onKey(event!!)) return true
        return super.onKeyUp(keyCode, event)
    }

    private fun setupMediaSession() {
        val previousAction = gesturePreferences.mediaPreviousGesture().get()
        val playAction = gesturePreferences.mediaPlayPauseGesture().get()
        val nextAction = gesturePreferences.mediaNextGesture().get()

        mediaSession = MediaSession(this, "PlayerActivity").apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() {
                        when (playAction) {
                            SingleActionGesture.None -> {}
                            SingleActionGesture.Seek -> {}
                            SingleActionGesture.PlayPause -> {
                                super.onPlay()
                                viewModel.unpause()
                                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            }
                            SingleActionGesture.Custom -> {
                                MPVLib.command(arrayOf("keypress", CustomKeyCodes.MediaPlay.keyCode))
                            }

                            SingleActionGesture.Switch -> {}
                        }
                    }

                    override fun onPause() {
                        // Cast -->
                        castManager.apply {
                            if (!isInPictureInPictureMode) {
                                unregisterSessionListener()
                            }

                            // Si está transmitiendo, mantener sesión activa
                            if (castState.value == CastManager.CastState.CONNECTED) {
                                maintainCastSessionBackground()
                            }
                        }
                        //
                        when (playAction) {
                            SingleActionGesture.None -> {}
                            SingleActionGesture.Seek -> {}
                            SingleActionGesture.PlayPause -> {
                                super.onPause()
                                viewModel.pause()
                                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            }
                            SingleActionGesture.Custom -> {
                                MPVLib.command(arrayOf("keypress", CustomKeyCodes.MediaPlay.keyCode))
                            }

                            SingleActionGesture.Switch -> {}
                        }
                    }

                    override fun onSkipToPrevious() {
                        when (previousAction) {
                            SingleActionGesture.None -> {}
                            SingleActionGesture.Seek -> {
                                viewModel.leftSeek()
                            }
                            SingleActionGesture.PlayPause -> {
                                viewModel.pauseUnpause()
                            }
                            SingleActionGesture.Custom -> {
                                MPVLib.command(arrayOf("keypress", CustomKeyCodes.MediaPrevious.keyCode))
                            }

                            SingleActionGesture.Switch -> viewModel.changeEpisode(true)
                        }
                    }

                    override fun onSkipToNext() {
                        when (nextAction) {
                            SingleActionGesture.None -> {}
                            SingleActionGesture.Seek -> {
                                viewModel.rightSeek()
                            }
                            SingleActionGesture.PlayPause -> {
                                viewModel.pauseUnpause()
                            }
                            SingleActionGesture.Custom -> {
                                MPVLib.command(arrayOf("keypress", CustomKeyCodes.MediaNext.keyCode))
                            }

                            SingleActionGesture.Switch -> viewModel.changeEpisode(false)
                        }
                    }

                    override fun onStop() {
                        super.onStop()
                        isActive = false
                        this@PlayerActivity.onStop()
                    }
                },
            )
            setPlaybackState(
                PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_PLAY or
                            PlaybackState.ACTION_PAUSE or
                            PlaybackState.ACTION_STOP or
                            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                            PlaybackState.ACTION_SKIP_TO_NEXT,
                    )
                    .build(),
            )
            isActive = true
        }

        val filter = IntentFilter().apply { addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY) }
        registerReceiver(noisyReceiver, filter)
        noisyReceiver.initialized = true
    }

    // ==== END MPVKT ====

    override fun onSaveInstanceState(outState: Bundle) {
        if (!isChangingConfigurations) {
            viewModel.onSaveInstanceStateNonConfigurationChange()
        }
        super.onSaveInstanceState(outState)
    }

    override fun finishAndRemoveTask() {
        player.isExiting = true
        viewModel.deletePendingEpisodes()
        MPVLib.command(arrayOf("stop"))
        super.finishAndRemoveTask()
    }

    /**
     * Switches to the episode based on [episodeId],
     * @param episodeId id of the episode to switch the player to
     * @param autoPlay whether the episode is switching due to auto play
     */
    internal fun changeEpisode(episodeId: Long?, autoPlay: Boolean = false) {
        viewModel.sheetShown.update { _ -> Sheets.None }
        viewModel.panelShown.update { _ -> Panels.None }
        viewModel.pause()
        viewModel.isLoading.update { _ -> true }
        viewModel.resetHosterState()

        lifecycleScope.launch {
            viewModel.updateIsLoadingEpisode(true)
            viewModel.updateIsLoadingHosters(true)
            viewModel.cancelHosterVideoLinksJob()

            val pipEpisodeToasts = playerPreferences.pipEpisodeToasts().get()
            val switchMethod = viewModel.loadEpisode(episodeId)

            viewModel.updateIsLoadingHosters(false)

            when (switchMethod) {
                null -> {
                    if (viewModel.currentAnime.value != null && !autoPlay) {
                        launchUI { toast(MR.strings.no_next_episode) }
                    }
                    viewModel.isLoading.update { _ -> false }
                }

                else -> {
                    if (switchMethod.hosterList != null) {
                        when {
                            switchMethod.hosterList.isEmpty() -> setInitialEpisodeError(
                                PlayerViewModel.ExceptionWithStringResource(
                                    "Hoster list is empty",
                                    MR.strings.no_hosters,
                                ),
                            )
                            else -> {
                                viewModel.loadHosters(
                                    source = switchMethod.source,
                                    hosterList = switchMethod.hosterList,
                                    hosterIndex = -1,
                                    videoIndex = -1,
                                )
                            }
                        }
                    } else {
                        logcat(LogPriority.ERROR) { "Error getting links" }
                    }

                    if (isInPictureInPictureMode && pipEpisodeToasts) {
                        launchUI { toast(switchMethod.episodeTitle) }
                    }
                }
            }
        }

        viewModel.updateHasPreviousEpisode(
            viewModel.getCurrentEpisodeIndex() != 0,
        )
        viewModel.updateHasNextEpisode(
            viewModel.getCurrentEpisodeIndex() != viewModel.currentPlaylist.value.size - 1,
        )
    }

    fun setVideo(video: Video?, position: Long? = null) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread { setVideo(video, position) }
            return
        }
        if (player.isExiting) return
        if (video == null) return

        setHttpOptions(video)

        if (viewModel.isLoadingEpisode.value) {
            viewModel.currentEpisode.value?.let { episode ->
                val preservePos = playerPreferences.preserveWatchingPosition().get()
                val resumePosition = position
                    ?: if (episode.seen && !preservePos) {
                        0L
                    } else {
                        episode.last_second_seen
                    }
                MPVLib.command(
                    arrayOf(
                        "set",
                        "start",
                        "${
                            resumePosition.safeResumePositionMillis(
                                totalMillis = episode.total_seconds,
                                seen = episode.seen,
                                resetWhenDurationUnknown = true,
                            ) / 1000F
                        }",
                    ),
                )
            }
        } else {
            player.timePos?.let {
                val currentPosition = it * 1000L
                val currentDuration = player.duration?.toLong()?.times(1000L) ?: 0L
                MPVLib.command(
                    arrayOf(
                        "set",
                        "start",
                        "${currentPosition.safeResumePositionMillis(currentDuration) / 1000F}",
                    ),
                )
            }
        }
        if (video.videoUrl.startsWith(TorrentServerUtils.hostUrl) ||
            video.videoUrl.startsWith("magnet") ||
            video.videoUrl.endsWith(".torrent")
        ) {
            launchIO {
                TorrentServerService.start()
                TorrentServerService.wait(10)
                torrentLinkHandler(video.videoUrl, video.quality, video.mpvArgs)
            }
        } else {
            // AY -->
            // extensions-lib 17: the source can serve the video itself over a local http server
            // and hands back placeholder urls, so swap in the real port before loading.
            // The previous server is dropped on every setVideo, so switching to a video that
            // does not use one does not leave it running, and each video gets a fresh handler.
            stopHttpServer()
            val videoToLoad = if (video.usesHttpServer()) {
                val source = viewModel.currentSource.value as? AnimeHttpSource
                val port = if (source == null) {
                    0
                } else {
                    startHttpServer(source)?.listeningPort ?: 0
                }
                if (port <= 0) {
                    logcat(LogPriority.ERROR) { "Failed to start http server for ${source?.id}" }
                    toast(AMR.strings.http_server_start_failure)
                    return
                }
                video.copyHttpServer(port).also { viewModel.updateCurrentVideoUrl(it) }
            } else {
                video
            }
            // <-- AY
            val playableUrl = try {
                parseVideoUrl(videoToLoad.videoUrl) ?: videoToLoad.videoUrl
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to resolve video URI: ${videoToLoad.videoUrl}" }
                toast(e.message ?: "Unable to open video")
                null
            }
            if (playableUrl.isNullOrBlank()) {
                toast("Unable to open video")
                return
            }
            if (videoToLoad.mpvArgs.isEmpty()) {
                loadPlayableUrl(playableUrl)
            } else {
                loadFile(playableUrl, videoToLoad.mpvArgs)
            }
        }

    }

    /**
     * Starts the [HttpServer] an [AnimeHttpSource] provided for this video, if any.
     *
     * @since extensions-lib 17
     */
    private fun startHttpServer(source: AnimeHttpSource): HttpServer? {
        return try {
            val server = source.createHttpServer() ?: return null
            server.start()
            httpServer = server
            server
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to start http server" }
            null
        }
    }

    private fun stopHttpServer() {
        try {
            httpServer?.stop()
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Failed to stop http server" }
        }
        httpServer = null
    }

    /**
     * Issues a `loadfile` for [url], appending the per-file options that have to apply no matter
     * which branch started the load. Keeping this in one place is what stops the torrent path from
     * inheriting the previous file's `sid`/`aid`.
     * Ported from Anikku (komikku-app/anikku); routed through the surface gate so behavior is
     * identical to [loadPlayableUrl] when [mpvArgs] is empty.
     */
    private fun loadFile(url: String, mpvArgs: List<Pair<String, String>> = emptyList()) {
        if (mpvArgs.isEmpty()) {
            // Legacy path: plain loadfile with mpv auto-selecting tracks, exactly as before.
            loadPlayableUrl(url)
            return
        }
        // We handle selecting these in the viewmodel
        val forcedOptions = listOf(
            Pair("sid", "no"),
            Pair("aid", "no"),
        )

        player.loadFileWhenSurfaceReady(url, formatMpvOptions(mpvArgs + forcedOptions))
    }

    /**
     * Formats [options] for the `options` argument of `loadfile`.
     *
     * mpv parses that argument as its own `key=value` list and never hands it to a shell, so the
     * FFmpeg sanitizers must not be reused here: they reject values mpv accepts (`$`, `(`, `\`, or
     * anything starting with `-`) and they *throw*, which would tear down the event collector that
     * calls [setVideo] -- or crash the app outright from [torrentLinkHandler]'s coroutine.
     *
     * Any value the list syntax itself would otherwise eat -- one holding a `,`, a quote, or
     * whitespace -- is emitted with mpv's `%<bytes>%<value>` escaping. Quoting cannot do the job:
     * mpv's quoted form ends at the first `"` and has no escape for a literal one, so a value
     * containing a quote used to produce an unparsable list and lose every option in it. Option
     * names are validated rather than escaped, since a name mpv could not accept is a mistake in
     * the extension either way.
     */
    private fun formatMpvOptions(options: List<Pair<String, String>>): String {
        val (valid, invalid) = options.partition { (option, _) -> MPV_OPTION_NAME_REGEX.matches(option) }

        invalid.forEach { (option, _) ->
            logcat(LogPriority.WARN) { "Ignoring mpv option with unusable name: $option" }
        }

        return valid.joinToString(",") { (option, value) ->
            if (MPV_PLAIN_OPTION_VALUE_REGEX.matches(value)) {
                "$option=$value"
            } else {
                "$option=%${value.toByteArray().size}%$value"
            }
        }
    }

    private fun torrentLinkHandler(
        videoUrl: String,
        quality: String,
        mpvArgs: List<Pair<String, String>> = emptyList(),
    ) {
        var index = 0

        // check if link is from localSource
        if (videoUrl.startsWith("content://")) {
            val videoInputStream = applicationContext.contentResolver.openInputStream(Uri.parse(videoUrl))
            val torrent = TorrentServerApi.uploadTorrent(videoInputStream!!, quality, "", "", false)
            val torrentUrl = TorrentServerUtils.getTorrentPlayLink(torrent, 0)
            loadFile(torrentUrl, mpvArgs)
            return
        }

        // check if link is from magnet, in that check if index is present
        if (videoUrl.startsWith("magnet")) {
            if (videoUrl.contains("index=")) {
                index = try {
                    videoUrl.substringAfter("index=").toInt()
                } catch (e: NumberFormatException) {
                    0
                }
            }
        }

        val currentTorrent = TorrentServerApi.addTorrent(videoUrl, quality, "", "", false)
        val videoTorrentUrl = TorrentServerUtils.getTorrentPlayLink(currentTorrent, index)
        loadFile(videoTorrentUrl, mpvArgs)
    }

    /**
     * Called from the presenter if the initial load couldn't load the videos of the episode. In
     * this case the activity is closed and a toast is shown to the user.
     */
    private fun setInitialEpisodeError(error: Throwable) {
        if (error is PlayerViewModel.ExceptionWithStringResource) {
            toast(error.stringResource)
        } else {
            toast(error.message)
        }
        logcat(LogPriority.ERROR, error)
        finish()
    }

    private fun parseVideoUrl(videoUrl: String?): String? {
        return Uri.parse(videoUrl).resolveUri(this)
            ?: videoUrl
    }

    private fun setHttpOptions(video: Video) {
        val headersSource = video.headers ?: run {
            if (viewModel.isEpisodeOnline() != true) return
            val source = viewModel.currentSource.value as? AnimeHttpSource ?: return
            source.headers
        }

        val headers = headersSource
            .toMultimap()
            .mapValues { it.value.firstOrNull() ?: "" }
            .toMutableMap()

        val httpHeaderString = headers.map {
            it.key + ": " + it.value.replace(",", "\\,")
        }.joinToString(",")

        MPVLib.setOptionString("http-header-fields", httpHeaderString)

        // need to fix the cache
        // MPVLib.setOptionString("cache-on-disk", "yes")
        // val cacheDir = File(applicationContext.filesDir, "media").path
        // MPVLib.setOptionString("cache-dir", cacheDir)
    }

    /**
     * Called from the presenter when a screenshot is ready to be shared. It shows Android's
     * default sharing tool.
     */
    private fun onShareImageResult(uri: Uri, seconds: String) {
        val anime = viewModel.currentAnime.value ?: return
        val episode = viewModel.currentEpisode.value ?: return

        val intent = uri.toShareIntent(
            context = applicationContext,
            message = stringResource(MR.strings.share_screenshot_info, anime.title, episode.name, seconds),
        )
        startActivity(Intent.createChooser(intent, stringResource(MR.strings.action_share)))
    }

    /**
     * Called from the presenter when a screenshot is saved or fails. It shows a message
     * or logs the event depending on the [result].
     */
    private fun onSaveImageResult(result: PlayerViewModel.SaveImageResult) {
        when (result) {
            is PlayerViewModel.SaveImageResult.Success -> {
                toast(MR.strings.picture_saved)
            }
            is PlayerViewModel.SaveImageResult.Error -> {
                logcat(LogPriority.ERROR, result.error)
            }
        }
    }

    /**
     * Called from the presenter when a screenshot is set as cover or fails.
     * It shows a different message depending on the [result].
     */
    private fun onSetAsCoverResult(result: SetAsCover) {
        toast(
            when (result) {
                SetAsCover.Success -> MR.strings.cover_updated
                SetAsCover.AddToLibraryFirst -> MR.strings.notification_first_add_to_library
                SetAsCover.Error -> MR.strings.notification_cover_update_failed
            },
        )
    }

    // KMK -->
    /**
     * Updates the Discord Rich Presence (RPC) status based on the current player activity.
     *
     * @param exitingPlayer A boolean flag indicating whether the user is exiting the player.
     * If true, the Discord RPC status is set to the last used screen.
     * If false, the Discord RPC status is set to the current player activity, displaying details such as the anime title and episode number.
     */
    private fun updateDiscordRPC(exitingPlayer: Boolean) {
        if (!connectionsPreferences.enableDiscordRPC().get()) return

        DiscordRPCService.discordScope.launchIO {
            try {
                if (!exitingPlayer) {
                    val timePos = viewModel.pos.value
                    val duration = viewModel.duration.value.toInt().takeIf { it > 0 } ?: 1440

                    val currentPosition = timePos.toLong() * 1000
                    val startTimestamp = Calendar.getInstance().apply {
                        timeInMillis = System.currentTimeMillis() - currentPosition
                    }
                    val endTimestamp = Calendar.getInstance().apply {
                        timeInMillis = startTimestamp.timeInMillis
                        add(Calendar.SECOND, duration)
                    }

                    val anime = viewModel.currentAnime.value ?: return@launchIO
                    val episode = viewModel.currentEpisode.value ?: return@launchIO

                    DiscordRPCService.setPlayerActivity(
                        context = this@PlayerActivity,
                        PlayerData(
                            incognitoMode = viewModel.incognitoMode,
                            animeId = anime.id,
                            animeTitle = anime.ogTitle,
                            thumbnailUrl = anime.thumbnailUrl.takeIf { UrlUtils.isOnlineUrl(it) } ?: anime.ogThumbnailUrl,
                            episodeNumber = if (connectionsPreferences.useChapterTitles().get()) {
                                episode.name
                            } else {
                                episode.episode_number.toString()
                            },
                            startTimestamp = startTimestamp.timeInMillis,
                            endTimestamp = endTimestamp.timeInMillis,
                        ),
                    )
                } else {
                    with(DiscordRPCService) {
                        setScreen(this@PlayerActivity)
                    }
                }
            } catch (e: Exception) {
                logcat(LogPriority.ERROR) { "Error updating Discord RPC: ${e.message}" }
            }
        }
    }
    // KMK <--

    private fun fileLoaded() {
        if (player.isExiting) return

        // KMK -->
        updateDiscordRPC(exitingPlayer = false)
        // <-- KMK

        setMpvMediaTitle()
        setupPlayerOrientation()
        setupChapters()
        setupTracks()
        viewModel.autoLoadJimakuSubtitlesOnVideoOpen()

        // aniSkip stuff
        viewModel.waitingSkipIntro = playerPreferences.waitingTimeIntroSkip().get()
        runBlocking {
            if (
                viewModel.introSkipEnabled &&
                playerPreferences.aniSkipEnabled().get() &&
                !(playerPreferences.disableAniSkipOnChapters().get() && viewModel.chapters.value.isNotEmpty())
            ) {
                viewModel.aniSkipResponse(player.duration)?.let {
                    viewModel.updateChapters(
                        ChapterUtils.mergeChapters(
                            currentChapters = viewModel.chapters.value,
                            stamps = it,
                            duration = player.duration,
                        ),
                    )
                    viewModel.setChapter(viewModel.pos.value)
                }
            }
        }
    }

    private fun setupTracks() {
        if (player.isExiting) return
        viewModel.isLoadingTracks.update { _ -> true }

        val audioTracks = viewModel.currentVideo.value?.audioTracks?.takeIf { it.isNotEmpty() }
        val subtitleTracks = viewModel.currentVideo.value?.subtitleTracks?.takeIf { it.isNotEmpty() }
        val restoredSubtitleCount = viewModel.restoreAddedSubtitlesForCurrentEpisode()
        val restoredAudioCount = viewModel.restoreAddedAudioForCurrentEpisode()

        // If no external audio or subtitle tracks are present, loadTracks() won't be
        // called and we need to call onFinishLoadingTracks() manually
        if (audioTracks == null && subtitleTracks == null && restoredSubtitleCount == 0 && restoredAudioCount == 0) {
            viewModel.onFinishLoadingTracks()
            return
        }

        audioTracks?.forEach { audio ->
            executeMPVCommand(arrayOf("audio-add", audio.url, "auto", audio.lang))
        }
        subtitleTracks?.forEach { sub ->
            executeMPVCommand(arrayOf("sub-add", sub.url, "auto", sub.lang))
        }

        viewModel.isLoadingTracks.update { _ -> false }
    }

    private fun setupChapters() {
        if (player.isExiting) return

        val timestamps = viewModel.currentVideo.value?.timestamps?.takeIf { it.isNotEmpty() }
            ?.map { timestamp ->
                if (timestamp.name.isEmpty() && timestamp.type != ChapterType.Other) {
                    timestamp.copy(
                        name = timestamp.type.getStringRes()?.let(::stringResource) ?: "",
                    )
                } else {
                    timestamp
                }
            }
            ?: return

        viewModel.updateChapters(
            ChapterUtils.mergeChapters(
                currentChapters = viewModel.chapters.value,
                stamps = timestamps,
                duration = player.duration,
            ),
        )
        viewModel.setChapter(viewModel.pos.value)
    }

    private fun setMpvMediaTitle() {
        if (player.isExiting) return
        val anime = viewModel.currentAnime.value ?: return
        val episode = viewModel.currentEpisode.value ?: return

        // Write to mpv table
        MPVLib.setPropertyString("user-data/current-anime/episode-title", episode.name)

        val epNumber = episode.episode_number.let { number ->
            if (ceil(number) == floor(number)) number.toInt() else number
        }.toString().padStart(2, '0')

        val title = stringResource(
            MR.strings.mpv_media_title,
            anime.title,
            epNumber,
            episode.name,
        )

        MPVLib.setPropertyString("force-media-title", title)
    }

    private fun endFile(eofReached: Boolean) {
        if (eofReached && playerPreferences.autoplayEnabled().get()) {
            viewModel.changeEpisode(previous = false, autoPlay = true)
        }
    }

}
