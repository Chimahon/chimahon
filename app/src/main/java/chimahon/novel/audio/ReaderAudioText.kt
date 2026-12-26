package chimahon.novel.audio

import android.util.LruCache
import chimahon.novel.ui.reader.ReaderViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs

internal class ReaderAudioText(private val reader: ReaderViewModel) {
    private val audioChapters = object : LruCache<Int, String>(2 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: String) = value.length.coerceAtLeast(1)
    }
    var lastRevealRequest = 0

    suspend fun bookCueText(lines: List<SrtLine>): Map<Int, String> = withContext(Dispatchers.IO) {
        val text = BookCueText(lines)
        for (i in reader.document.linearSpineItems.indices) {
            currentCoroutineContext().ensureActive()
            reader.cachedChapterHtml(i)?.let(text::addChapter)
        }
        text.result()
    }

    suspend fun nextVoicedChapter(after: Int, lines: List<SrtLine>): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        val matcher = BookCueText(lines)
        for (chapter in after + 1 until reader.document.linearSpineItems.size) {
            currentCoroutineContext().ensureActive()
            val html = reader.cachedChapterHtml(chapter) ?: continue
            val cue = matcher.addChapter(html) ?: continue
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
                val text = audioChapters[i] ?: run {
                    val html = reader.cachedChapterHtml(i) ?: return@firstOrNull false
                    val body = audioBody(html)
                    body.wholeText().audioMatchText().also {
                        if (abs(i - current) <= 1 || needle in it) audioChapters.put(i, it)
                    }
                }
                needle in text
            }
        }
        if (target != null && target != current && reader.index == current) {
            val url = reader.chapterFileUrl(target) ?: return
            reader.bridge.listening.send(command.copy(navigation = ListeningBridge.CueNavigation.REVEAL, targetUrl = url))
            reader.jumpToChapter(target)
        }
    }
}
