package chimahon.novel.audio

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** MediaPlayer and its callbacks share a looper. Controller callbacks run on the reader thread. */
internal class ListeningPlayer(
    private val seekComplete: (ListeningPlayer) -> Unit,
    private val complete: (ListeningPlayer) -> Unit,
    private val failed: (ListeningPlayer, String) -> Unit,
) {
    private val thread = HandlerThread("Novel audio").apply { start() }
    private val worker = Handler(thread.looper)
    private val dispatcher = worker.asCoroutineDispatcher()
    private val main = Handler(Looper.getMainLooper())
    private var media: MediaPlayer? = null
    private var playbackSpeed = 1f

    @Volatile
    private var closed = false

    @Volatile
    var position = 0
        private set
    var duration = 0
        private set

    suspend fun prepare(context: Context, uri: Uri, attributes: AudioAttributes) {
        withContext(dispatcher) {
            val mp = MediaPlayer()
            media = mp
            mp.setWakeMode(context, android.os.PowerManager.PARTIAL_WAKE_LOCK)
            mp.setAudioAttributes(attributes)
            context.openRecording(uri).use { source ->
                if (source.declaredLength < 0) {
                    mp.setDataSource(source.fileDescriptor)
                } else {
                    mp.setDataSource(source.fileDescriptor, source.startOffset, source.declaredLength)
                }
            }
            suspendCancellableCoroutine<Unit> { ready ->
                mp.setOnPreparedListener { ready.resume(Unit) }
                mp.setOnErrorListener { _, what, extra ->
                    if (ready.isActive) ready.resumeWithException(IllegalStateException("Audio error ($what/$extra)"))
                    true
                }
                mp.prepareAsync()
            }
            mp.setOnPreparedListener(null)
            duration = mp.duration
            mp.setOnSeekCompleteListener {
                position = it.currentPosition
                notifyReader { seekComplete(this@ListeningPlayer) }
            }
            mp.setOnCompletionListener {
                position = it.currentPosition
                notifyReader { complete(this@ListeningPlayer) }
            }
            mp.setOnErrorListener { _, what, extra ->
                notifyReader { failed(this@ListeningPlayer, "Audio error ($what/$extra)") }
                true
            }
        }
    }

    private fun notifyReader(action: () -> Unit) {
        main.post { if (!closed) action() }
    }

    private fun command(action: MediaPlayer.() -> Unit) {
        worker.post {
            if (!closed) {
                try {
                    media?.action()
                } catch (e: RuntimeException) {
                    notifyReader { failed(this, e.message ?: "Audio playback failed") }
                }
            }
        }
    }

    fun seek(start: Long) = command {
        if (currentPosition.toLong() == start) {
            notifyReader { seekComplete(this@ListeningPlayer) }
        } else {
            seekTo(start, MediaPlayer.SEEK_CLOSEST)
        }
    }

    fun start() = command { this.start() }

    fun pause() = command { if (isPlaying) this.pause() }

    fun setSpeed(speed: Float, onRejected: (Float) -> Unit) = command {
        try {
            playbackParams = playbackParams.setSpeed(speed)
            playbackSpeed = speed
        } catch (_: IllegalArgumentException) {
            val previous = playbackSpeed
            notifyReader { onRejected(previous) }
        } catch (_: IllegalStateException) {
            val previous = playbackSpeed
            notifyReader { onRejected(previous) }
        }
    }

    suspend fun readPosition(): Int = withContext(dispatcher) {
        media?.currentPosition?.also { position = it } ?: position
    }

    fun release() {
        closed = true
        worker.post {
            try {
                media?.release()
                media = null
            } finally {
                thread.quitSafely()
            }
        }
    }
}

internal suspend fun Context.openRecording(uri: Uri): AssetFileDescriptor = suspendCancellableCoroutine { cont ->
    val signal = CancellationSignal()
    cont.invokeOnCancellation { signal.cancel() }
    Dispatchers.IO.dispatch(cont.context) {
        try {
            val descriptor = checkNotNull(contentResolver.openAssetFileDescriptor(uri, "r", signal)) {
                "Could not open the recording"
            }
            cont.resume(descriptor) { _, opened, _ -> opened.close() }
        } catch (e: Exception) {
            if (cont.isActive) cont.resumeWithException(e)
        }
    }
}
