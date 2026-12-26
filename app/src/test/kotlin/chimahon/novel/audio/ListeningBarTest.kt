package chimahon.novel.audio

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ListeningBarTest {
    @Test
    fun `compact bar snaps to the closest physical position and clamps overshoot`() {
        for (travel in listOf(80f, 400f, 1200f)) {
            listeningBarPosition(-12f, travel) shouldBe 0
            listeningBarPosition(0.24f * travel, travel) shouldBe 0
            listeningBarPosition(0.26f * travel, travel) shouldBe 1
            listeningBarPosition(0.74f * travel, travel) shouldBe 1
            listeningBarPosition(0.76f * travel, travel) shouldBe 2
            listeningBarPosition(travel + 12f, travel) shouldBe 2
        }
        listeningBarPosition(0f, 0f) shouldBe 1
    }
}
