package eu.kanade.tachiyomi.ui.library.novels

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AudiobookBufferTest {
    @Test
    fun onlyCapturesRecentAudioAndFreezesItAtLookup() {
        val buffer = AudiobookBuffer(rate = 2, seconds = 1)
        buffer.append(ByteArray(4), 4)
        assertNull(buffer.wav())
        buffer.append(byteArrayOf(1, 2, 3, 4), 4)
        val first = checkNotNull(buffer.wav())
        buffer.append(byteArrayOf(5, 6), 2)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), first.copyOfRange(44, 48))
        assertArrayEquals(byteArrayOf(3, 4, 5, 6), checkNotNull(buffer.wav()).copyOfRange(44, 48))
    }
}
