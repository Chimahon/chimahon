package chimahon.novel.sync.ttu

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TtuDriveClientQueryEscapeTest {

    @Test
    fun `escapes backslashes before single quotes for Drive query literals`() {
        assertEquals("plain", "plain".driveQueryLiteral())
        assertEquals("""foo\'bar""", "foo'bar".driveQueryLiteral())
        assertEquals("""foo\\bar""", """foo\bar""".driveQueryLiteral())
        assertEquals("""foo\\\'bar""", """foo\'bar""".driveQueryLiteral())
    }
}
