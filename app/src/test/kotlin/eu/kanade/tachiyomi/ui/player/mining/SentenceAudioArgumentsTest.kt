package eu.kanade.tachiyomi.ui.player.mining

import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test

class SentenceAudioArgumentsTest {
    @Test
    fun `subtitle exports share configured padding and preserve invalid cues`() {
        val prefs = mockk<SubtitlePreferences>()
        every { prefs.subtitleAudioPaddingBeforeMillis().get() } returns 750
        every { prefs.subtitleAudioPaddingAfterMillis().get() } returns 250
        val cue = SentenceAudioCaptureRequest(null, 3.0, 4.0)
        cue.withSubtitlePadding(prefs) shouldBe cue.copy(startSeconds = 2.25, endSeconds = 4.25)
        cue.copy(startSeconds = 0.1).withSubtitlePadding(prefs).startSeconds shouldBe 0.0
        val invalid = cue.copy(endSeconds = 2.0)
        invalid.withSubtitlePadding(prefs) shouldBe invalid
    }

    @Test
    fun `audiobook clips use the shared extraction arguments even with a playlist-like folder name`() {
        val path = "/novels/series.m3u8/voice.mp3"
        val input = SentenceAudioInputSpec(path, SentenceAudioInputKind.LOCAL_FILE, emptyList(), origin = SentenceAudioInputOrigin.NOVEL_AUDIO)
        val args = SentenceAudioFfmpegArguments.sentenceAudio(input, path, 0.0, 1.0, "clip.m4a").toList()
        ("-allowed_extensions" in args) shouldBe false
        val normal = input.copy(origin = SentenceAudioInputOrigin.EXTERNAL_AUDIO, value = "/novels/voice.mp3")
        args shouldBe SentenceAudioFfmpegArguments.sentenceAudio(normal, path, 0.0, 1.0, "clip.m4a").toList()
    }
}
