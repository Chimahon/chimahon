package chimahon.dictionary

import chimahon.DictionaryPaths
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class DictionaryPathsTest {
    @Test
    fun `different directory revisions make identical path lists unequal so engine rebuilds`() {
        val before = DictionaryPaths(
            termPaths = listOf("/dicts/term/Jitendex"),
            revision = 1000L,
        )
        val after = DictionaryPaths(
            termPaths = listOf("/dicts/term/Jitendex"),
            revision = 2000L,
        )
        assertNotEquals(before, after)
        assertEquals(before, before.copy())
    }
}
