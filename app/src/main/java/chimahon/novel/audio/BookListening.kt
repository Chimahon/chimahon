package chimahon.novel.audio

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import chimahon.novel.data.BookMetadata
import chimahon.novel.ui.reader.ReaderLookup
import chimahon.novel.ui.reader.ReaderViewModel
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tachiyomi.domain.library.service.NovelLibraryPreferences
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Only the audio session survives a reader Activity recreation. */
internal class BookListening private constructor(
    context: Context,
    key: String,
    local: Boolean,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private enum class Entry { OFF, AUTOMATIC, ON }

    private val audio = AudioController(context, key, local, viewModelScope)

    private var entry by mutableStateOf(saved.get<Entry>("entry"))
    private var compact by mutableStateOf(saved["compact"] ?: false)
    private var pinned by mutableStateOf(saved["pinned"] ?: true)

    private fun updateEntry(value: Entry) {
        entry = value
        saved["entry"] = value
    }

    private fun changeCompact(value: Boolean) {
        compact = value
        saved["compact"] = value
    }

    val active get() = entry == Entry.ON || entry == Entry.AUTOMATIC
    val barPinned get() = active && pinned
    val choosingFiles get() = audio.draft != null

    private val doubleTapToPlay = Injekt.get<NovelLibraryPreferences>().doubleTapToPlay()
    val wordPlayback: AudioController?
        @Composable get() {
            if (!active || !audio.ready || choosingFiles) return null
            val enabled by doubleTapToPlay.collectAsState()
            return audio.takeIf { enabled }
        }

    fun withAudio(lookup: ReaderLookup): ReaderLookup {
        if (!active || !audio.ready) {
            return lookup.copy(audio = audio.linkedSentenceAudio(lookup.sentence, lookup.sentenceOffset))
        }
        val cue = audio.selectSentence(lookup.sentence, lookup.sentenceOffset) ?: return lookup
        return lookup.copy(audio = audio.sentenceAudioProvider(cue))
    }

    @Composable
    fun ListeningToggle(contentColor: Color) {
        if (active && compact) {
            IconButton(onClick = { changeCompact(false) }) {
                Icon(Icons.Outlined.OpenInFull, stringResource(MR.strings.listening_expand), tint = contentColor)
            }
            return
        }
        IconToggleButton(
            checked = active,
            enabled = audio.restored,
            colors = IconButtonDefaults.filledTonalIconToggleButtonColors(
                containerColor = Color.Transparent,
                contentColor = contentColor,
                checkedContainerColor = contentColor.copy(alpha = 0.12f),
                checkedContentColor = contentColor,
            ),
            onCheckedChange = { enabled ->
                updateEntry(if (enabled) Entry.ON else Entry.OFF)
                if (enabled) {
                    changeCompact(false)
                    if (audio.state.filesUnlinked) audio.changeFiles()
                } else {
                    audio.leavePlayback()
                    audio.rememberListening(false)
                }
            },
        ) {
            Icon(
                Icons.Outlined.Headphones,
                stringResource(MR.strings.listening_mode),
            )
        }
    }

    @Composable
    fun Settings(close: () -> Unit) {
        ListeningSettingsSheet(stringResource(MR.strings.pref_listening), close, compact = true) {
            AudioSettings(audio, doubleTapToPlay) {
                close()
                audio.changeFiles()
            }
        }
    }

    @Composable
    fun Transport(reader: ReaderViewModel, openSettings: () -> Unit) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var search by remember(reader) { mutableStateOf<Job?>(null) }
        ListeningBar(
            controller = audio,
            compact = compact,
            pinned = pinned,
            onCompact = ::changeCompact,
            onPin = {
                pinned = !pinned
                saved["pinned"] = pinned
            },
            onSettings = openSettings,
            previousChapter = if (reader.index > 0) {
                { search?.cancel(); reader.previousChapter() }
            } else null,
            nextChapter = if (reader.index < reader.chapterCount - 1) {
                { search?.cancel(); reader.nextChapter() }
            } else null,
        ) {
            search?.cancel()
            if (audio.isPlaying) {
                audio.togglePlay()
            } else {
                search = scope.launch {
                    val lines = audio.readingLines
                    val source = audio.lines
                    val chapter = reader.index
                    val previous = audio.activeIndex
                    val mode = audio.mode
                    fun canStart(at: Int) = active && audio.ready && !audio.isPlaying && !choosingFiles &&
                        reader.index == at && audio.lines === source &&
                        audio.activeIndex == previous && audio.mode == mode

                    for (ahead in listOf(false, true)) {
                        val result = CompletableDeferred<Int?>()
                        reader.bridge.listening.send(ListeningBridge.FindVisibleAudioLine(lines, previous, ahead) { result.complete(it) })
                        val index = result.await()
                        if (!canStart(chapter)) return@launch
                        if (index != null) {
                            if (ahead) audio.revealLine()
                            audio.togglePlay(index)
                            return@launch
                        }
                    }

                    val next = ReaderAudioText(reader).nextVoicedChapter(chapter, lines)
                    if (!canStart(chapter)) return@launch
                    if (next == null) {
                        context.toast(MR.strings.listening_no_match)
                        return@launch
                    }
                    val (target, index) = next
                    val url = reader.chapterFileUrl(target) ?: return@launch
                    val revealed = CompletableDeferred<Boolean>()
                    val cue = lines[index]
                    reader.bridge.listening.send(ListeningBridge.FollowCue(
                        cue.text, index, lines.getOrNull(index - 1)?.text.orEmpty().takeLast(128),
                        lines.getOrNull(index + 1)?.text.orEmpty().take(128), ListeningBridge.CueNavigation.REVEAL,
                        targetUrl = url, onChapterNeeded = { revealed.complete(!it) },
                    ))
                    reader.jumpToChapter(target)
                    if (revealed.await() && canStart(target)) audio.togglePlay(index)
                }
            }
        }
    }

    @Composable
    fun Content(reader: ReaderViewModel, showHud: Boolean) {
        LaunchedEffect(this) {
            if (entry == null) {
                val start = audio.shouldStartListening(Injekt.get<NovelLibraryPreferences>().automaticListening().get())
                if (entry == null) updateEntry(if (start) Entry.AUTOMATIC else Entry.OFF)
            }
        }
        LaunchedEffect(this, showHud) { if (showHud) audio.checkFiles() }
        if (active) {
            LaunchedEffect(this) { audio.prepare() }
            LaunchedEffect(audio.ready, audio.state.filesUnlinked, choosingFiles) {
                if (audio.ready) {
                    updateEntry(Entry.ON)
                    audio.rememberListening(true)
                } else if (audio.state.filesUnlinked && !choosingFiles) {
                    updateEntry(Entry.OFF)
                }
            }
            val matcher = remember(reader) { ReaderAudioText(reader).apply { lastRevealRequest = audio.revealRequest } }
            val source = audio.lines
            LaunchedEffect(matcher, source) {
                if (source.isNotEmpty() && audio.readingLines === source) {
                    audio.applyBookText(source, matcher.bookCueText(source))
                }
            }
            if (audio.following && audio.ready) {
                val lines = audio.readingLines
                val index = audio.activeIndex
                DisposableEffect(reader) {
                    onDispose { reader.bridge.listening.send(ListeningBridge.FollowCue(null, -1, "", "")) }
                }
                LaunchedEffect(matcher, lines, index, audio.revealRequest, audio.mode) {
                    val navigation = audio.mode.navigation(
                        playing = audio.isPlaying,
                        reveal = matcher.lastRevealRequest != audio.revealRequest,
                    )
                    matcher.lastRevealRequest = audio.revealRequest
                    lines.getOrNull(index)?.let {
                        matcher.followAudioCue(it, lines.getOrNull(index - 1)?.text.orEmpty(), lines.getOrNull(index + 1)?.text.orEmpty(), navigation)
                    }
                }
            }
        }
        if (choosingFiles) {
            if (entry == Entry.AUTOMATIC && !audio.ready) {
                LaunchedEffect(this) {
                    audio.cancelChanges()
                    updateEntry(Entry.OFF)
                }
            } else {
                AudioFilesSheet(audio) {
                    audio.cancelChanges()
                    if (!audio.ready) updateEntry(Entry.OFF)
                }
            }
        }
    }

    override fun onCleared() = audio.release()

    companion object {
        fun forBook(activity: ComponentActivity, key: String, local: Boolean, book: BookMetadata): BookListening {
            val factory = viewModelFactory {
                initializer {
                    BookListening(activity.applicationContext, key, local, createSavedStateHandle()).apply {
                        audio.mediaInfo = ListeningMediaInfo(
                            book.title ?: key, book.cover,
                            PendingIntent.getActivity(
                                activity, key.hashCode(), Intent(activity.intent).setFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                            ),
                        )
                    }
                }
            }
            return ViewModelProvider(activity, factory)[key, BookListening::class.java]
        }
    }
}
