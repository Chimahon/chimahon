package desktop.player

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.vivvvek.seeker.Segment
import eu.kanade.tachiyomi.data.database.models.Episode as DbEpisode
import eu.kanade.tachiyomi.ui.player.CastManager
import eu.kanade.tachiyomi.ui.player.Decoder
import eu.kanade.tachiyomi.ui.player.Dialogs
import eu.kanade.tachiyomi.ui.player.Panels
import eu.kanade.tachiyomi.ui.player.PlayerViewModel.JimakuState
import eu.kanade.tachiyomi.ui.player.PlayerViewModel.SubtitleCue
import eu.kanade.tachiyomi.ui.player.PlayerViewModel.VideoTrack
import eu.kanade.tachiyomi.ui.player.Sheets
import eu.kanade.tachiyomi.ui.player.controls.BottomLeftPlayerControls
import eu.kanade.tachiyomi.ui.player.controls.BottomRightPlayerControls
import eu.kanade.tachiyomi.ui.player.controls.LocalPlayerButtonsClickEvent
import eu.kanade.tachiyomi.ui.player.controls.PlayerDialogs
import eu.kanade.tachiyomi.ui.player.controls.PlayerPanels
import eu.kanade.tachiyomi.ui.player.controls.PlayerSheets
import eu.kanade.tachiyomi.ui.player.controls.SubtitleLookupRequest
import eu.kanade.tachiyomi.ui.player.controls.TopLeftPlayerControls
import eu.kanade.tachiyomi.ui.player.controls.TopRightPlayerControls
import eu.kanade.tachiyomi.ui.player.controls.components.ControlsButton
import eu.kanade.tachiyomi.ui.player.controls.components.SeekbarWithTimers
import eu.kanade.tachiyomi.ui.player.controls.components.TextPlayerUpdate
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import eu.kanade.tachiyomi.ui.player.sync.SubtitleSyncMode
import eu.kanade.tachiyomi.ui.player.utils.SubtitleListEmptyReason
import eu.kanade.tachiyomi.ui.player.utils.SubtitleListTiming
import eu.kanade.tachiyomi.ui.player.utils.SubtitleListTrack
import eu.kanade.tachiyomi.ui.player.utils.JimakuEntry
import eu.kanade.tachiyomi.ui.player.utils.JimakuFile
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import tachiyomi.domain.custombuttons.model.CustomButton
import java.io.InputStream
import java.time.format.DateTimeFormatter

/**
 * Full-feature integrated Android player HUD, sheets, panels, and dialogs
 * rendered inside [PlayerOverlayWindow] above the GPU `MpvHostCanvas`.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DesktopPlayerOverlayContent(
    // Playback metadata
    animeId: Long?,
    episodeId: Long?,
    animeDisplayMode: Long?,
    displayTitle: String,
    displaySubtitle: String,
    loadingMessage: String?,
    errorMessage: String?,
    mpvInitialized: Boolean,
    isPaused: Boolean,
    timePos: Double,
    duration: Double,
    readAheadPos: Double,
    volume: Int,
    isMuted: Boolean,
    speed: Float,
    isFullscreen: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    // HUD state
    controlsShown: Boolean,
    controlsLocked: Boolean,
    autoPlayEnabled: Boolean,
    invertDuration: Boolean,
    playerUpdateText: String?,
    sheetShown: Sheets,
    panelShown: Panels,
    dialogShown: Dialogs,
    hasLookupPopup: Boolean,
    hasVideoOcrOverlay: Boolean = false,
    // Tracks, hosters, chapters, episodes
    subtitles: ImmutableList<VideoTrack>,
    selectedSubtitles: ImmutableList<Int>,
    audioTracks: ImmutableList<VideoTrack>,
    selectedAudio: Int,
    jimakuState: JimakuState,
    jimakuTitle: String,
    currentJimakuTitle: String,
    isLoadingHosters: Boolean,
    hosterState: List<HosterState>,
    expandedHosters: List<Boolean>,
    selectedVideoIndex: Pair<Int, Int>,
    displayHosters: Pair<Boolean, Boolean>,
    currentChapter: Segment?,
    chapters: ImmutableList<Segment>,
    decoder: Decoder,
    sleepTimerRemaining: Int,
    customButtons: ImmutableList<CustomButton>,
    primaryCustomButton: CustomButton?,
    primaryCustomButtonTitle: String = primaryCustomButton?.name.orEmpty(),
    skipIntroButton: String? = null,
    showScreenshotSubtitles: Boolean,
    cachePath: String,
    // Subtitle side list
    subtitleCues: ImmutableList<SubtitleCue>,
    activeSubtitleCueIndices: ImmutableSet<Int>,
    activeSubtitleCueIndex: Int?,
    nearestSubtitleCueIndex: Int?,
    subtitleListTrack: SubtitleListTrack,
    hasSecondarySubtitle: Boolean,
    subtitleListEmptyReason: SubtitleListEmptyReason,
    subtitleListTiming: SubtitleListTiming,
    // Episode dialog
    episodeList: List<DbEpisode>,
    currentEpisodeIndex: Int,
    dateRelativeTime: Boolean,
    dateFormat: DateTimeFormatter,
    // Callbacks
    onPokeControls: () -> Unit,
    onToggleControls: () -> Unit,
    onToggleLock: () -> Unit,
    onBack: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onTogglePause: () -> Unit,
    onSeekTo: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    onSeekBy: (Double) -> Unit,
    onPrevEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onAdjustVolume: (Int) -> Unit,
    onSetVolume: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onToggleAutoPlay: (Boolean) -> Unit,
    onToggleInvertDuration: () -> Unit,
    onCycleRotate: () -> Unit,
    onCycleAspect: () -> Unit,
    onSpeedChange: (Float) -> Unit,
    onTapVideo: (Float, Float, Int, Int) -> Boolean,
    onLookupCurrentSubtitle: () -> Unit,
    onVideoOcrClick: () -> Unit = {},
    onPressSkipIntroButton: () -> Unit = {},
    onOpenSheet: (Sheets) -> Unit,
    onOpenPanel: (Panels) -> Unit,
    onOpenDialog: (Dialogs) -> Unit,
    onDismissSheet: () -> Unit,
    onDismissPanel: () -> Unit,
    onDismissDialog: () -> Unit,
    onAddSubtitle: (Uri) -> Unit,
    onSelectSubtitle: (Int) -> Unit,
    onSearchJimaku: () -> Unit,
    onSaveJimakuApiKeyAndSearch: (String) -> Unit,
    onSelectJimakuEntry: (JimakuEntry) -> Unit,
    onSelectJimakuFile: (JimakuFile) -> Unit,
    onDismissJimaku: () -> Unit,
    onUpdateJimakuTitle: (String) -> Unit,
    onAddAudio: (Uri) -> Unit,
    onSelectAudio: (Int) -> Unit,
    onClickHoster: (Int) -> Unit,
    onClickVideo: (Int, Int) -> Unit,
    onSeekToChapter: (Int) -> Unit,
    onUpdateDecoder: (Decoder) -> Unit,
    onStartSleepTimer: (Int) -> Unit,
    onToggleShowScreenshotSubtitles: (Boolean) -> Unit,
    onSetAsCover: (() -> InputStream) -> Unit,
    onShareScreenshot: (() -> InputStream) -> Unit,
    onSaveScreenshot: (() -> InputStream) -> Unit,
    takeScreenshot: (String, Boolean) -> InputStream?,
    onSelectSubtitleListTrack: (SubtitleListTrack) -> Unit,
    onSelectSubtitleCue: (Int) -> Unit,
    onSyncSubtitleCue: (Int) -> Unit,
    subtitleSyncRunning: Boolean,
    hasSubtitleSyncReference: () -> Boolean,
    onAutoSyncSubtitle: (SubtitleSyncMode) -> Unit,
    onCancelSubtitleSync: () -> Unit,
    onLookupSubtitleCueWord: (SubtitleLookupRequest) -> Unit,
    onSubtitleRegexFiltersChanged: () -> Unit,
    onBookmarkEpisode: (Long?, Boolean) -> Unit,
    onSelectEpisode: (Long?) -> Unit,
    lookupPopupContent: @Composable () -> Unit,
    videoOcrOverlayContent: @Composable () -> Unit = {},
) {
    var overlaySize by remember { mutableStateOf(IntSize.Zero) }
    val anyModalOpen = sheetShown != Sheets.None ||
        panelShown != Panels.None ||
        dialogShown != Dialogs.None ||
        hasLookupPopup ||
        hasVideoOcrOverlay

    CompositionLocalProvider(
        LocalContentColor provides Color.White,
        LocalPlayerButtonsClickEvent provides onPokeControls,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { overlaySize = it }
                .onPointerEvent(PointerEventType.Move) {
                    if (!anyModalOpen) onPokeControls()
                }
                .onPointerEvent(PointerEventType.Scroll) { event ->
                    if (!anyModalOpen && !controlsLocked) {
                        val deltaY = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                        if (deltaY != 0f) {
                            onAdjustVolume(if (deltaY < 0f) 5 else -5)
                        }
                    }
                },
        ) {
            // Video tap/double-tap surface (sits behind HUD buttons, sheets, panels, and lookup).
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(controlsLocked, anyModalOpen, overlaySize) {
                        detectTapGestures(
                            onTap = { offset ->
                                if (anyModalOpen) return@detectTapGestures
                                if (controlsLocked) {
                                    onToggleControls()
                                    return@detectTapGestures
                                }
                                val handledSubtitleTap = onTapVideo(
                                    offset.x,
                                    offset.y,
                                    overlaySize.width,
                                    overlaySize.height,
                                )
                                if (!handledSubtitleTap) {
                                    onToggleControls()
                                }
                            },
                            onDoubleTap = {
                                if (!anyModalOpen && !controlsLocked) {
                                    onToggleFullscreen()
                                }
                            },
                        )
                    },
            )

            // Floating auto-hiding HUD (Android style).
            AnimatedVisibility(
                visible = controlsShown && !controlsLocked && sheetShown == Sheets.None && panelShown == Panels.None,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(Modifier.fillMaxSize()) {
                    // Top gradient scrim + controls.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent),
                                ),
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TopLeftPlayerControls(
                                animeTitle = displayTitle,
                                mediaTitle = displaySubtitle,
                                onTitleClick = {
                                    if (episodeList.isNotEmpty()) onOpenDialog(Dialogs.EpisodeList)
                                },
                                onBackClick = onBack,
                                modifier = Modifier.weight(1f),
                            )
                            TopRightPlayerControls(
                                autoPlayEnabled = autoPlayEnabled,
                                onToggleAutoPlay = onToggleAutoPlay,
                                onSubtitlesClick = { onOpenSheet(Sheets.SubtitleTracks) },
                                onSubtitlesLongClick = { onOpenPanel(Panels.SubtitleSettings) },
                                onAudioClick = { onOpenSheet(Sheets.AudioTracks) },
                                onAudioLongClick = { onOpenPanel(Panels.AudioDelay) },
                                onQualityClick = { onOpenSheet(Sheets.QualityTracks) },
                                isEpisodeOnline = hosterState.isNotEmpty(),
                                onMoreClick = { onOpenSheet(Sheets.More) },
                                onMoreLongClick = { onOpenPanel(Panels.VideoFilters) },
                                castState = CastManager.CastState.DISCONNECTED,
                                onCastClick = {},
                                isCastEnabled = { false },
                            )
                            ControlsButton(
                                icon = Icons.Default.FormatListBulleted,
                                onClick = {
                                    onOpenPanel(
                                        if (panelShown == Panels.SubtitleSideList) {
                                            Panels.None
                                        } else {
                                            Panels.SubtitleSideList
                                        },
                                    )
                                },
                                horizontalSpacing = 4.dp,
                            )
                            ControlsButton(
                                icon = Icons.Default.Search,
                                onClick = onLookupCurrentSubtitle,
                                enabled = mpvInitialized && subtitles.isNotEmpty(),
                                horizontalSpacing = 4.dp,
                            )
                            ControlsButton(
                                icon = Icons.Default.CenterFocusWeak,
                                onClick = onVideoOcrClick,
                                enabled = mpvInitialized,
                                horizontalSpacing = 4.dp,
                            )
                            ControlsButton(
                                icon = Icons.Default.CameraAlt,
                                onClick = { onOpenSheet(Sheets.Screenshot) },
                                enabled = mpvInitialized,
                                horizontalSpacing = 4.dp,
                            )
                            ControlsButton(
                                icon = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                onClick = onToggleFullscreen,
                                horizontalSpacing = 4.dp,
                            )
                        }
                    }

                    // Center transport controls.
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        ControlsButton(
                            icon = Icons.Filled.SkipPrevious,
                            onClick = onPrevEpisode,
                            iconSize = 40.dp,
                            enabled = hasPrevious,
                        )
                        ControlsButton(
                            icon = Icons.Filled.Replay10,
                            onClick = { onSeekBy(-10.0) },
                            iconSize = 36.dp,
                            enabled = mpvInitialized,
                        )
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f))
                                .clickable(enabled = mpvInitialized, onClick = onTogglePause),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (loadingMessage != null && errorMessage == null) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(34.dp),
                                    strokeWidth = 3.dp,
                                    color = Color.White,
                                )
                            } else {
                                Icon(
                                    imageVector = if (isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                    contentDescription = if (isPaused) "Play" else "Pause",
                                    tint = Color.White,
                                    modifier = Modifier.size(40.dp),
                                )
                            }
                        }
                        ControlsButton(
                            icon = Icons.Filled.Forward10,
                            onClick = { onSeekBy(10.0) },
                            iconSize = 36.dp,
                            enabled = mpvInitialized,
                        )
                        ControlsButton(
                            icon = Icons.Filled.SkipNext,
                            onClick = onNextEpisode,
                            iconSize = 40.dp,
                            enabled = hasNext,
                        )
                    }

                    // Bottom gradient scrim + SeekbarWithTimers + BottomLeft/Right controls + Volume.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f)),
                                ),
                            )
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        SeekbarWithTimers(
                            position = timePos.toFloat().coerceAtLeast(0f),
                            duration = duration.toFloat().coerceAtLeast(1f),
                            readAheadValue = readAheadPos.toFloat().coerceAtLeast(0f),
                            onValueChange = onSeekTo,
                            onValueChangeFinished = onSeekFinished,
                            timersInverted = Pair(false, invertDuration),
                            positionTimerOnClick = {},
                            durationTimerOnCLick = onToggleInvertDuration,
                            chapters = chapters,
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BottomLeftPlayerControls(
                                playbackSpeed = speed,
                                currentChapter = currentChapter,
                                onLockControls = onToggleLock,
                                onCycleRotation = onCycleRotate,
                                onPlaybackSpeedChange = onSpeedChange,
                                onOpenSheet = onOpenSheet,
                                modifier = Modifier.weight(1f),
                            )
                            // Desktop volume mute + slider.
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(end = 8.dp),
                            ) {
                                IconButton(
                                    onClick = onToggleMute,
                                    enabled = mpvInitialized,
                                ) {
                                    Icon(
                                        imageVector = when {
                                            isMuted || volume == 0 -> Icons.AutoMirrored.Filled.VolumeOff
                                            volume < 35 -> Icons.AutoMirrored.Filled.VolumeMute
                                            volume < 75 -> Icons.AutoMirrored.Filled.VolumeDown
                                            else -> Icons.AutoMirrored.Filled.VolumeUp
                                        },
                                        contentDescription = "Mute",
                                        tint = Color.White,
                                    )
                                }
                                Slider(
                                    value = (if (isMuted) 0 else volume).toFloat().coerceIn(0f, 150f),
                                    onValueChange = { onSetVolume(it.toInt()) },
                                    valueRange = 0f..150f,
                                    modifier = Modifier.width(96.dp),
                                    colors = SliderDefaults.colors(
                                        thumbColor = MaterialTheme.colorScheme.primary,
                                        activeTrackColor = MaterialTheme.colorScheme.primary,
                                        inactiveTrackColor = Color.White.copy(alpha = 0.28f),
                                    ),
                                )
                            }
                            BottomRightPlayerControls(
                                customButton = primaryCustomButton,
                                customButtonTitle = primaryCustomButtonTitle,
                                skipIntroButton = skipIntroButton,
                                onPressSkipIntroButton = onPressSkipIntroButton,
                                isPipAvailable = false,
                                onAspectClick = onCycleAspect,
                                onPipClick = {},
                            )
                        }
                    }
                }
            }

            // Locked-controls unlock button.
            AnimatedVisibility(
                visible = controlsLocked && controlsShown,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(24.dp),
            ) {
                ControlsButton(
                    icon = Icons.Default.Lock,
                    onClick = onToggleLock,
                )
            }

            // Status / error banner (always visible while loading or on error).
            val statusLine = errorMessage ?: loadingMessage
            if (statusLine != null && !controlsShown) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Black.copy(alpha = 0.72f),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(top = 112.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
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
                            color = if (errorMessage != null) MaterialTheme.colorScheme.error else Color.White,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Floating HUD feedback pill (volume, speed, aspect ratio, rotation, etc.).
            AnimatedVisibility(
                visible = playerUpdateText != null,
                enter = fadeIn() + slideInVertically { -it / 2 },
                exit = fadeOut() + slideOutVertically { -it / 2 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 72.dp),
            ) {
                playerUpdateText?.let { TextPlayerUpdate(text = it) }
            }

            // Real Android PlayerSheets (Subtitles+Jimaku, Audio, Quality, Chapters, Speed, More, Screenshot).
            PlayerSheets(
                sheetShown = sheetShown,
                subtitles = subtitles,
                selectedSubtitles = selectedSubtitles,
                jimakuState = jimakuState,
                jimakuTitle = jimakuTitle,
                currentJimakuTitle = currentJimakuTitle,
                onAddSubtitle = onAddSubtitle,
                onSelectSubtitle = onSelectSubtitle,
                onSearchJimaku = onSearchJimaku,
                onSaveJimakuApiKeyAndSearch = onSaveJimakuApiKeyAndSearch,
                onSelectJimakuEntry = onSelectJimakuEntry,
                onSelectJimakuFile = onSelectJimakuFile,
                onDismissJimaku = onDismissJimaku,
                onUpdateJimakuTitle = onUpdateJimakuTitle,
                audioTracks = audioTracks,
                selectedAudio = selectedAudio,
                onAddAudio = onAddAudio,
                onSelectAudio = onSelectAudio,
                isLoadingHosters = isLoadingHosters,
                hosterState = hosterState,
                expandedState = expandedHosters,
                selectedVideoIndex = selectedVideoIndex,
                onClickHoster = onClickHoster,
                onClickVideo = onClickVideo,
                displayHosters = displayHosters,
                chapter = currentChapter,
                chapters = chapters,
                onSeekToChapter = onSeekToChapter,
                decoder = decoder,
                onUpdateDecoder = onUpdateDecoder,
                speed = speed,
                onSpeedChange = onSpeedChange,
                sleepTimerTimeRemaining = sleepTimerRemaining,
                onStartSleepTimer = onStartSleepTimer,
                buttons = customButtons,
                showSubtitles = showScreenshotSubtitles,
                onToggleShowSubtitles = onToggleShowScreenshotSubtitles,
                cachePath = cachePath,
                onSetAsCover = onSetAsCover,
                onShare = onShareScreenshot,
                onSave = onSaveScreenshot,
                takeScreenshot = takeScreenshot,
                onDismissScreenshot = onDismissSheet,
                onOpenPanel = { panel ->
                    onDismissSheet()
                    onOpenPanel(panel)
                },
                onDismissRequest = onDismissSheet,
                dismissSheet = false,
            )

            // Real Android PlayerPanels (SubtitleSideList, SubtitleSettings, SubtitleDelay, SubtitleRegex, AudioDelay, VideoFilters).
            PlayerPanels(
                panelShown = panelShown,
                subtitleCues = subtitleCues,
                activeSubtitleCueIndices = activeSubtitleCueIndices,
                activeSubtitleCueIndex = activeSubtitleCueIndex,
                nearestSubtitleCueIndex = nearestSubtitleCueIndex,
                subtitleListTrack = subtitleListTrack,
                hasSecondarySubtitle = hasSecondarySubtitle,
                subtitleListEmptyReason = subtitleListEmptyReason,
                subtitleListTiming = subtitleListTiming,
                animeId = animeId,
                episodeId = episodeId,
                onSelectSubtitleListTrack = onSelectSubtitleListTrack,
                onSelectSubtitleCue = onSelectSubtitleCue,
                onSyncSubtitleCue = onSyncSubtitleCue,
                subtitleSyncRunning = subtitleSyncRunning,
                hasSubtitleSyncReference = hasSubtitleSyncReference,
                onAutoSyncSubtitle = onAutoSyncSubtitle,
                onCancelSubtitleSync = onCancelSubtitleSync,
                onLookupSubtitleCueWord = onLookupSubtitleCueWord,
                onSubtitleRegexFiltersChanged = onSubtitleRegexFiltersChanged,
                onDismissRequest = onDismissPanel,
                modifier = Modifier.align(Alignment.CenterEnd),
            )

            // Real Android PlayerDialogs (EpisodeListDialog, IntegerPickerDialog).
            PlayerDialogs(
                dialogShown = dialogShown,
                episodeDisplayMode = animeDisplayMode,
                currentEpisodeIndex = currentEpisodeIndex,
                episodeList = episodeList,
                dateRelativeTime = dateRelativeTime,
                dateFormat = dateFormat,
                onBookmarkClicked = onBookmarkEpisode,
                onEpisodeClicked = onSelectEpisode,
                onDismissRequest = onDismissDialog,
            )

            // Dictionary lookup popup (tap subtitle, press L, click search, or tap word in SubtitleListPanel).
            lookupPopupContent()

            // Video frame OCR overlay (click OCR button or press O).
            videoOcrOverlayContent()
        }
    }
}
