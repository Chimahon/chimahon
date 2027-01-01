package chimahon.novel.audio

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class BookCueTextTest {
    @Test
    fun `book spelling and punctuation follow the cue while unmatched and ambiguous lines fall back`() {
        val lines = listOf("始まる", "きょうは晴れ", "終わる", "はい", "続く", "未収録", "そう")
            .mapIndexed { i, text -> SrtLine(i, i * 1000L, (i + 1) * 1000L, text) }
        val book = BookCueText(CueIndex(lines))
        book.addChapter("<p>始まる。</p><p>今日は晴れ。</p><p>終わる！</p><p>「はい」『<ruby>続<rt>つづ</rt></ruby>く』</p>")
        book.addChapter("<p>そう。</p><p>そう？</p>")
        book.result() shouldBe mapOf(0 to "始まる。", 1 to "今日は晴れ。", 2 to "終わる！", 3 to "「はい」", 4 to "『続く』")
    }

    @Test
    fun `partial words and unrelated paragraphs do not replace subtitles`() {
        val lines = listOf("he", "When we left", "going east", "when we came")
            .mapIndexed { i, text -> SrtLine(i, i * 1000L, (i + 1) * 1000L, text) }
        val book = BookCueText(CueIndex(lines))
        book.addChapter("<p>the!</p><p>When we left.</p><p>Chapter 19</p><p>when we came.</p>")
        book.result() shouldBe mapOf(1 to "When we left.", 3 to "when we came.")
    }
}
