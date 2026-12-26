package chimahon.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PlaybackChoiceTest {
    @Test
    fun manualChoiceNeverLeaksToOtherProviders() {
        val sources = listOf(WordAudioSource.createLocal(), WordAudioSource("remote", "Online", "https://example.org"))
        assertEquals(sources, sources.forPlayback(null))
        assertEquals(sources.takeLast(1), sources.forPlayback("remote"))
        assertEquals(emptyList<WordAudioSource>(), sources.forPlayback("removed"))
    }
}
