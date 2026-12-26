package chimahon.novel.ui.reader

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReaderWallpaperTest {
    @Test
    fun opacityPercentRoundsToNearestWholePercent() {
        assertEquals(0, wallpaperOpacityPercent(0f))
        assertEquals(29, wallpaperOpacityPercent(29.4f))
        assertEquals(30, wallpaperOpacityPercent(29.5f))
        assertEquals(30, wallpaperOpacityPercent(29.6f))
        assertEquals(100, wallpaperOpacityPercent(99.6f))
    }

    @Test
    fun opacityPercentIsClampedToSliderRange() {
        assertEquals(0, wallpaperOpacityPercent(-5f))
        assertEquals(100, wallpaperOpacityPercent(150f))
    }
}
