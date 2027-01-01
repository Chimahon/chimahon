package chimahon.novel.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ListeningRegressionTest {
    private fun cues(vararg texts: String) = texts.mapIndexed { i, text ->
        SrtLine(i, i * 1000L, i * 1000L + 800, text)
    }

    // ASCII fixture so each glyph takes one source byte.
    private fun chapter(text: String) = ListeningChapter(
        text.flatMapIndexed { i, c -> listOf(c.code, i, i + 1, 0) }.toIntArray(),
    )

    @Test
    fun `a punctuation-only SRT cannot crash a tap between retained letters`() {
        val lines = SrtParser.parse("00:00:00,000 --> 00:00:01,000\n…")
        assertNull(chapter("A-B").find(CueIndex(lines), 0, 1..1, ahead = false, tapped = true))
    }

    @Test
    fun `a dictionary lookup prefers an exact sentence over a nearby substring match`() {
        val lines = cues("黒猫だ。", "猫だ。")
        assertEquals(lines[1], CueIndex(lines).cueAt("猫だ。", 0, activeIndex = 0))
    }

    @Test
    fun `an unrelated word containing the lookup does not supply an Anki clip`() {
        assertNull(CueIndex(cues("theatre")).cueAt("he!", 0))
    }

    @Test
    fun `automatic following skips a substring inside another word`() {
        val page = chapter("go! theatre he")
        val previous = page.locate(0, "go", "", "he", null, advancing = false)
        val tapped = page.find(CueIndex(cues("go", "he")), 0, 12..12, ahead = false, tapped = true)
        assertEquals(12..13, tapped?.source)
        assertEquals(tapped, page.locate(1, "he", "go", "", previous, advancing = true))
    }

    @Test
    fun `a missed cue retains a visible anchor and never replays earlier dialogue`() {
        val page = chapter("again end start again next")
        val anchor = requireNotNull(page.locate(3, "start", "end", "", null, false))
        assertNull(page.locate(4, "omitted", "", "", anchor, true))
        assertEquals(true, anchor.canAdvanceTo(5, 10..14))
        assertEquals(false, anchor.canAdvanceTo(5, 0..8))
        assertEquals(false, anchor.canAdvanceTo(2, 10..14))
        // Stronger context before the anchor must not wrap automatic playback.
        assertEquals(16..20, page.locate(5, "again", "", "end", anchor, true)?.source)
        assertNull(page.locate(6, "end", "", "", anchor, true))
    }

    @Test
    fun `exact repeats remain ambiguous without a known position`() {
        val lines = cues("go", "go now", "go")
        val index = CueIndex(lines)
        assertNull(index.cueAt("go.", 0))
        assertEquals(lines[2], index.cueAt("go.", 0, 2))
        assertEquals(lines[0], index.cueAt("go.", 0, 1))
    }

    @Test
    fun `word boundaries apply in both directions and allow a later standalone word`() {
        assertNull(CueIndex(cues("he")).cueAt("theatre", 1))
        assertNull(CueIndex(cues("дом")).cueAt("дома", 1))
        assertNull(CueIndex(cues("12")).cueAt("312", 2))
        assertNull(CueIndex(cues("μα")).cueAt("μαζί", 1))
        assertEquals(0, CueIndex(cues("theatre he")).cueAt("he", 1)?.index)
        assertEquals(0, CueIndex(cues("he")).cueAt("theatre he", 8)?.index)
        assertEquals(0, CueIndex(cues("明日")).cueAt("そして明日も", 3)?.index)
        assertEquals(7, AudioText("theatre, he").find("he"))
        assertNull(chapter("theatre").find(CueIndex(cues("t", "he", "atre")), 1, 1..1, false, true))
    }
}
