package chimahon.novel.audio

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ListeningBridgeTest {
    @Test
    fun `a relayout keeps the highlight without repeating a chapter jump`() {
        val bridge = ListeningBridge()
        val replies = mutableListOf<Boolean>()
        val reveal = ListeningBridge.FollowCue(
            "text", 2, "", "", ListeningBridge.CueNavigation.REVEAL, "chapter",
        ) { replies += it }
        bridge.send(reveal)
        bridge.followed(reveal, "chapter", false)
        val highlight = checkNotNull(bridge.cue)
        highlight.targetUrl shouldBe "chapter"
        highlight.navigation shouldBe ListeningBridge.CueNavigation.HIGHLIGHT
        bridge.followed(highlight, "chapter", false)
        bridge.followed(reveal, "chapter", true)
        replies shouldBe listOf(false)
        bridge.send(ListeningBridge.FollowCue(null, -1, "", ""))
        bridge.cue shouldBe null
    }

    @Test
    fun `an old native layout cannot answer a newer play request`() {
        val bridge = ListeningBridge()
        val replies = mutableListOf<Int?>()
        fun request() = ListeningBridge.FindVisibleAudioLine(CueIndex(listOf(SrtLine(0, 0, 100, "a"), SrtLine(1, 100, 200, "b"))), 0, false) { replies += it }
        val first = request()
        val second = request()
        bridge.send(first)
        bridge.send(second)
        bridge.found(first, 0)
        bridge.found(second, 1)
        replies shouldBe listOf(null, 1)
        bridge.find shouldBe null
    }
}
