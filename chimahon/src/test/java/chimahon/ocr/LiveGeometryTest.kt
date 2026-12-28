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

    @Test
    fun windowedBucketCentersIgnoreRightPadding() {
        val window = LiveWindow(1200, 100, 660, 384, 512)
        val line = decodeLiveLine(
            intArrayOf(1, 0, 2, 1), floatArrayOf(.9f, .8f, .8f, .9f), listOf("", "字", "々"), window,
        )
        assertEquals("字々字", line.text)
        assertEquals((100 + 560 / 6f) / 1200, line.centers.first(), .00001f)
        assertEquals(.55f, line.centers.last(), .00001f)
        assertEquals(1, line.hit(.46f))
        val box = LiveBox(0, 0, 48, 1500)
        val middle = box.window(.5f)
        assertEquals(470, middle.start)
        assertEquals(1030, middle.end)
        assertEquals(512, middle.bucketWidth)
        assertEquals(0, box.window(0f).start)
        assertEquals(1500, box.window(1f).end)
        assertEquals(128, LiveBox(0, 0, 60, 48).window(.5f).bucketWidth)
    }

    @Test
    fun filtersOnlySmallParallelNeighbors() {
        val main = LiveBox(20, 20, 200, 40)
        val ruby = LiveBox(23, 8, 78, 17)
        val far = LiveBox(23, 70, 78, 79)
        val column = LiveBox(220, 30, 240, 230)
        val side = LiveBox(243, 50, 250, 130)
        val dialogue = LiveBox(22, 42, 105, 54)
        assertEquals(
            listOf(main, far, column, dialogue), listOf(main, ruby, far, column, side, dialogue).withoutFurigana(),
        )
    }

    @Test
    fun anchorUsesOnlyMatchedCodePointsOnTappedLine() {
        val line = LiveLine("𠮷と日本語", listOf(.1f, .3f, .5f, .7f, .9f))
        val word = checkNotNull(liveLookupMatch(line.text, 3) { if (it == "日本語") 2 else 0 })
        assertEquals(LiveWord(3, 2, 4), word)
        assertEquals(LiveBox(38, 0, 82, 16), line.anchor(LiveBox(0, 0, 100, 16), word))
        assertEquals(LiveBox(0, 38, 16, 100), line.anchor(LiveBox(0, 0, 16, 100), word.copy(end = 6)))
    }
}
