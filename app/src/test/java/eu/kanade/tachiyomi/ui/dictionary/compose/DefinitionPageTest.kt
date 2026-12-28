package eu.kanade.tachiyomi.ui.dictionary.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DefinitionPageTest {
    @Test
    fun onlyChangingEntriesResetsTheSense() {
        val page = DefinitionPage(0, 3)
        assertEquals(page, page.changeEntry(-1, 2))
        assertEquals(DefinitionPage(1), page.changeEntry(1, 2))
        assertEquals(page, page.changeEntry(1, 1))
    }
}
