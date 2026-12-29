package chimahon.novel.audio

import androidx.collection.LruCache
import chimahon.novel.ui.reader.ReaderViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

internal class ReaderAudioText(private val reader: ReaderViewModel) {
    private data class Chapter(val overrideHtml: String?, val text: AudioText)
    private val audioChapters = object : LruCache<Int, Chapter>(2 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Chapter) = value.text.text.length.coerceAtLeast(1)
    }

    private data class Start(val overrideHtml: String?, val cue: Int?)
    private class Starts(val cues: CueIndex, val chapters: ConcurrentHashMap<Int, Start> = ConcurrentHashMap())

    @Volatile
    private var starts: Starts? = null

    private fun scan(chapter: Int, matcher: BookCueText): Start? {
        val override = reader.document.contentOverride[chapter]
        val html = override ?: reader.cachedChapterHtml(chapter) ?: return null
        val cue = matcher.addChapter(html) { text ->
            audioChapters.put(chapter, Chapter(override, AudioText(text)))
        }
        return Start(override, cue)
    }

    suspend fun bookCueText(cues: CueIndex): CueIndex = withContext(Dispatchers.IO) {
        val text = BookCueText(cues)
        val scanned = Starts(cues)
        starts = scanned
        for (i in reader.document.linearSpineItems.indices) {
            currentCoroutineContext().ensureActive()
            scan(i, text)?.let { scanned.chapters[i] = it }
        }
        val passages = text.result()
        if (passages.isEmpty()) return@withContext cues
        val updated = CueIndex(cues.lines.map { line ->
            passages[line.index]?.takeIf { it != line.text }?.let { line.copy(text = it) } ?: line
        })
        // Book spellings change the displayed text, but cue positions and timings are stable.
        starts = Starts(updated, scanned.chapters)
        updated
    }

    suspend fun nextVoicedChapter(after: Int, cues: CueIndex): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        val cache = starts?.takeIf { it.cues === cues } ?: Starts(cues).also { starts = it }
        val matcher by lazy { BookCueText(cues) }
        for (chapter in after + 1 until reader.document.linearSpineItems.size) {
            currentCoroutineContext().ensureActive()
            // Cache silent chapters too. Missing downloads and changed source chapters must be retried.
            val saved = cache.chapters[chapter]?.takeIf { it.overrideHtml === reader.document.contentOverride[chapter] }
            val start = saved ?: scan(chapter, matcher)?.also { cache.chapters[chapter] = it }
            val cue = start?.cue ?: continue
            return@withContext chapter to cue
        }
        null
    }

    suspend fun followAudioCue(cue: SrtLine, before: String, after: String, navigation: ListeningBridge.CueNavigation) {
        val current = reader.index
        val chapterNeeded = CompletableDeferred<Boolean>()
        val command = ListeningBridge.FollowCue(cue.text, cue.index, before.takeLast(128), after.take(128), navigation)
        reader.bridge.listening.send(command.copy(onChapterNeeded = { chapterNeeded.complete(it) }))
        if (!chapterNeeded.await() || reader.index != current) return
        val needle = cue.text.audioMatchText()
        if (needle.isEmpty()) return
        val target = withContext(Dispatchers.IO) {
            val indices = reader.document.linearSpineItems.indices
            val candidates = sequence {
                if (navigation == ListeningBridge.CueNavigation.REVEAL) yield(current)
                for (distance in 1 until indices.count()) {
                    if (current + distance in indices) yield(current + distance)
                    if (navigation == ListeningBridge.CueNavigation.REVEAL && current - distance in indices) yield(current - distance)
                }
            }
            candidates.firstOrNull { i ->
                currentCoroutineContext().ensureActive()
                val override = reader.document.contentOverride[i]
                val text = audioChapters[i]?.takeIf { it.overrideHtml === override }?.text ?: run {
                    val html = override ?: reader.cachedChapterHtml(i) ?: return@firstOrNull false
                    AudioText(audioBody(html).text()).also { audioChapters.put(i, Chapter(override, it)) }
                }
                text.find(needle) >= 0
            }
        }
        if (target != null && target != current && reader.index == current) {
            val url = reader.chapterFileUrl(target) ?: return
            reader.bridge.listening.send(command.copy(navigation = ListeningBridge.CueNavigation.REVEAL, targetUrl = url))
            reader.jumpToChapter(target)
        }
    }
}
