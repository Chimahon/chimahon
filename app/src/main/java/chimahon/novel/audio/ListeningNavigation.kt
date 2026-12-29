package chimahon.novel.audio

import chimahon.novel.audio.ListeningBridge.CueNavigation

/** Explicit line changes always reveal. Only continuous narration can turn a page on its own. */
internal fun PlayMode.navigation(playing: Boolean, reveal: Boolean): CueNavigation = when {
    reveal -> CueNavigation.REVEAL
    playing && continuous -> CueNavigation.ADVANCE
    else -> CueNavigation.HIGHLIGHT
}

/** The old reader positioned the first rendered rectangle halfway across or a third down the screen. */
internal fun listeningScrollOffset(
    readOffset: Float,
    margin: Int,
    viewport: Int,
    vertical: Boolean,
): Float {
    val anchor = if (vertical) viewport / 2f else viewport / 3f
    return (readOffset + margin - anchor).coerceAtLeast(0f)
}

// Keep the WebView player's short tail in a gap, without playing the next line in single-line modes.
internal fun SrtLine.playbackEnd(next: SrtLine?): Long {
    val tail = endMs + 120L
    return next?.startMs?.takeIf { it >= endMs }?.coerceAtMost(tail) ?: tail
}

// Sample sparsely on long lines and tighten polling as playback approaches the next boundary.
internal fun positionPollDelay(remainingMs: Long?, speed: Float): Long {
    if (remainingMs == null) return 250L
    val untilBoundary = (remainingMs / speed.coerceIn(0.5f, 3f)).toLong()
    return (untilBoundary - 25L).coerceIn(15L, 250L)
}
