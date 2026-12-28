package eu.kanade.tachiyomi.ui.reader.viewer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RecursiveLanguageTest {
    @Test
    fun selectionUsesTargetLanguageRules() {
        assertEquals("café au lait", cleanRecursivePopupQuery(" café  au lait ", "fr-FR"))
        assertEquals("日本語", cleanRecursivePopupQuery(" 日本 語 ", "ja"))
        assertEquals("ice cream", cleanRecursivePopupQuery("ice   cream", "en"))
    }
}
