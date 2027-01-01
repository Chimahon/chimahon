package chimahon.novel.audio

import chimahon.novel.data.readLimited
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

class SrtParserTest {
    @Test
    fun `cues retain word breaks and sort by time across irregular SRT blocks`() {
        val input = "\uFEFF2\r\n00:01:00,400 --> 00:01:02,6\r\n<i>明日</i>\r\n \r\n" +
            "1\n00:00:00.05 --> 00:00:02,500\nHello\nworld\n\n00:01:00,000 --> 00:00:59,000\nx"

        SrtParser.parse(input) shouldBe listOf(
            SrtLine(0, 50, 2500, "Hello world"),
            SrtLine(1, 60400, 62600, "明日"),
        )
    }

    @Test
    fun `HTML subtitle text matches rendered book text`() {
        val srt = "00:00:00,000 --> 00:00:02,000\nA &amp; B<br>C &#38; D <i>here</i>, 1 < 2"
        SrtParser.parse(srt).single().text shouldBe "A & B C & D here, 1 < 2"
    }

    @Test
    fun `chapter matching ignores typographic differences in dialogue`() {
        "「明日 は晴れ！」".audioMatchText() shouldBe "明日は晴れ"
    }

    @Test
    fun `a lookup picks the timed fragment containing the tapped character`() {
        val sentence = "「今日は、明日も晴れ！」"
        val lines = listOf(SrtLine(0, 0, 1000, "今日は"), SrtLine(1, 1000, 2000, "明日も晴れ"))
        val cues = CueIndex(lines)
        cues.cueAt(sentence, sentence.indexOf("明日"), 0) shouldBe lines[1]
        cues.cueAt(sentence, sentence.indexOf("今日"), 1) shouldBe lines[0]
        cues.cueAt("今日は、雨です。", 4, 0) shouldBe null
        cues.cueAt(sentence, sentence.indexOf("明日")) shouldBe lines[1]
        cues.cueAt("未収録", 0) shouldBe null
        cues.cueAt(sentence, -1, 0) shouldBe null
    }

    @Test
    fun `repeated dialogue resolves near playback but ambiguous fragments do not supply audio`() {
        val lines = List(3) { SrtLine(it, it * 1000L, (it + 1) * 1000L, "「何？」") }
        val cues = CueIndex(lines)
        cues.cueAt("何？", 0) shouldBe null
        cues.cueAt("何？", 0, 2) shouldBe lines[2]
        cues.cueAt("何、何だって？", 2, 0) shouldBe null
    }

    @Test
    fun `bounded reads accept the exact limit and stop between reads on cancellation`(): Unit = runBlocking {
        byteArrayOf(1, 2).inputStream().readLimited(2, "oversize").toList() shouldBe listOf<Byte>(1, 2)
        var reads = 0
        val worker = launch {
            val job = coroutineContext[Job]!!
            val input = object : java.io.InputStream() {
                override fun read() = error("Expected a buffered read")
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    reads++
                    job.cancel()
                    return 1
                }
            }
            input.readLimited(10, "oversize")
        }
        worker.join()
        reads shouldBe 1
        worker.isCancelled shouldBe true
    }

    @Test
    fun `unknown size stream is rejected after reaching the subtitle limit`() {
        val stream = object : java.io.InputStream() {
            var bytesRead = 0
            override fun read() = error("Expected a buffered read")
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                bytesRead += length
                return length
            }
        }
        org.junit.jupiter.api.assertThrows<IllegalArgumentException> { runBlocking { SrtParser.readText(stream) } }
        (stream.bytesRead <= SrtParser.MAX_BYTES + DEFAULT_BUFFER_SIZE) shouldBe true
    }
}
