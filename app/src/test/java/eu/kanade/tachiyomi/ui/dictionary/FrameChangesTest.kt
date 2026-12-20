package eu.kanade.tachiyomi.ui.dictionary

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer

class FrameChangesTest {
    @Test
    fun ignoresPaddingAndNoiseButAccumulatesSmallChanges() {
        val changes = FrameChanges()
        val stride = 48 * 4 + 16
        val pixels = ByteBuffer.allocate(stride * 80)
        fun update() = changes.update(pixels, 48, 80, stride, 4)
        assertTrue(update())
        assertFalse(update())
        repeat(80) { pixels.put(it * stride + 48 * 4, -1) }
        assertFalse(update())
        repeat(4) { pixels.put(it * 4 + 1, 24) }
        assertFalse(update())
        repeat(4) { pixels.put(it * 4 + 1, 48) }
        assertTrue(update())
        assertFalse(update())
        changes.reset()
        assertTrue(update())
    }
}
