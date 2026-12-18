package eu.kanade.tachiyomi.ui.reader.setting

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StoredOcrTest {
    @Test
    fun automaticPrefersSidecarEvenWhenPageHasNoText() {
        val source = ReaderOcrSource.AUTOMATIC
        assertEquals("page", source.readStoredOcr({ "page" }, { error("read engine cache") }))
        assertEquals(emptyList<String>(), source.readStoredOcr({ emptyList<String>() }, { listOf("stale") }))
        assertEquals("generated", source.readStoredOcr({ null }, { "generated" }))
    }

    @Test
    fun explicitMokuroNeverReadsGeneratedOcr() {
        val source = ReaderOcrSource.MOKURO
        assertNull(source.readStoredOcr<String>({ null }, { error("read engine cache") }))
        assertEquals("sidecar", source.readStoredOcr({ "sidecar" }, { "generated" }))
    }

    @Test
    fun explicitEngineSkipsMokuro() {
        assertEquals("engine", ReaderOcrSource.PADDLE.readStoredOcr({ error("read sidecar") }, { "engine" }))
    }
}
