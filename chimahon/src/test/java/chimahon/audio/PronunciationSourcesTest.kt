package chimahon.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PronunciationSourcesTest {
    @Test
    fun defaultsFollowLanguageAndDoNotInventUnsupportedSites() {
        assertEquals(listOf("JapanesePod101", "Jisho.org"), PronunciationSources.defaults("ja-JP").map { it.name })
        assertEquals(listOf("Lingua Libre", "Wiktionary", "LanguagePod101"), PronunciationSources.defaults("fr").map { it.name })
        assertEquals(2, PronunciationSources.defaults("eo").size)
    }

    @Test
    fun resolvesExactEntryAndEscapesUserInput() {
        val jisho = PronunciationSources.defaults("ja").last()
        val urls = PronunciationSources.resolve(jisho, "犬", "いぬ") {
            """<audio id="audio_犬:いぬ"><source src="//example.org/a.mp3"></audio>"""
        }
        assertEquals(listOf("https://example.org/a.mp3"), urls)
        val wiki = PronunciationSources.defaults("fr")[1]
        assertEquals(listOf("https://upload.wikimedia.org/file.ogg"), PronunciationSources.resolve(wiki, "a/b", "") {
            check(it.url.queryParameter("gsrsearch")!!.contains("a\\/b"))
            """{"query":{"pages":[{"imageinfo":[{"url":"https://upload.wikimedia.org/file.ogg"}]}]}}"""
        })
    }
}
