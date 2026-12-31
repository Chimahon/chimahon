package eu.kanade.tachiyomi.data.animedownload

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class VideoRangeTest {
    @Test
    fun `partial responses require all chunks`() {
        val first = videoRange(206, "bytes 0-999/5000", 1000, 0, null)
        assertEquals(5000L, first.total)
        assertFalse(first.isComplete(1000))
        val last = videoRange(206, "bytes 1000-4999/5000", -1, first.end, first.total)
        assertThrows(IOException::class.java) { last.isComplete(3500) }
        assertTrue(last.isComplete(5000))
    }

    @Test
    fun `bad partial responses never count as complete`() {
        for (header in listOf(null, "bytes 0-499/1000", "bytes 500-999/900", "bytes 500-999/1100", "bytes 500-555/*")) {
            assertThrows(IOException::class.java) { videoRange(206, header, 500, 500, 1000) }
        }
        assertThrows(IOException::class.java) { videoRange(206, "bytes 500-999/1000", 1, 500, 1000) }
        assertThrows(IOException::class.java) { videoRange(416, null, -1, 500, null) }
    }

    @Test
    fun `ignored range restarts at zero and requires nonempty output`() {
        val fresh = videoRange(200, null, 123, 500, 1000)
        assertEquals(0L, fresh.start)
        assertThrows(IOException::class.java) { fresh.isComplete(122) }
        assertTrue(fresh.isComplete(123))
        assertThrows(IOException::class.java) { videoRange(200, null, -1, 0, null).isComplete(0) }
        assertTrue(videoRange(200, null, -1, 0, null).isComplete(1))
    }
}
