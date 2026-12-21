package eu.kanade.tachiyomi.ui.dictionary

import java.nio.ByteBuffer
import kotlin.math.abs

/** Compare against the last invalidation, so slow motion accumulates even at high refresh rates. */
internal class FrameChanges {
    private var baseline = IntArray(48 * 80)
    private var current = IntArray(baseline.size)
    private var initialized = false

    var fingerprint = 0L
        private set

    fun reset() {
        initialized = false
    }

    fun update(buffer: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int): Boolean {
        var hash = 1L
        var differences = 0
        for (i in current.indices) {
            val y = (2 * (i / 48) + 1) * height / 160
            val x = (2 * (i % 48) + 1) * width / 96
            val offset = buffer.position() + y * rowStride + x * pixelStride
            val r = buffer.get(offset).toInt() and 255
            val g = buffer.get(offset + 1).toInt() and 255
            val b = buffer.get(offset + 2).toInt() and 255
            val value = (r + 2 * g + b) / 4
            hash = hash * 31 + value
            current[i] = value
            if (abs(baseline[i] - value) > 18) differences++
        }
        fingerprint = hash
        if (initialized && differences < 4) return false
        initialized = true
        val old = baseline
        baseline = current
        current = old
        return true
    }
}
