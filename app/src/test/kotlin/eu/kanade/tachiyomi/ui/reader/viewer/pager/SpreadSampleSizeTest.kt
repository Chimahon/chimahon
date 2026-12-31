package eu.kanade.tachiyomi.ui.reader.viewer.pager

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SpreadSampleSizeTest {
    private val heap = 256L * 1024 * 1024

    @Test
    fun `ordinary spreads keep their full resolution`() {
        assertEquals(1, spreadSampleSize(1200, 1800, 1200, 1800, heap))
    }

    @Test
    fun `large spreads use a common power of two sample size`() {
        assertEquals(2, spreadSampleSize(2400, 3600, 2200, 3400, heap))
        assertEquals(4, spreadSampleSize(4000, 6000, 4000, 6000, heap))
    }

    @Test
    fun `very tall pages account for the empty area in the canvas`() {
        assertEquals(4, spreadSampleSize(1500, 2000, 500, 30000, heap))
    }
}
