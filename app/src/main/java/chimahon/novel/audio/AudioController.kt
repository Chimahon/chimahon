package chimahon.novel.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import chimahon.anki.LazyAnkiSentenceAudioProvider
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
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
    var lines by mutableStateOf<List<SrtLine>>(emptyList(), referentialEqualityPolicy())
        private set
    var cues by mutableStateOf(CueIndex(emptyList()))
        private set
    val activeIndex get() = state.lineIndex
    var isPlaying by mutableStateOf(false)
        private set
    var loading by mutableStateOf(true)
        private set
    private var player by mutableStateOf<ListeningPlayer?>(null)
    val ready get() = player != null
    var error by mutableStateOf<String?>(null)
        private set

    val mode: PlayMode
        get() = runCatching { PlayMode.valueOf(state.mode) }.getOrDefault(PlayMode.ALL)

    internal var mediaInfo: ListeningMediaInfo? = null
    private var loadJob: Job? = null
    private var pollJob: Job? = null
    private var watchdogJob: Job? = null
    private var currentEndMs = 0L
    private var pendingStartMs: Long? = null
    private var seekingToMs: Long? = null
    private var resumeOnPlay = false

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

    private val folder = AudioFolder(context, bookKey)
    private val storeSession = AudioStore.open(bookKey)
    var restored by mutableStateOf(false)
        private set
    private val restoreJob = scope.launch(start = CoroutineStart.LAZY) {
        val saved = AudioStore.load(context, bookKey) {
            AudioState(speed = Injekt.get<NovelLibraryPreferences>().audioDefaultSpeed().get())
        }
        state = saved.copy(lineIndex = saved.lineIndex.coerceAtLeast(0))
        restored = true
        loading = false
    }

    private var discovered by mutableStateOf<AudioState?>(null)
    val filesAvailable: Boolean get() = ready || discovered != null

    // The HUD needs to know whether to offer playback. Decoding and book-text
    // matching wait until the reader actually turns audio on.
    suspend fun checkFiles() {
        restoreJob.join()
        if (ready || loading || draft != null || state.filesUnlinked) return
        val saved = state
        val selection = withContext(Dispatchers.IO) { folder.checkFiles(saved) }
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
        persist(state.copy(listening = enabled))
    }

    internal var revealRequest by mutableIntStateOf(0)
        private set

    internal fun revealLine() {
        following = true
        revealRequest++
    }

    internal var following by mutableStateOf(false)
        private set
    private var playbackActive = false

    suspend fun prepare() {
        playbackActive = true
        restoreJob.join()
        if (!ready && !loading && draft == null) load(state.takeIf { it.hasFiles })
    }

    fun setFile(subtitle: Boolean, uri: Uri?, name: String?) {
        val files = draft ?: state
        val unlinked = uri == null || files.filesUnlinked
        draft = if (subtitle) {
            files.copy(srtUri = uri?.toString(), srtName = name, filesUnlinked = unlinked)
        } else {
            files.copy(audioUri = uri?.toString(), audioName = name, filesUnlinked = unlinked)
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
        if (files.filesUnlinked && !files.hasFiles) {
            listOfNotNull(files.audioUri, files.srtUri).forEach { keepAccess(Uri.parse(it)) }
            leavePlayback()
            releasePlayer()
            discovered = null
            lines = emptyList()
            cues = CueIndex(emptyList())
            persist(files.copy(lineIndex = 0, listening = false, positionMs = null))
            cancelChanges()
        } else {
            load(files, manual = draft != null)
        }
    }

    private fun keepAccess(uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    // ---------------------------------------------------------------- loading

    fun useFolder() = load(null)

    private fun load(
        selection: AudioState?,
        manual: Boolean = false,
        rejected: Set<String> = emptySet(),
        restoreLinks: Boolean = selection != null,
        decisions: Map<AudioConflict, Boolean>? = null,
    ) {
        pause()
        loading = true
        error = null
        loadJob?.cancel()
        loadJob = scope.launch {
            var opening: String? = null
            try {
                suspend fun open(transaction: AudioCopy?) {
                    val candidate = withContext(Dispatchers.IO) {
                        when {
                            selection == null -> folder.find(state, rejected, restoreLinks)
                            transaction != null -> checkNotNull(folder.recovered()) { "Book folder unavailable" }
                                .copySelection(context, selection, transaction, decisions)
                            else -> folder.link(selection)
                        }
                    }
                    if (candidate == null) {
                        if (rejected.isNotEmpty()) error = context.stringResource(MR.strings.listening_open_error)
                        discovered = null
                        draft = state
                        return
                    }
                    opening = candidate.srtUri
                    val audio = Uri.parse(candidate.audioUri)
                    val srt = Uri.parse(candidate.srtUri)
                    val parsed = withContext(Dispatchers.IO) { CueIndex(subtitles(srt)) }
                    check(parsed.lines.isNotEmpty()) { context.stringResource(MR.strings.listening_no_lines) }
                    opening = candidate.audioUri
                    val mp = createPlayer(audio, transaction)
                    releasePlayer()
                    player = mp
                    lines = parsed.lines
                    cues = parsed
                    if (manual || selection == null) {
                        keepAccess(audio)
                        keepAccess(srt)
                        persist(state.withRecording(candidate, selection, parsed.lines.lastIndex))
                    } else {
                        state = state.copy(lineIndex = activeIndex.coerceIn(parsed.lines.indices))
                    }
                    draft = null
                }
                if (manual && isLocalBook && Injekt.get<NovelLibraryPreferences>().copyAudioFiles().get()) {
                    withAudioCopy(context, bookKey, ::open)
                } else {
                    // Read-only loads release the folder lock before opening cloud streams or the player.
                    open(null)
                }
            } catch (prompt: ConfirmAudioOverwrite) {
                conflicts = prompt.files
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failed = opening
                if (!manual && failed != null && failed !in rejected) {
                    load(null, rejected = rejected + failed, restoreLinks = restoreLinks)
                    return@launch
                }
                if (draft == null) draft = state
                error = context.stringResource(MR.strings.listening_audio_error, e.localizedMessage.orEmpty())
            } finally {
                if (isActive) loading = false
            }
        }
    }

    private suspend fun subtitles(uri: Uri): List<SrtLine> {
        val input = context.contentResolver.openInputStream(uri)
            ?: error(context.stringResource(MR.strings.listening_read_error))
        return input.use { SrtParser.parse(SrtParser.readText(it)) }
    }

    private suspend fun createPlayer(uri: Uri, transaction: AudioCopy?): ListeningPlayer {
        val mp = ListeningPlayer(
            seekComplete = ::finishSeek,
            complete = { if (it === player) pause() },
            failed = { source, message -> if (source === player) playbackFailed(message) },
        )
        try {
            mp.prepare(context, uri, audioAttributes)
            if (transaction != null) withContext(Dispatchers.IO) { transaction.commit() }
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
            context.toast(MR.strings.listening_unavailable)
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
        val next = lines.getOrNull(index + 1)
        pausePlayer()
        if (!beginPlayback()) return
        currentEndMs = line.playbackEnd(next)
        val start = positionMs?.takeIf {
            it >= line.startMs && it < (next?.startMs ?: mp.duration.toLong())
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
        if (playbackActive && draft == null) draft = state
        error = message
    }

    private fun startPlayer(mp: ListeningPlayer) {
        pendingStartMs = null
        // Setting playbackParams on a prepared MediaPlayer can start it.
        applySpeed(mp, state.speed)
        mp.start()
        isPlaying = true
        pollPosition(mp)
    }

    private fun pollPosition(mp: ListeningPlayer) {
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
                    rememberPosition(position.toLong())
                } else if (position >= currentEndMs) {
                    pause()
                    break
                }
                val boundary = if (mode.continuous) lines.getOrNull(activeIndex + 1)?.startMs else currentEndMs
                delay(positionPollDelay(boundary?.minus(position), state.speed))
            }
        }
    }

    private fun pausePlayer() {
        selectionRevision++
        pendingStartMs = null
        resumeOnPlay = false
        pollJob?.cancel()
        player?.pause()
        isPlaying = false
    }

    private fun rememberPosition(position: Long, force: Boolean = false) {
        var next = activeIndex
        while (next < lines.lastIndex && lines[next + 1].startMs <= position) next++
        if (force || next != activeIndex || position - (state.positionMs ?: 0L) >= 5000) {
            persist(state.copy(lineIndex = next, positionMs = position))
        }
    }

    fun pause() {
        if (isPlaying && pendingStartMs == null && mode.continuous) {
            player?.let { rememberPosition(it.position.toLong(), force = true) }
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
        val target = activeIndex + delta
        if (target in lines.indices) selectLine(target, play = mode.playOnStep)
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
            selectLine(index, play = true)
        } else if (resumeOnPlay) {
            if (!beginPlayback()) return
            resumeOnPlay = false
            startPlayer(mp)
        } else {
            playLine(activeIndex, state.positionMs.takeIf { mode.continuous })
        }
    }

    // ---------------------------------------------------------------- line selection

    /** A deliberate word tap always restarts the cue, even in Manual or mid-playback. */
    fun playFromWord(index: Int) {
        if (!ready || index !in lines.indices) return
        revealLine()
        selectLine(index, play = true)
    }

    private fun selectLine(index: Int, play: Boolean) {
        pause()
        persist(state.copy(lineIndex = index, positionMs = null))
        if (play) playLine(index)
    }

    fun applyBookText(source: CueIndex, updated: CueIndex) {
        if (cues === source) cues = updated
    }

    private var selectionRevision = 0L

    /** Return immediately to the popup. Only the newest paused lookup may change playback. */
    fun selectSentence(sentence: String, offset: Int): LazyAnkiSentenceAudioProvider? {
        val recording = state.audioUri ?: return null
        val index = cues
        val active = activeIndex
        val revision = ++selectionRevision
        val match = scope.async(Dispatchers.Default) { index.cueAt(sentence, offset, active) }
        if (!isPlaying) scope.launch {
            val cue = match.await() ?: return@launch
            if (revision != selectionRevision || isPlaying || !ready || index !== cues) return@launch
            if (cue.index != activeIndex) selectLine(cue.index, play = false) else pause()
        }
        // An export belongs to the recording and lookup captured at tap time.
        return LazyAnkiSentenceAudioProvider {
            val cue = match.await() ?: return@LazyAnkiSentenceAudioProvider null
            novelSentenceAudioProvider(context, Uri.parse(recording), cue).prepare()
        }
    }

    // ---------------------------------------------------------------- settings

    fun setMode(next: PlayMode) {
        if (next == mode) return
        pause()
        persist(state.copy(mode = next.name, positionMs = null))
    }

    fun setSpeed(next: Float) {
        val mp = player
        persist(state.copy(speed = next))
        if (mp != null && isPlaying && pendingStartMs == null) {
            applySpeed(mp, next)
            pollPosition(mp)
        }
    }

    private fun applySpeed(mp: ListeningPlayer, speed: Float) {
        mp.setSpeed(speed) { previous ->
            if (mp === player && state.speed == speed) {
                persist(state.copy(speed = previous))
                if (isPlaying && pendingStartMs == null) pollPosition(mp)
                context.toast(MR.strings.listening_unsupported_speed)
            }
        }
    }

    // ---------------------------------------------------------------- anki

    private val exportSubtitleLock = Mutex()
    private var exportSubtitles: Pair<String, CueIndex>? = null

    internal fun linkedSentenceAudio(sentence: String, offset: Int): LazyAnkiSentenceAudioProvider? {
        val linked = state.takeIf { restored }
        if (linked != null && !linked.hasFiles) return null
        val loadedCues = cues.takeIf { ready && linked != null }
        return LazyAnkiSentenceAudioProvider {
            val files = linked ?: run {
                restoreJob.join()
                state
            }
            val recording = files.audioUri ?: return@LazyAnkiSentenceAudioProvider null
            val subtitleUri = files.srtUri ?: return@LazyAnkiSentenceAudioProvider null
            withContext(Dispatchers.IO) {
                val cues = loadedCues ?: exportSubtitleLock.withLock {
                    exportSubtitles?.takeIf { it.first == subtitleUri }?.second ?: run {
                        CueIndex(subtitles(Uri.parse(subtitleUri))).also { exportSubtitles = subtitleUri to it }
                    }
                }
                val cue = cues.cueAt(sentence, offset) ?: return@withContext null
                novelSentenceAudioProvider(context, Uri.parse(recording), cue).prepare()
            }
        }
    }

    // ---------------------------------------------------------------- lifecycle

    private fun persist(next: AudioState = state) {
        state = next
        AudioStore.save(context, storeSession, next)
    }

    private fun releasePlayer() {
        ListeningService.close(context, this)
        abandonAudioFocus()
        pausePlayer()
        watchdogJob?.cancel()
        seekingToMs = null
        player?.release()
        player = null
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
        private const val SEEK_TIMEOUT_MS = 30_000L
    }
}
