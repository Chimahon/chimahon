package eu.kanade.tachiyomi.ui.dictionary

internal enum class LivePhase { IDLE, SETTLING, READY, RECOGNIZING, REPLAYING, POPUP_OPEN, CLOSED }

internal data class TapFrame(val timestamp: Long, val fingerprint: Long, val window: Int, val pkg: String?)

/** Main-thread state. Invalidations never own or cancel the replay coroutine. */
internal class LiveSessionState {
    var phase = LivePhase.IDLE
        private set
    var revision = 0L
        private set
    private var tap: TapFrame? = null
    private var tapRevision = 0L

    fun invalidate(): Boolean {
        if (phase == LivePhase.CLOSED) return false
        revision++
        if (phase == LivePhase.REPLAYING || phase == LivePhase.POPUP_OPEN) return false
        phase = LivePhase.IDLE
        return true
    }

    fun settle() {
        check(phase == LivePhase.IDLE)
        phase = LivePhase.SETTLING
    }

    fun ready() {
        check(phase == LivePhase.SETTLING)
        phase = LivePhase.READY
    }

    fun recognize(frame: TapFrame) {
        check(phase == LivePhase.READY)
        phase = LivePhase.RECOGNIZING
        tap = frame
        tapRevision = revision
    }

    fun canForwardMiss(now: TapFrame, locked: Boolean): Boolean {
        val start = tap ?: return false
        return (phase == LivePhase.RECOGNIZING || phase == LivePhase.REPLAYING) &&
            !locked && revision == tapRevision && start.window == now.window && start.pkg == now.pkg &&
            now.timestamp >= start.timestamp && start.fingerprint == now.fingerprint
    }

    fun replay() {
        check(phase == LivePhase.READY || phase == LivePhase.RECOGNIZING)
        phase = LivePhase.REPLAYING
    }

    fun popup() {
        check(phase == LivePhase.RECOGNIZING)
        phase = LivePhase.POPUP_OPEN
    }

    fun resume() {
        if (phase == LivePhase.CLOSED) return
        phase = LivePhase.IDLE
        tap = null
        revision++
    }

    fun close() {
        phase = LivePhase.CLOSED
        revision++
        tap = null
    }
}

internal fun captureMatchesDisplay(w: Int, h: Int, displayW: Int, displayH: Int) =
    (w == displayW && h == displayH) || (w == displayH && h == displayW)

internal val sentenceEnds = setOf('。', '！', '？', '!', '?', '.', '」')

internal fun liveSentence(text: String, offset: Int): Pair<String, Int> {
    val start = text.lastIndexOfAny(sentenceEnds.toCharArray(), offset - 1) + 1
    val end = text.indexOfAny(sentenceEnds.toCharArray(), offset)
    return text.substring(start, if (end < 0) text.length else end + 1) to (offset - start)
}
