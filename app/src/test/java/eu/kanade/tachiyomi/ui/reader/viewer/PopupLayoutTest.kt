package eu.kanade.tachiyomi.ui.reader.viewer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PopupLayoutTest {

    @Test
    fun `vertical word in upper half places popup cleanly below entire word`() {
        val layout = computePopupLayout(
            anchorX = 460f,
            anchorY = 460f,
            anchorWidth = 60f,
            anchorHeight = 240f, // 4-char vertical word: y=460..700
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            popupWidthPx = 860f,
            popupHeightPx = 800f,
            isVertical = true,
            popupMode = "floating",
            paddingPx = 16f,
            gapPx = 24f,
            minShrinkWidthPx = 300f,
            minShrinkHeightPx = 200f,
            avoidCoveringText = true,
            isRecursiveChild = false,
        )
        // Popup must start below y = 460 + 240 + 24 = 724 so none of the vertical word is covered.
        assertTrue(layout.y >= 724f, "Expected popup below word (y>=724), got y=${layout.y}")
        assertEquals(860f, layout.widthPx)
        assertEquals(800f, layout.heightPx)
    }

    @Test
    fun `vertical word in lower half prefers above when above has more space`() {
        val layout = computePopupLayout(
            anchorX = 460f,
            anchorY = 1700f,
            anchorWidth = 60f,
            anchorHeight = 240f,
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            popupWidthPx = 860f,
            popupHeightPx = 800f,
            isVertical = true,
            popupMode = "floating",
            paddingPx = 16f,
            gapPx = 24f,
            minShrinkWidthPx = 300f,
            minShrinkHeightPx = 200f,
            avoidCoveringText = true,
            isRecursiveChild = false,
        )
        assertTrue(layout.y + layout.heightPx <= 1700f - 24f, "Expected popup above word, got bottom=${layout.y + layout.heightPx}")
    }

    @Test
    fun `vertical word with avoidCoveringText disabled still minimizes overlap instead of centering on word`() {
        val layout = computePopupLayout(
            anchorX = 460f,
            anchorY = 900f,
            anchorWidth = 60f,
            anchorHeight = 600f, // y = 900..1500; spaceAbove=860, spaceBelow=860, prefH=1000
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            popupWidthPx = 900f,
            popupHeightPx = 1000f,
            isVertical = true,
            popupMode = "floating",
            paddingPx = 16f,
            gapPx = 24f,
            minShrinkWidthPx = 300f,
            minShrinkHeightPx = 200f,
            avoidCoveringText = false,
            isRecursiveChild = false,
        )
        // Must NOT center vertically over the word (acy - prefH/2 = 700 covers all 600px of the word).
        val overlapY = (minOf(layout.y + layout.heightPx, 1500f) - maxOf(layout.y, 900f)).coerceAtLeast(0f)
        assertTrue(overlapY < 200f, "Expected minimal overlap over vertical word, got overlapY=$overlapY (y=${layout.y})")
    }

    @Test
    fun `horizontal word keeps below placement when upper half`() {
        val layout = computePopupLayout(
            anchorX = 200f,
            anchorY = 300f,
            anchorWidth = 300f,
            anchorHeight = 50f,
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            popupWidthPx = 860f,
            popupHeightPx = 800f,
            isVertical = false,
            popupMode = "floating",
            paddingPx = 16f,
            gapPx = 24f,
            minShrinkWidthPx = 300f,
            minShrinkHeightPx = 200f,
            avoidCoveringText = true,
            isRecursiveChild = false,
        )
        assertEquals(374f, layout.y)
    }
}
