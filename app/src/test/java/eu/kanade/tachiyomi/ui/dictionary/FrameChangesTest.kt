package eu.kanade.tachiyomi.ui.dictionary

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FrameChangesTest {
    @Test
    fun keepsDirtyTilesAcrossCancelledSettles() {
        val changes = FrameChanges()
        assertTrue(changes.resetBaseline)
        changes.record(0xffffffffL)
        changes.settled()
        assertFalse(changes.record(42L shl 32))
        assertEquals(42L, changes.fingerprint)
        assertTrue(changes.record(1L shl 31))
        assertTrue(changes.record(1))
        assertEquals(Int.MIN_VALUE or 1, changes.dirty)
        changes.reset()
        assertEquals(-1, changes.dirty)
    }
}
