package chimahon.novel.audio

import chimahon.novel.audio.ListeningBridge.CueNavigation
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ListeningNavigationTest {
    @Test
    fun `continuous plays steps and follows narration only while playing`() {
        PlayMode.CONTINUOUS.playOnStep shouldBe true
        PlayMode.CONTINUOUS.continuous shouldBe true
        PlayMode.CONTINUOUS.navigation(true, false) shouldBe CueNavigation.ADVANCE
        PlayMode.CONTINUOUS.navigation(false, false) shouldBe CueNavigation.HIGHLIGHT
    }

    @Test
    fun `pause plays steps and manual browses silently but neither advances on its own`() {
        PlayMode.ALL.playOnStep shouldBe true
        PlayMode.MANUAL.playOnStep shouldBe false
        for (mode in listOf(PlayMode.ALL, PlayMode.MANUAL)) {
            mode.continuous shouldBe false
            mode.navigation(true, false) shouldBe CueNavigation.HIGHLIGHT
            mode.navigation(false, false) shouldBe CueNavigation.HIGHLIGHT
        }
    }

    @Test
    fun `explicit reveal wins even if the line is silent or narration is running`() {
        for (mode in PlayMode.entries) {
            mode.navigation(false, true) shouldBe CueNavigation.REVEAL
            mode.navigation(true, true) shouldBe CueNavigation.REVEAL
        }
    }

    @Test
    fun `single line tail fits in silence and never truncates overlapping subtitles`() {
        val line = SrtLine(0, 500, 1000, "one")
        line.playbackEnd(null) shouldBe 1120L
        line.playbackEnd(SrtLine(1, 1050, 1500, "two")) shouldBe 1050L
        line.playbackEnd(SrtLine(1, 1000, 1500, "two")) shouldBe 1000L
        line.playbackEnd(SrtLine(1, 900, 1500, "two")) shouldBe 1120L
    }

    @Test
    fun `scrolling uses actual cue position including margins and can reveal across a page seam`() {
        listeningScrollOffset(900, 40f, 50, 1000, true) shouldBe 490
        listeningScrollOffset(900, 40f, 50, 1200, false) shouldBe 590
        listeningScrollOffset(0, 40f, 50, 1200, false) shouldBe 0
    }

    @Test
    fun `a missing forward match never retries as a backwards highlight`() {
        val bridge = ListeningBridge()
        for (needsChapter in listOf(false, true)) {
            var reply: Boolean? = null
            val cue = ListeningBridge.FollowCue("again", 4, "", "", CueNavigation.ADVANCE) { reply = it }
            bridge.send(cue)
            bridge.followed(cue, "one", needsChapter, matched = false)
            reply shouldBe needsChapter
            bridge.cue shouldBe null
        }
    }
}
