package eu.kanade.tachiyomi.ui.library.novels

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Rolling mono PCM16 buffer. Snapshot ends at lookup time, even if the card is mined later. */
internal class AudiobookBuffer(private val rate: Int, seconds: Int) {
    private val bytes = ByteArray(rate * seconds * 2)
    private var cursor = 0
    private var size = 0

    @Synchronized
    fun append(input: ByteArray, length: Int) {
        require(length in 0..input.size && length % 2 == 0)
        var offset = (length - bytes.size).coerceAtLeast(0)
        while (offset < length) {
            val chunk = minOf(length - offset, bytes.size - cursor)
            input.copyInto(bytes, cursor, offset, offset + chunk)
            cursor = (cursor + chunk) % bytes.size
            size = minOf(size + chunk, bytes.size)
            offset += chunk
        }
    }

    @Synchronized
    fun wav(): ByteArray? {
        if (size == 0) return null
        val out = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
        out.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        out.put("data".toByteArray()).putInt(size)
        val start = (cursor + bytes.size - size) % bytes.size
        val first = minOf(bytes.size - start, size)
        out.put(bytes, start, first).put(bytes, 0, size - first)
        return out.array().takeIf { data -> (44 until data.size).any { data[it] != 0.toByte() } }
    }
}
