package chimahon.novel.audio

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import androidx.compose.runtime.snapshotFlow
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.notification.Notifications
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR

internal data class ListeningMediaInfo(val title: String, val cover: String?, val reader: PendingIntent)

/** System transport for the reader's existing player. Both receive commands on the main thread. */
class ListeningService : Service() {
    private val scope = MainScope()
    private lateinit var session: MediaSession
    private var controller: AudioController? = null
    private var artwork: Bitmap? = null
    private var observation: Job? = null
    private var coverLoad: Job? = null

    private val transport = object : MediaSession.Callback() {
        override fun onPlay() {
            val audio = active ?: return
            if (!audio.isPlaying) {
                // A paused session can receive a headset command with the screen off.
                // Regain foreground status before the player requests audio focus.
                render(audio, foreground = true)
                audio.togglePlay()
                render(audio)
            }
        }

        override fun onPause() {
            active?.takeIf { it.isPlaying }?.togglePlay()
        }

        override fun onSkipToPrevious() = skip(-1)
        override fun onSkipToNext() = skip(1)

        private fun skip(delta: Int) {
            val audio = active ?: return
            render(audio, foreground = true)
            audio.step(delta)
            render(audio)
        }

        override fun onStop() {
            active?.let {
                it.pause()
                close(this@ListeningService, it)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        session = MediaSession(this, "Novel listening").apply { setCallback(transport) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val audio = active
        if (audio == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (controller !== audio) {
            controller = audio
            val info = checkNotNull(audio.mediaInfo)
            artwork = null
            session.setSessionActivity(info.reader)
            setMetadata(info)
            session.isActive = true
            render(audio)
            observation?.cancel()
            observation = scope.launch {
                snapshotFlow { audio.isPlaying to audio.state.speed }.collect { if (active === audio) render(audio) }
            }
            coverLoad?.cancel()
            coverLoad = info.cover?.let { cover ->
                scope.launch {
                    val request = ImageRequest.Builder(this@ListeningService)
                        .data(cover).size(384).allowHardware(false).build()
                    val bitmap = imageLoader.execute(request).image?.toBitmap()
                    if (bitmap != null && active === audio) {
                        artwork = bitmap
                        setMetadata(info)
                        render(audio)
                    }
                }
            }
        }
        when (intent?.action) {
            PLAY -> transport.onPlay()
            PAUSE -> transport.onPause()
            PREVIOUS -> transport.onSkipToPrevious()
            NEXT -> transport.onSkipToNext()
            STOP -> transport.onStop()
        }
        return START_NOT_STICKY
    }

    private fun setMetadata(info: ListeningMediaInfo) {
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, info.title)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artwork)
                .build(),
        )
    }

    private fun render(audio: AudioController, foreground: Boolean = audio.isPlaying) {
        val info = audio.mediaInfo ?: return
        val playing = audio.isPlaying
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_STOP,
                )
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (playing) audio.state.speed else 0f,
                )
                .build(),
        )
        val notification = Notification.Builder(this, Notifications.CHANNEL_COMMON)
            .setSmallIcon(R.drawable.ic_book_24dp)
            .setContentTitle(info.title)
            .setContentIntent(info.reader)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setLargeIcon(artwork)
            .setOnlyAlertOnce(true)
            .setOngoing(playing)
            .setDeleteIntent(command(STOP))
            .addAction(action(R.drawable.ic_skip_previous_24dp, stringResource(MR.strings.listening_previous_line), PREVIOUS))
            .addAction(
                if (playing) action(R.drawable.ic_pause_24dp, stringResource(MR.strings.action_pause), PAUSE)
                else action(R.drawable.ic_play_arrow_24dp, stringResource(MR.strings.action_play), PLAY),
            )
            .addAction(action(R.drawable.ic_skip_next_24dp, stringResource(MR.strings.listening_next_line), NEXT))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
        if (foreground) {
            startForeground(Notifications.ID_NOVEL_PLAYBACK, notification)
        } else {
            stopForeground(STOP_FOREGROUND_DETACH)
            getSystemService(NotificationManager::class.java).notify(Notifications.ID_NOVEL_PLAYBACK, notification)
        }
    }

    private fun action(icon: Int, label: String, action: String) =
        Notification.Action.Builder(Icon.createWithResource(this, icon), label, command(action)).build()

    private fun command(action: String) = PendingIntent.getService(
        this, 0, Intent(this, ListeningService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
    )

    override fun onBind(intent: Intent?) = null

    override fun onDestroy() {
        scope.cancel()
        session.release()
        getSystemService(NotificationManager::class.java).cancel(Notifications.ID_NOVEL_PLAYBACK)
        if (controller === active) {
            active?.pause()
            active = null
        }
        super.onDestroy()
    }

    companion object {
        private const val PLAY = "play"
        private const val PAUSE = "pause"
        private const val PREVIOUS = "previous"
        private const val NEXT = "next"
        private const val STOP = "stop"
        private var active: AudioController? = null

        internal fun open(context: Context, audio: AudioController): Boolean {
            if (audio.mediaInfo == null || active === audio) return true
            try {
                context.startService(Intent(context, ListeningService::class.java))
            } catch (_: IllegalStateException) {
                // The reader may have gone into the background while locating the first cue.
                return false
            }
            active?.pause()
            active = audio
            return true
        }

        internal fun close(context: Context, audio: AudioController) {
            if (active !== audio) return
            active = null
            context.stopService(Intent(context, ListeningService::class.java))
        }
    }
}
