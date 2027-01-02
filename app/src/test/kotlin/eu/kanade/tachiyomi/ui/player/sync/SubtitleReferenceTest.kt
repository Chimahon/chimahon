package eu.kanade.tachiyomi.ui.player.sync

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SubtitleReferenceTest {
    private val target = SyncTrack(9, "dialogue.srt", filename = "/tmp/dialogue.srt")

    @Test
    fun skipPartialAndExternalTracksWithoutChangingStreamNumbers() {
        val tracks = listOf(
            target,
            SyncTrack(1, "English Signs & Songs", default = true),
            SyncTrack(2, "English", forced = true),
            SyncTrack(3, "English", codec = "hdmv_pgs_subtitle"),
            SyncTrack(4, "English_Signs"),
            SyncTrack(5, "English", filename = "/another.srt"),
            SyncTrack(6, "Japanese"),
            SyncTrack(7, "Full Dialogue", "eng", ffIndex = 13),
        )
        val refs = subtitleReferences(tracks, emptyList(), target)
        assertEquals(listOf(7, 6), refs.map { it.track.id })
        assertEquals(listOf("0:13", "0:s:4"), refs.map { it.map })
    }

    @Test
    fun extensionSidecarsAreEligibleButCannotReferenceThemselves() {
        val video = listOf("https://cdn/forced.vtt" to "Forced", "https://cdn/en.vtt" to "English")
        val refs = subtitleReferences(listOf(target), video, target)
        assertEquals("https://cdn/en.vtt", refs.single().track.filename)
        assertEquals("0:s:0", refs.single().map)
        assertTrue(subtitleReferences(emptyList(), video, target.copy(filename = "https://cdn/en.vtt")).isEmpty())
    }

    @Test
    fun ffmpegGetsStreamHeadersHlsOptionsAndLiteralArgumentsOnlyWhereNeeded() {
        val headers = listOf("Referer" to "https://source/a", "User-Agent" to "Test UA", "X" to "bad\nheader")
        fun args(input: String, force: Boolean = false) =
            subtitleExtractionArgs(input, "0:3", "out.srt", headers, force, "cert.pem").toList()
        val local = args("/path with spaces/a.mkv")
        assertFalse("-headers" in local)
        assertFalse("-rw_timeout" in local)
        assertEquals("/path with spaces/a.mkv", local[local.indexOf("-i") + 1])
        val stream = args("https://source/a.m3u8?sig=abc")
        assertTrue("-allowed_extensions" in stream)
        assertTrue("-ca_file" in stream)
        assertEquals("Referer: https://source/a\r\nUser-Agent: Test UA\r\n", stream[stream.indexOf("-headers") + 1])
        assertEquals("0:3", stream[stream.indexOf("-map") + 1])
        assertFalse("-allowed_extensions" in args("http://127.0.0.1:12345/movie.mkv"))
        assertTrue("-force_mpegts" in args("http://localhost/playlist", force = true))
    }
}
