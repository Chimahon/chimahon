package eu.kanade.tachiyomi.ui.home

import eu.kanade.tachiyomi.ui.browse.BrowseViewMode
import eu.kanade.tachiyomi.ui.library.LibraryViewMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BrowseMediaModeTest {
    @Test
    fun mapsAllLibraryModesAndHandlesUnknownPreferences() {
        assertEquals(BrowseViewMode.Novels, browseModeForLibrary(LibraryViewMode.Novels.ordinal))
        assertEquals(BrowseViewMode.Anime, browseModeForLibrary(LibraryViewMode.Anime.ordinal))
        assertEquals(BrowseViewMode.Sources, browseModeForLibrary(LibraryViewMode.Manga.ordinal))
        assertEquals(BrowseViewMode.Sources, browseModeForLibrary(-1))
    }
}
