package chimahon.dictionary

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RevisionComparatorTest {
    @Test
    fun `numeric components can exceed long range`() {
        assertTrue(hasNewerRevision("2.99999999999999999999", "2.100000000000000000000"))
        assertFalse(hasNewerRevision("20261218120000", "20261218115959"))
        assertFalse(hasNewerRevision("01.02", "1.2"))
    }
}
