package chimahon.novel.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import chimahon.anki.LazyAnkiSentenceAudioProvider
import chimahon.novel.source.LocalNovelFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.library.service.AutomaticListening
import tachiyomi.domain.library.service.NovelLibraryPreferences
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Tracks the active subtitle from playback in continuous mode. In cue modes,
 * selecting a subtitle seeks to its start and pauses at its end.
 *
 * Must be created and used on the main thread ([scope] should be a main-thread scope,
 * e.g. the one from rememberCoroutineScope()).
 */
internal class AudioController(
    private val context: Context,
    private val bookKey: String,
    internal val isLocalBook: Boolean,
    private val scope: CoroutineScope,
) {
    var state by mutableStateOf(AudioState())
        private set
    var lines by mutableStateOf<List<SrtLine>>(emptyList())
        private set
    var readingLines by mutableStateOf<List<SrtLine>>(emptyList())
        private set
    var activeIndex by mutableIntStateOf(0)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var loading by mutableStateOf(true)
        private set
    var ready by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    val mode: PlayMode
        get() = runCatching { PlayMode.valueOf(state.mode) }.getOrDefault(PlayMode.ALL)

    val hasFiles: Boolean
        get() = state.audioUri != null && state.srtUri != null

    internal var mediaInfo: ListeningMediaInfo? = null
    private var player: ListeningPlayer? = null
    private var loadJob: Job? = null
    private var pollJob: Job? = null
    private var watchdogJob: Job? = null
    private var currentEndMs = 0L
    private var pendingStartMs: Long? = null
    private var seekingToMs: Long? = null
    private var resumeOnPlay = false
    private var appliedSpeed = 1f

    private val audioAttributes by lazy {
        AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .build()
    }
    private val audioManager by lazy { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var focusRequest: AudioFocusRequest? = null
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pauseNarration()
        }
    }

    var draft by mutableStateOf<AudioState?>(null)
        private set

    private val folderKey = bookKey.substringBefore("/volumes/")
    private val volumeHash = bookKey.substringAfter("/volumes/", "").ifEmpty { null }
    private val storeSession = AudioStore.open(bookKey)
    var restored by mutableStateOf(false)
        private set
    private val restoreJob: Job

    init {
        restoreJob = scope.launch(start = CoroutineStart.LAZY) {
            state = AudioStore.load(context, bookKey) {
                AudioState(speed = Injekt.get<NovelLibraryPreferences>().audioDefaultSpeed().get())
            }
            activeIndex = state.lineIndex.coerceAtLeast(0)
            restored = true
            loading = false
        }
    }

    private var discovered by mutableStateOf<AudioState?>(null)
    val filesAvailable: Boolean get() = ready || discovered != null

    // The HUD needs to know whether to offer playback. Decoding and book-text
    // matching wait until the reader actually turns audio on.
    suspend fun checkFiles() {
        restoreJob.join()
        if (ready || loading || draft != null || state.filesUnlinked) return
        val saved = state
        val selection = withContext(Dispatchers.IO) {
            val audio = canRead(saved.audioUri)
            val srt = canRead(saved.srtUri)
            if (audio && srt) return@withContext saved
            LocalNovelFiles.mutationLock.withLock {
                runCatching {
                    audioFolder(context, folderKey)?.run {
                        recoverLinkedAudio(context, null)
                        discover(saved, audio, srt, volumeHash = volumeHash)
                    }
                }.getOrNull()
            }
        }
        if (!ready && !loading && state == saved) {
            discovered = selection
            if (draft == saved && selection != null) draft = selection
        }
    }

    suspend fun shouldStartListening(setting: AutomaticListening): Boolean {
        if (setting == AutomaticListening.NEVER) return false
        restoreJob.join()
        if (setting == AutomaticListening.REMEMBER && !state.listening) return false
        checkFiles()
        return filesAvailable
    }

    fun rememberListening(enabled: Boolean) {
        if (state.listening == enabled) return
        state = state.copy(listening = enabled)
        persist()
    }

    internal var revealRequest by mutableIntStateOf(0)
        private set

    internal fun revealLine() {
        following = true
        revealRequest++
    }

    internal var following by mutableStateOf(false)
    private var playbackActive = false

    suspend fun prepare() {
        playbackActive = true
        restoreJob.join()
        if (!ready && !loading && draft == null) load(state.takeIf { hasFiles })
    }

    fun setAudio(uri: Uri, name: String?) {
        draft = (draft ?: state).copy(audioUri = uri.toString(), audioName = name)
    }

    fun setSrt(uri: Uri, name: String?) {
        draft = (draft ?: state).copy(srtUri = uri.toString(), srtName = name)
    }

    fun removeFile(subtitle: Boolean) {
        val files = draft ?: state
        draft = if (subtitle) {
            files.copy(srtUri = null, srtName = null, filesUnlinked = true)
        } else {
            files.copy(audioUri = null, audioName = null, filesUnlinked = true)
        }
    }

    fun changeFiles() {
        ListeningService.close(context, this)
        pause()
        draft = if (ready) state else discovered?.let(state::withFilesFrom) ?: state
        error = null
    }

    fun leavePlayback() {
        ListeningService.close(context, this)
        playbackActive = false
        following = false
        if (!ready) cancelChanges()
        pause()
    }

    fun cancelChanges() {
        loadJob?.cancel()
        draft = null
        error = null
        loading = false
    }

    internal var conflicts by mutableStateOf<List<AudioConflict>>(emptyList())
        private set

    internal fun dismissOverwrite() {
        conflicts = emptyList()
    }

    internal fun confirmOverwrite(replace: Set<AudioConflict>) {
        val decisions = conflicts.associateWith { it in replace }
        dismissOverwrite()
        load(draft ?: state, manual = true, decisions = decisions)
    }

    fun applyFiles() {
        val files = draft ?: state
        if (files.filesUnlinked && (files.audioUri == null || files.srtUri == null)) {
            listOfNotNull(files.audioUri, files.srtUri).forEach { keepAccess(Uri.parse(it)) }
            leavePlayback()
            releasePlayer()
            ready = false
            discovered = null
            lines = emptyList()
            readingLines = emptyList()
            activeIndex = 0
            state = files.copy(listening = false, positionMs = null)
            persist()
            cancelChanges()
        } else {
            load(files, manual = draft != null)
        }
    }

    private fun keepAccess(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }

    // ---------------------------------------------------------------- loading

    fun useFolder() = load(null)

    private data class Recovery(val rejected: Set<String>, val restoreLinkedFiles: Boolean)

    private fun load(
        selection: AudioState?,
        manual: Boolean = false,
        recovery: Recovery? = null,
        decisions: Map<AudioConflict, Boolean>? = null,
    ) {
        pause()
        loading = true
        error = null
        loadJob?.cancel()
        loadJob = scope.launch {
            val transaction = AudioCopy()
            var opening: String? = null
            LocalNovelFiles.mutationLock.lock()
            try {
                val candidate = withContext(Dispatchers.IO) {
                    val copy = manual && isLocalBook && Injekt.get<NovelLibraryPreferences>().copyAudioFiles().get()
                    val folder = audioFolder(context, folderKey)
                    folder?.recoverLinkedAudio(context, selection.takeUnless { copy })
                    when {
                        selection == null -> {
                            val rejected = recovery?.rejected.orEmpty()
                            val restoreLinks = recovery?.restoreLinkedFiles == true
                            folder?.discover(
                                state,
                                survivingAudio = restoreLinks && state.audioUri !in rejected && canRead(state.audioUri),
                                survivingSrt = restoreLinks && state.srtUri !in rejected && canRead(state.srtUri),
                                rejected = rejected,
                                volumeHash = volumeHash,
                            )
                        }
                        copy -> {
                            checkNotNull(folder) { "Book folder unavailable" }
                            folder.copySelection(context, selection, transaction, decisions)
                        }
                        else -> selection
                    }
                }
                if (candidate == null) {
                    if (!recovery?.rejected.isNullOrEmpty()) error = context.stringResource(MR.strings.listening_open_error)
                    discovered = null
                    draft = state
                    return@launch
                }
                opening = candidate.srtUri
                val audio = Uri.parse(candidate.audioUri)
                val srt = Uri.parse(candidate.srtUri)
                val parsed = withContext(Dispatchers.IO) { SrtParser.parse(readText(srt)) }
                if (parsed.isEmpty()) {
                    error(context.stringResource(MR.strings.listening_no_lines))
                }
                opening = candidate.audioUri
                val mp = createPlayer(audio)
                try {
                    withContext(Dispatchers.IO) { transaction.commit() }
                } catch (e: Exception) {
                    mp.release()
                    throw e
                }
                releasePlayer()
                player = mp
                appliedSpeed = 1f
                lines = parsed
                readingLines = parsed
                val chosen = selection ?: candidate
                val sameEdition = !manual && chosen.audioName != null && chosen.srtName != null &&
                    chosen.audioName == state.audioName && chosen.srtName == state.srtName
                val changed = !sameEdition && (chosen.srtUri != state.srtUri || chosen.audioUri != state.audioUri)
                activeIndex = if (changed) 0 else activeIndex.coerceIn(0, parsed.lastIndex)
                if (manual || selection == null) {
                    keepAccess(audio)
                    keepAccess(srt)
                    state = state.withFilesFrom(candidate).copy(
                        positionMs = state.positionMs.takeUnless { changed },
                        filesUnlinked = false,
                    )
                    persist()
                }
                draft = null
                ready = true
            } catch (prompt: ConfirmAudioOverwrite) {
                conflicts = prompt.files
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failed = opening
                if (!manual && failed != null && failed !in recovery?.rejected.orEmpty()) {
                    val restoreLinks = selection != null || recovery?.restoreLinkedFiles == true
                    load(null, recovery = Recovery(recovery?.rejected.orEmpty() + failed, restoreLinks))
                    return@launch
                }
                if (draft == null) draft = state
                error = context.stringResource(MR.strings.listening_audio_error, e.localizedMessage.orEmpty())
            } finally {
                try {
                    if (transaction.created.isNotEmpty()) {
                        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                            transaction.finish()
                        }
                    }
                } finally {
                    LocalNovelFiles.mutationLock.unlock()
                }
                if (isActive) loading = false
            }
        }
    }

    private fun canRead(value: String?): Boolean = value != null && runCatching {
        context.contentResolver.openInputStream(Uri.parse(value))?.use { true } == true
    }.getOrDefault(false)

    private suspend fun readText(uri: Uri): String {
        return context.contentResolver.openInputStream(uri)?.use { SrtParser.readText(it) }
            ?: error(context.stringResource(MR.strings.listening_read_error))
    }

    private suspend fun createPlayer(uri: Uri): ListeningPlayer {
        val mp = ListeningPlayer(
            seekComplete = ::finishSeek,
            complete = { if (it === player) pause() },
            failed = { source, message -> if (source === player) playbackFailed(message) },
        )
        try {
            mp.prepare(context, uri, audioAttributes)
            return mp
        } catch (e: Throwable) {
            mp.release()
            throw e
        }
    }

    // ---------------------------------------------------------------- playback

    private fun requestAudioFocus(): Boolean {
        if (focusRequest != null) return true
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(audioAttributes)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change ->
                if (change < 0) pauseNarration()
            }
            .build()
        if (audioManager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            Toast.makeText(context, context.stringResource(MR.strings.listening_unavailable), Toast.LENGTH_SHORT).show()
            return false
        }
        focusRequest = request
        ContextCompat.registerReceiver(
            context,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        return true
    }

    private fun abandonAudioFocus() {
        val request = focusRequest ?: return
        focusRequest = null
        context.unregisterReceiver(noisyReceiver)
        audioManager.abandonAudioFocusRequest(request)
    }

    private fun beginPlayback(): Boolean {
        if (!requestAudioFocus()) return false
        if (ListeningService.open(context, this)) return true
        abandonAudioFocus()
        return false
    }

    private fun playLine(index: Int, positionMs: Long? = null) {
        val mp = player ?: return
        val line = lines.getOrNull(index) ?: return
        pausePlayer()
        if (!beginPlayback()) return
        currentEndMs = line.playbackEnd(lines.getOrNull(index + 1))
        val start = positionMs?.takeIf {
            it >= line.startMs && it < (lines.getOrNull(index + 1)?.startMs ?: mp.duration.toLong())
        } ?: line.startMs
        pendingStartMs = start
        isPlaying = true
        if (seekingToMs == null) seekAndPlay(mp, start)
    }

    // MediaPlayer does not identify the seek in its callback. Wait for the outstanding
    // seek before issuing the latest tap, so an older callback cannot start the wrong cue.
    private fun seekAndPlay(mp: ListeningPlayer, startMs: Long) {
        seekingToMs = startMs
        mp.seek(startMs)
        watchdogJob = scope.launch {
            delay(SEEK_TIMEOUT_MS)
            playbackFailed(context.stringResource(MR.strings.listening_timeout))
        }
    }

    private fun finishSeek(mp: ListeningPlayer) {
        if (mp !== player) return
        val completed = seekingToMs ?: return
        seekingToMs = null
        watchdogJob?.cancel()
        val requested = pendingStartMs ?: return
        if (requested == completed) startPlayer(mp) else seekAndPlay(mp, requested)
    }

    private fun playbackFailed(message: String) {
        releasePlayer()
        ready = false
        if (playbackActive && draft == null) draft = state
        error = message
    }

    private fun startPlayer(mp: ListeningPlayer) {
        pendingStartMs = null
        // Setting playbackParams on a prepared MediaPlayer can start it.
        if (appliedSpeed != state.speed) applySpeed(mp, state.speed)
        mp.start()
        isPlaying = true
        startPolling(mp)
    }

    private fun startPolling(mp: ListeningPlayer) {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                val position = try {
                    mp.readPosition()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IllegalStateException) {
                    playbackFailed(context.stringResource(MR.strings.listening_position_error, e.message.orEmpty()))
                    break
                }
                if (mode.continuous) {
                    var next = activeIndex
                    while (next < lines.lastIndex && lines[next + 1].startMs <= position) next++
                    if (next != activeIndex || position - (state.positionMs ?: 0L) >= 5000) {
                        activeIndex = next
                        state = state.copy(positionMs = position.toLong())
                        persist()
                    }
                } else if (position >= currentEndMs) {
                    pause()
                    break
                }
                delay(if (mode.continuous) 80L else POLL_MS)
            }
        }
    }

    private fun pausePlayer() {
        pendingStartMs = null
        resumeOnPlay = false
        pollJob?.cancel()
        player?.pause()
        isPlaying = false
    }

    fun pause() {
        if (isPlaying && pendingStartMs == null && mode.continuous) {
            val position = runCatching { player?.position?.toLong() }.getOrNull()
            if (position != null) {
                while (activeIndex < lines.lastIndex && lines[activeIndex + 1].startMs <= position) activeIndex++
                state = state.copy(positionMs = position)
                persist()
            }
        }
        pausePlayer()
        abandonAudioFocus()
    }

    private fun pauseNarration() {
        if (!isPlaying) return
        val canResume = mode.continuous && pendingStartMs == null
        pause()
        resumeOnPlay = canResume
    }

    /** Previous/next buttons: move by [delta] lines, obeying the play mode. */
    fun step(delta: Int) {
        if (!ready) return
        revealLine()
        val target = (activeIndex + delta).coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        if (target != activeIndex) jumpTo(target)
    }

    fun togglePlay(index: Int = activeIndex) {
        val mp = player ?: return
        if (isPlaying) {
            following = false
            pauseNarration()
            return
        }
        following = true
        if (index != activeIndex) {
            activeIndex = index
            state = state.copy(positionMs = null)
            persist()
            playLine(index)
        } else if (resumeOnPlay) {
            if (!beginPlayback()) return
            resumeOnPlay = false
            startPlayer(mp)
        } else {
            playLine(activeIndex, state.positionMs.takeIf { mode.continuous })
        }
    }

    // ---------------------------------------------------------------- line selection

    private fun jumpTo(index: Int) {
        if (index !in lines.indices) return
        pause()
        activeIndex = index
        state = state.copy(positionMs = null)
        persist()
        if (mode.playOnStep) playLine(index)
    }

    fun applyBookText(source: List<SrtLine>, passages: Map<Int, String>) {
        if (source !== lines || passages.isEmpty()) return
        readingLines = source.map { line -> passages[line.index]?.let { line.copy(text = it) } ?: line }
    }

    fun selectSentence(sentence: String, offset: Int): SrtLine? {
        val cue = readingLines.cueAt(sentence, offset, activeIndex) ?: return null
        if (isPlaying) return cue
        pause()
        if (cue.index != activeIndex) state = state.copy(positionMs = null)
        activeIndex = cue.index
        persist()
        return cue
    }

    // ---------------------------------------------------------------- settings

    fun setMode(next: PlayMode) {
        if (next == mode) return
        pause()
        state = state.copy(mode = next.name, positionMs = null)
        persist()
    }

    fun setSpeed(next: Float) {
        val mp = player
        if (mp != null && isPlaying && pendingStartMs == null) applySpeed(mp, next)
        state = state.copy(speed = next)
        persist()
    }

    private fun applySpeed(mp: ListeningPlayer, speed: Float) {
        appliedSpeed = speed
        mp.setSpeed(speed) { previous ->
            if (mp === player && state.speed == speed) {
                appliedSpeed = previous
                state = state.copy(speed = previous)
                persist()
                Toast.makeText(context, context.stringResource(MR.strings.listening_unsupported_speed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---------------------------------------------------------------- anki

    private val exportSubtitleLock = Mutex()
    private var exportSubtitles: Pair<String, List<SrtLine>>? = null

    internal fun linkedSentenceAudio(sentence: String, offset: Int): LazyAnkiSentenceAudioProvider? {
        val linked = state.takeIf { restored }
        if (linked != null && !hasFiles) return null
        val loadedCues = readingLines.takeIf { ready && linked != null }
        return LazyAnkiSentenceAudioProvider {
            val files = linked ?: run {
                restoreJob.join()
                state
            }
            val recording = files.audioUri ?: return@LazyAnkiSentenceAudioProvider null
            val subtitles = files.srtUri ?: return@LazyAnkiSentenceAudioProvider null
            withContext(Dispatchers.IO) {
                val cues = loadedCues ?: exportSubtitleLock.withLock {
                    exportSubtitles?.takeIf { it.first == subtitles }?.second ?: run {
                        SrtParser.parse(readText(Uri.parse(subtitles))).also { exportSubtitles = subtitles to it }
                    }
                }
                val cue = cues.cueAt(sentence, offset) ?: return@withContext null
                novelSentenceAudioProvider(context, Uri.parse(recording), cue).prepare()
            }
        }
    }

    /** Cuts the audio of [line] (with a little padding) for the Anki sentence-audio field. */
    fun sentenceAudioProvider(line: SrtLine): LazyAnkiSentenceAudioProvider? {
        val audio = state.audioUri?.let(Uri::parse) ?: return null
        return novelSentenceAudioProvider(context.applicationContext, audio, line)
    }

    // ---------------------------------------------------------------- lifecycle

    private fun persist() {
        state = state.copy(lineIndex = activeIndex)
        AudioStore.save(context, storeSession, state)
    }

    private fun releasePlayer() {
        ListeningService.close(context, this)
        abandonAudioFocus()
        pollJob?.cancel()
        watchdogJob?.cancel()
        seekingToMs = null
        pendingStartMs = null
        resumeOnPlay = false
        runCatching { player?.release() }
        player = null
        isPlaying = false
    }

    /** Call when the audio reader closes. Saves position and frees the player. */
    fun release() {
        restoreJob.cancel()
        loadJob?.cancel()
        pause()
        if (ready) persist()
        releasePlayer()
    }

    companion object {
        private const val POLL_MS = 20L
        private const val SEEK_TIMEOUT_MS = 30_000L
    }
}
