package eu.kanade.tachiyomi.ui.library

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.domain.library.model.LibrarySort

class MediaCharacterCountsTest {
    @Test
    fun unicodeAndUnknownTotals() {
        assertEquals(3, " 𤲾\n読　む".readingCharacters())
        val totals = listOf(null, 5L, 0L)
        assertEquals(listOf(0L, 5L, null), totals.sortedBy { it.sortCount(true) })
        assertEquals(listOf(5L, 0L, null), totals.sortedByDescending { it.sortCount(false) })
    }

    @Test
    fun survivesSavingCategoryAndGlobalPreferences() {
        val sort = LibrarySort(LibrarySort.Type.CharacterCount, LibrarySort.Direction.Ascending)
        assertEquals(sort, LibrarySort.valueOf(sort.flag))
        assertEquals(sort, LibrarySort.Serializer.deserialize(sort.serialize()))
    }
}
