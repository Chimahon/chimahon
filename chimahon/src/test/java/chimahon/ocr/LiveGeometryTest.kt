package chimahon.ocr

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LiveGeometryTest {
    @Test
    fun safeBoxesDeduplicateBeforeCappingAndSplitCloseGaps() {
        val safe = LiveBox(5, 10, 95, 96)
        val a = LiveBox(0, 10, 52, 23)
        val b = LiveBox(4, 27, 55, 42)
        val c = LiveBox(55, 10, 98, 23)
        val entries = List(80) { LiveBox(0, 0, 100, 8) } + listOf(a, a, b, c)
        val targets = liveTargets(entries, safe, 4).associate { it.box to it.hit }
        assertEquals(3, targets.size)
        assertEquals(LiveBox(5, 10, 53, 25), targets[a])
        assertEquals(25, targets.getValue(b).top)
        assertEquals(53, targets.getValue(c).left)
        assertEquals(95, targets.getValue(c).right)
    }

    @Test
    fun preservesPausesButDoesNotTurnAFlickIntoASlowDrag() {
        val points = listOf(DragPoint(0f, 0f, 0), DragPoint(0f, 1f, 950), DragPoint(0f, 100f, 1000))
        assertEquals(1000L, replayDuration(points, 0f, 50))
        assertEquals(50L, replayDuration(points, 2000f, 50))
        assertTrue(replayDuration(points, 100000f, 50) >= 16)
    }

    @Test
    fun captureScaleAndTileBudget() {
        val v = LiveViewport(1440, 3200)
        assertEquals(LiveBox(0, 0, 1080, 2400), v.full)
        assertEquals(LiveBox(0, 0, 1440, 3200), v.screen(v.full))
        assertEquals(0.5f, v.position(v.full, 0f, 1600f))
        assertEquals(1f, v.position(v.full, 0f, 4000f))
        assertEquals(LiveBox(0, 0, 1080, 645), v.dirtyRegion(255))
        assertEquals(v.full, v.dirtyRegion(511))
        assertEquals(LiveBox(765, 2055, 1080, 2400), v.dirtyRegion(Int.MIN_VALUE))
        assertEquals(1f, LiveViewport(1280, 720).scaleY)
    }
}
