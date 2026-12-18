package mihon.core.archive

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ArchiveInputStreamTest {
    @Test
    fun `short decoder reads stay inside the requested slice`() {
        val scratch = ByteArray(16 * 1024) { 42 }
        val n = readArchiveBytes(scratch, 3, 4) { buffer ->
            while (buffer.hasRemaining()) buffer.put(1)
        }
        assertEquals(4, n)
        assertArrayEquals(ByteArray(scratch.size) { if (it in 3..6) 1 else 42 }, scratch)
    }

    @Test
    fun `short reads exclude the offset and no data means EOF`() {
        val data = ByteArray(10)
        assertEquals(1, readArchiveBytes(data, 4, 5) { it.put(9) })
        assertEquals(-1, readArchiveBytes(data, 4, 5) {})
    }

    @Test
    fun `empty reads validate the range without advancing the archive`() {
        val data = ByteArray(2)
        assertEquals(0, readArchiveBytes(data, 2, 0) { error("Unexpected read") })
        assertThrows(IndexOutOfBoundsException::class.java) { readArchiveBytes(data, 3, 0) {} }
    }
}
