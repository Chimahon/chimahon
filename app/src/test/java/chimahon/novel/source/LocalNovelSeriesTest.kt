package chimahon.novel.source

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class LocalNovelSeriesTest {
    @Test
    fun volumeNumbersAndParts() {
        val expected = listOf("v1.epub", "v1.5.epub", "Volume 02.epub", "Volume 10.epub", "Extras.epub")
        assertEquals(expected, expected.reversed().sortedBy(::volumeOrder))
        assertEquals(listOf("上.epub", "中.epub", "下.epub"), listOf("下.epub", "上.epub", "中.epub").sortedBy(::volumeOrder))
    }

    @Test
    fun matchingDisplayTitlesNeverShareVolumeKeys() {
        val first = volumeKey("root", "series", "v1.epub")
        assertNotEquals(first, volumeKey("root", "series", "v2.epub"))
        assertNotEquals(first, volumeKey("other", "series", "v1.epub"))
        assertNotEquals(first, volumeKey("root", "other", "v1.epub"))
    }
}
