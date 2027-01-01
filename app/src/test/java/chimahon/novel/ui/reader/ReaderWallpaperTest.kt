package chimahon.novel.ui.reader

import chimahon.novel.data.MAX_SAVED_WALLPAPERS
import chimahon.novel.data.addSavedWallpaper
import chimahon.novel.data.applyWallpaperRemoval
import chimahon.novel.data.decodeWallpaperList
import chimahon.novel.data.encodeWallpaperList
import chimahon.novel.data.resolveSavedWallpaperList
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

    @Test
    fun wallpaperListEncodingRoundTripsAndDeduplicates() {
        val names = listOf("wallpaper_a.jpg", "wallpaper_b.png")
        assertEquals("wallpaper_a.jpg|wallpaper_b.png", encodeWallpaperList(names))
        assertEquals(names, decodeWallpaperList(encodeWallpaperList(names)))
        assertEquals(
            listOf("a.jpg", "b.png"),
            decodeWallpaperList(" a.jpg | | a.jpg | b.png "),
        )
        assertEquals(emptyList<String>(), decodeWallpaperList(null))
        assertEquals(emptyList<String>(), decodeWallpaperList("   "))
    }

    @Test
    fun legacySingleWallpaperMigratesOnlyWhenListIsEmpty() {
        assertEquals(listOf("legacy.jpg"), resolveSavedWallpaperList(null, "legacy.jpg"))
        assertEquals(listOf("legacy.jpg"), resolveSavedWallpaperList("", "legacy.jpg"))
        assertEquals(
            listOf("saved.jpg"),
            resolveSavedWallpaperList("saved.jpg", "legacy.jpg"),
        )
        assertEquals(emptyList<String>(), resolveSavedWallpaperList(null, null))
    }

    @Test
    fun wallpaperListCapIsEnforced() {
        val names = (1..MAX_SAVED_WALLPAPERS).map { "wallpaper_$it.jpg" }
        val overCap = (1..MAX_SAVED_WALLPAPERS + 5).map { "wallpaper_$it.jpg" }
        assertEquals(MAX_SAVED_WALLPAPERS, decodeWallpaperList(overCap.joinToString("|")).size)
        assertEquals(names, decodeWallpaperList(encodeWallpaperList(names + "extra.jpg")))
        assertEquals(names, addSavedWallpaper(names, "wallpaper_${MAX_SAVED_WALLPAPERS + 1}.jpg"))
        assertEquals(names, addSavedWallpaper(names, names.first()))
        assertEquals(
            names,
            addSavedWallpaper(names.dropLast(1), names.last()),
        )
    }

    @Test
    fun removingActiveWallpaperFallsBackToNone() {
        val state = applyWallpaperRemoval("a.jpg|b.jpg", "a.jpg", "a.jpg")
        assertEquals(listOf("b.jpg"), state.names)
        assertEquals("", state.active)

        val legacyState = applyWallpaperRemoval(null, "legacy.jpg", "legacy.jpg")
        assertEquals(emptyList<String>(), legacyState.names)
        assertEquals("", legacyState.active)
    }

    @Test
    fun removingInactiveWallpaperKeepsActiveSelection() {
        val state = applyWallpaperRemoval("a.jpg|b.jpg", "a.jpg", "b.jpg")
        assertEquals(listOf("a.jpg"), state.names)
        assertEquals("a.jpg", state.active)
    }
}
