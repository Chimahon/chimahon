package chimahon.novel.audio

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ListeningChapterTest {
    private fun cues(vararg text: String) = text.mapIndexed { index, value ->
        SrtLine(index, index * 100L, (index + 1) * 100L, value)
    }

    private fun chapter(vararg blocks: String): ListeningChapter {
        val chars = mutableListOf<Int>()
        var offset = 32
        for ((block, text) in blocks.withIndex()) {
            text.codePoints().forEach { cp ->
                val size = String(Character.toChars(cp)).toByteArray().size
                chars.addAll(listOf(cp, offset, offset + size, block))
                offset += size
            }
            offset += 8
        }
        return ListeningChapter(chars.toIntArray())
    }

    @Test
    fun `start from the visible line, including lines spanning a native page boundary`() {
        val chapter = chapter("今日は晴れ。", "そして明日。", "終わり。")
        val lines = cues("今日は晴れ", "そして明日", "終わり")
        chapter.find(lines, 2, 63..64, false)?.line shouldBe 1
        chapter.find(lines, 2, 63..64, true)?.line shouldBe 2
        chapter.find(lines, 0, 0..31, false) shouldBe null
        chapter.find(lines, 0, 32 until 32, true)?.line shouldBe 0
    }

    @Test
    fun `word boundaries survive inline layout and matching ignores punctuation`() {
        val chapter = chapter("theatre", "the stage", "𠮷野。")
        chapter.find(cues("the"), 0, 32..38, false) shouldBe null
        chapter.find(cues("atre"), 0, 32..38, false) shouldBe null
        chapter.find(cues("the"), 0, 46..48, false)?.source shouldBe 47..49
        chapter.locate(1, "「𠮷野」", "", "", null, false)?.source shouldBe 64..70
    }

    @Test
    fun `context disambiguates restored dialogue and forward narration does not wrap`() {
        val chapter = chapter("はい。", "それから", "はい。", "終わり。")
        val first = chapter.locate(0, "はい", "", "それから", null, false)!!
        val third = chapter.locate(2, "はい", "それから", "終わり", null, false)!!
        (third.source.first > first.source.first) shouldBe true
        chapter.locate(3, "それから", "", "", third, true) shouldBe null
        chapter.locate(1, "それから", "", "", third, false)?.line shouldBe 1
        chapter.find(cues("はい", "はい"), 0, 32..39, false) shouldBe null
    }
}
