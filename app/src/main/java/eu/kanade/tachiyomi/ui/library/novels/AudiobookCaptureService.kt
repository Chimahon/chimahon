package eu.kanade.tachiyomi.ui.library.novels

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import chimahon.anki.AnkiMediaRequest
import chimahon.anki.AnkiSentenceAudioFailure
import chimahon.anki.AnkiSentenceAudioPreparation
import chimahon.anki.AnkiSentenceAudioSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val CHANNEL = "novel-playback"
private const val RATE = 24000
private var recording by mutableStateOf<AudiobookBuffer?>(null)

internal fun currentAudiobookClip(): AnkiMediaRequest? {
    val session = recording ?: return null
    val clip = session.wav()
    return AnkiMediaRequest(sentenceAudioProvider = {
        withContext(Dispatchers.Default) {
            if (clip == null || recording !== session) {
                AnkiSentenceAudioPreparation.Unavailable(AnkiSentenceAudioFailure.SOURCE_UNAVAILABLE)
            } else {
                AnkiSentenceAudioPreparation.Ready(AnkiSentenceAudioSource.fromBytes(clip, "wav"))
            }
        }
    })
}

@Composable
internal fun AudiobookCaptureControl() {
    if (Build.VERSION.SDK_INT < 29) return
    val context = LocalContext.current
    val service = Intent(context, AudiobookCaptureService::class.java)
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val token = result.data
        if (result.resultCode == Activity.RESULT_OK && token != null) {
            context.startForegroundService(service.putExtra("consent", token))
        }
    }
    fun requestConsent() {
        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        consent.launch(manager.createScreenCaptureIntent())
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) requestConsent()
    }
    Text("Keep the last 10 seconds of permitted media playback for Anki {sentence-audio}. " +
        "Android asks for audio and screen capture access. No microphone or screen images are recorded.")
    TextButton(onClick = {
        when {
            recording != null -> context.stopService(service)
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ->
                requestConsent()
            else -> permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }) {
        Text(if (recording == null) "Start audiobook capture" else "Stop audiobook capture")
    }
}

@RequiresApi(29)
class AudiobookCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var reader: Thread? = null
    private var recorder: AudioRecord? = null
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() = stopSelf()
    }

    override fun onBind(intent: Intent?) = null

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        @Suppress("DEPRECATION")
        val token = intent?.getParcelableExtra<Intent>("consent")
        if (token == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY

        val notifications = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Audiobook capture", NotificationManager.IMPORTANCE_LOW),
        )
        val stop = PendingIntent.getService(this, 0, Intent(this, javaClass), PendingIntent.FLAG_IMMUTABLE)
        startForeground(
            48118,
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Capturing playback for Anki")
                .setContentText("Last 10 seconds of media audio")
                .setOngoing(true)
                .addAction(Notification.Action.Builder(null, "Stop", stop).build())
                .build(),
        )
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val grant = checkNotNull(manager.getMediaProjection(Activity.RESULT_OK, token))
            projection = grant
            grant.registerCallback(callback, Handler(Looper.getMainLooper()))
            val config = AudioPlaybackCaptureConfiguration.Builder(grant)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .excludeUid(android.os.Process.myUid())
                .build()
            val format = AudioFormat.Builder().setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
            val input = AudioRecord.Builder().setAudioPlaybackCaptureConfig(config)
                .setAudioFormat(format).setBufferSizeInBytes(RATE).build()
            recorder = input
            input.startRecording()
            check(input.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val buffer = AudiobookBuffer(RATE, 10)
            recording = buffer
            reader = Thread({
                val chunk = ByteArray(4096)
                try {
                    while (input.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        val count = input.read(chunk, 0, chunk.size)
                        if (count <= 0) break
                        buffer.append(chunk, count)
                    }
                } catch (_: IllegalStateException) {
                    // Android may revoke the projection while a blocking read is in progress.
                } finally {
                    stopSelf(startId)
                }
            }, "Novel playback capture").also { it.start() }
        } catch (_: RuntimeException) {
            Toast.makeText(this, "Android could not capture media playback", Toast.LENGTH_LONG).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        recording = null
        recorder?.let {
            runCatching { it.stop() }
            reader?.join(300)
            it.release()
        }
        projection?.unregisterCallback(callback)
        projection?.stop()
        super.onDestroy()
    }
}
