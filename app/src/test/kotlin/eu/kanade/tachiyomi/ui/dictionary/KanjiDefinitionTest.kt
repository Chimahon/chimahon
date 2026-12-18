package eu.kanade.tachiyomi.ui.dictionary

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class KanjiDefinitionTest {
    @Test
    fun expandsLineBreaksAndParagraphs() {
        assertEquals("一\n二", decodeKanjiDefinition("""一\n二"""))
        assertEquals("一\n\n二", decodeKanjiDefinition("""一\n\n二"""))
        assertEquals("一\n\n二", decodeKanjiDefinition("""一\nln二"""))
        assertEquals("one\ntwo", decodeKanjiDefinition("""one\r\ntwo"""))
    }

    @Test
    fun preservesRealLineBreaksAndTextFollowingEscapes() {
        assertEquals("one\nline two\nlnx", decodeKanjiDefinition("one\nline two\\nlnx"))
        assertEquals("字\nline", decodeKanjiDefinition("""字\nline"""))
    }

    @Test
    fun consumesEscapedBackslashesOnlyOnce() {
        assertEquals("""C:\new""", decodeKanjiDefinition("""C:\\new"""))
        assertEquals("""\n""" + "\n", decodeKanjiDefinition("""\\n\n"""))
    }
}
