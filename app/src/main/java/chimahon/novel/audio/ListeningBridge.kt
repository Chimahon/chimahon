package chimahon.novel.audio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Requests persist until the target chapter has a layout, including across image-only chapters. */
internal class ListeningBridge {
    data class FindVisibleAudioLine(val cues: CueIndex, val active: Int, val ahead: Boolean, val onResult: (Int?) -> Unit)
    enum class CueNavigation { HIGHLIGHT, ADVANCE, REVEAL }
    data class FollowCue(
        val text: String?,
        val index: Int,
        val before: String,
        val after: String,
        val navigation: CueNavigation = CueNavigation.HIGHLIGHT,
        val targetUrl: String? = null,
        val onChapterNeeded: ((Boolean) -> Unit)? = null,
    )

    var find by mutableStateOf<FindVisibleAudioLine?>(null)
        private set
    var cue by mutableStateOf<FollowCue?>(null)
        private set

    var awaitingNextCue by mutableStateOf(false)
        private set

    fun send(request: FindVisibleAudioLine) {
        find?.onResult?.invoke(null)
        find = request
    }

    fun send(request: FollowCue) {
        cue?.let { it.onChapterNeeded?.invoke(it.targetUrl != null) }
        awaitingNextCue = false
        cue = request.takeIf { it.text != null }
    }

    fun found(request: FindVisibleAudioLine, index: Int?) {
        if (find !== request) return
        find = null
        request.onResult(index)
    }

    fun followed(request: FollowCue, url: String?, chapterNeeded: Boolean, matched: Boolean = !chapterNeeded) {
        if (cue !== request) return
        // Keep the highlight on relayout, consuming navigation and its callback exactly once.
        // Replaying a failed ADVANCE as HIGHLIGHT would wrap to earlier dialogue.
        awaitingNextCue = !matched && request.navigation == CueNavigation.ADVANCE
        if (!matched) {
            cue = null
        } else if (request.navigation != CueNavigation.HIGHLIGHT || request.onChapterNeeded != null || request.targetUrl == null) {
            cue = request.copy(navigation = CueNavigation.HIGHLIGHT, targetUrl = url, onChapterNeeded = null)
        }
        request.onChapterNeeded?.invoke(chapterNeeded)
    }
}
