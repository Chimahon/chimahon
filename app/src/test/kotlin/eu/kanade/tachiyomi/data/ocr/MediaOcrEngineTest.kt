package eu.kanade.tachiyomi.data.ocr

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MediaOcrEngineTest {
    @Test
    fun explicitReaderSourceWinsAndUnknownOverridesInheritGlobal() {
        assertEquals(OcrEngineType.PADDLE, resolveOcrEngine("paddle", "global"))
        assertEquals(OcrEngineType.LOCAL, resolveOcrEngine("local", "unknown"))
        assertEquals(OcrEngineType.CLOUD, resolveOcrEngine("paddle", "cloud"))
        assertEquals(OcrEngineType.PADDLE, resolveOcrEngine("cloud", "local", OcrEngineType.PADDLE))
        assertEquals(OcrMedia.entries.size, OcrMedia.entries.distinctBy { it.key }.size)
    }
}
