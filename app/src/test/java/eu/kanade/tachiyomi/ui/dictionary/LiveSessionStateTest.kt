package eu.kanade.tachiyomi.ui.dictionary

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LiveSessionStateTest {
    private val start = TapFrame(10, 123, 1, "reader")
    private fun ready() = LiveSessionState().apply { settle(); ready() }

    @Test
    fun motionCannotCancelReplayEvenBeforeDispatch() {
        val state = ready()
        state.replay()
        repeat(2) { assertFalse(state.invalidate()) }
        assertEquals(LivePhase.REPLAYING, state.phase)
        state.close()
        state.resume()
        assertEquals(LivePhase.CLOSED, state.phase)
    }

    @Test
    fun missesRequireSameFrameAndWindowIncludingDuringTeardown() {
        val state = ready()
        state.recognize(start)
        assertTrue(state.canForwardMiss(start.copy(timestamp = 11), false))
        assertFalse(state.canForwardMiss(start.copy(timestamp = 9), false))
        assertFalse(state.canForwardMiss(start.copy(fingerprint = 456), false))
        assertFalse(state.canForwardMiss(start.copy(window = 2), false))
        assertFalse(state.canForwardMiss(start.copy(pkg = "other"), false))
        assertFalse(state.canForwardMiss(start, true))
        state.replay()
        assertTrue(state.canForwardMiss(start, false))
        assertFalse(state.invalidate())
        assertFalse(state.canForwardMiss(start, false))
        val interrupted = ready()
        interrupted.recognize(start)
        assertTrue(interrupted.invalidate())
        assertFalse(interrupted.canForwardMiss(start, false))
    }

    @Test
    fun rotationCanPrecedeMetricsButUnrelatedSizesCannotMap() {
        assertTrue(captureMatchesDisplay(1080, 2340, 1080, 2340))
        assertTrue(captureMatchesDisplay(2340, 1080, 1080, 2340))
        assertFalse(captureMatchesDisplay(1080, 1400, 1080, 2340))
    }

    @Test
    fun expandedMiningContextTrimsAtPunctuationAndKeepsUtf16Offset() {
        assertEquals("𠮷と日本！" to 3, liveSentence("前。𠮷と日本！次", 5))
        assertEquals("日本" to 0, liveSentence("日本", 0))
    }
}
