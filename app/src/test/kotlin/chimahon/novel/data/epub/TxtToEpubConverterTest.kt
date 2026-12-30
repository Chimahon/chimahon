package chimahon.novel.data.epub

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files

class TxtToEpubConverterTest {

    @Test
    fun parsesChineseStandardWithMetadataAndPreamble() {
        val sample = """
            《测试小说》作者：测试作者

            文案
            这是一个简介。

            第1章 初入门内
            　　第一段正文。
            　　“第2章 不应该被识别。”
            第2章 铁门和钥匙
            　　第二章正文。
            第3章 番外（一）结束
            　　番外正文。
        """.trimIndent()

        val parsed = TxtToEpubConverter.parse(sample, fallbackTitle = "fallback")
        assertEquals("测试小说", parsed.title)
        assertEquals("测试作者", parsed.author)
        assertEquals("zh", parsed.language)
        assertEquals("cjk", parsed.ruleName)
        assertEquals(
            listOf("简介", "第1章 初入门内", "第2章 铁门和钥匙", "第3章 番外（一）结束"),
            parsed.chapters.map { it.title },
        )
    }

    @Test
    fun parsesDecoratedCjkHeadings() {
        val sample = """
            【第1章 开始】
            正文一。
            正文 第2章 继续
            正文二。
            ☆、第3章 完结
            正文三。
        """.trimIndent()

        val parsed = TxtToEpubConverter.parse(sample, fallbackTitle = "Decorated")
        assertEquals("cjk", parsed.ruleName)
        assertEquals(
            listOf("第1章 开始", "第2章 继续", "第3章 完结"),
            parsed.chapters.map { it.title },
        )
    }

    @Test
    fun parsesJapaneseNarouAndAozoraHeadings() {
        val narou = """
            プロローグ
            静かな夜だった。
            第１話：異世界への扉
            彼は目覚めた。
            第2話 冒険の始まり
            旅が始まった。
            幕間
            一方その頃。
        """.trimIndent()

        val parsedNarou = TxtToEpubConverter.parse(narou, fallbackTitle = "Narou")
        assertEquals("cjk", parsedNarou.ruleName)
        assertEquals("ja", parsedNarou.language)
        assertEquals(
            listOf("プロローグ", "第１話：異世界への扉", "第2話 冒険の始まり", "幕間"),
            parsedNarou.chapters.map { it.title },
        )

        val aozora = """
            ［＃２字下げ］上 先生と私［＃「上 先生と私」は大見出し］
            ［＃５字下げ］一［＃「一」は中見出し］
            私《わたくし》はその人を常に先生と呼んでいた。
            ［＃５字下げ］二［＃「二」は中見出し］
            次の段落。
        """.trimIndent()

        val parsedAozora = TxtToEpubConverter.parse(aozora, fallbackTitle = "Kokoro")
        assertEquals("aozora", parsedAozora.ruleName)
        assertEquals(listOf("上 先生と私", "一", "二"), parsedAozora.chapters.map { it.title })
    }

    @Test
    fun parsesKoreanEnglishMarkdownAndNumericFallbacks() {
        val ko = """
            프롤로그
            시작하는 이야기입니다.
            제 1 화 - 만남 (1)
            그는 문을 열었다.
            2화 위기
            어두운 밤이었다.
        """.trimIndent()
        val parsedKo = TxtToEpubConverter.parse(ko, fallbackTitle = "KO")
        assertEquals("korean", parsedKo.ruleName)
        assertEquals("ko", parsedKo.language)
        assertEquals(listOf("프롤로그", "제 1 화 - 만남 (1)", "2화 위기"), parsedKo.chapters.map { it.title })

        val en = """
            Prologue
            Once upon a time.
            Chapter 1: The Door
            He opened the door.
            Chapter 2 - Inside
            It was cold.
        """.trimIndent()
        val parsedEn = TxtToEpubConverter.parse(en, fallbackTitle = "EN")
        assertEquals("english", parsedEn.ruleName)
        assertEquals(listOf("Prologue", "Chapter 1: The Door", "Chapter 2 - Inside"), parsedEn.chapters.map { it.title })

        val md = """
            # First Part
            Alpha text.
            ## Second Part
            Beta text.
        """.trimIndent()
        val parsedMd = TxtToEpubConverter.parse(md, fallbackTitle = "MD")
        assertEquals("markdown", parsedMd.ruleName)
        assertEquals(listOf("First Part", "Second Part"), parsedMd.chapters.map { it.title })

        val numeric = """
            001. Dawn
            Morning arrived.
            002. Dusk
            Evening fell.
            003. Night
            Stars appeared.
        """.trimIndent()
        val parsedNum = TxtToEpubConverter.parse(numeric, fallbackTitle = "NUM")
        assertEquals("numeric", parsedNum.ruleName)
        assertEquals(listOf("001. Dawn", "002. Dusk", "003. Night"), parsedNum.chapters.map { it.title })
    }

    @Test
    fun fallsBackToSingleChapterAndAvoidsProseFalsePositives() {
        val prose = """
            Just a short story without any headings.
            He wondered about第1章 in the middle of a sentence.
            第1章这只是一个很长的普通句子，不应该被识别为章节标题。
            "Chapter 1" she said loudly.
        """.trimIndent()
        val parsed = TxtToEpubConverter.parse(prose, fallbackTitle = "Short Story")
        assertEquals("single", parsed.ruleName)
        assertEquals(1, parsed.chapters.size)
        assertEquals("Short Story", parsed.chapters.first().title)
    }

    @Test
    fun decodesBomAndShiftJis() {
        val text = "第1話 テスト\nこんにちは世界。"
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8)
        assertEquals(text, TxtToEpubConverter.decodeText(utf8Bom))

        val utf16LeBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        assertEquals(text, TxtToEpubConverter.decodeText(utf16LeBom))

        val sjis = text.toByteArray(Charset.forName("Shift_JIS"))
        assertEquals(text, TxtToEpubConverter.decodeText(sjis))

        assertTrue(TxtToEpubConverter.isLikelyText("novel.txt", "application/octet-stream"))
        assertTrue(TxtToEpubConverter.isLikelyText("novel", "text/plain; charset=utf-8"))
        assertFalse(TxtToEpubConverter.isLikelyText("book.epub", "application/epub+zip"))
    }

    @Test
    fun convertsGeneratedEpubThatEpubParserReads() {
        val tmpDir = Files.createTempDirectory("txt_epub_test").toFile()
        try {
            val outEpub = File(tmpDir, "out.epub")
            val content = "《Test Book》作者：Alice\n\nChapter 1: Hello\nHello & <World>!"
            TxtToEpubConverter.convertToEpub(content.toByteArray(Charsets.UTF_8), "fallback", outEpub)

            val book = EpubParser.parse(outEpub)
            assertEquals("Test Book", book.title)
            assertEquals("Alice", book.author)
            assertEquals(1, book.spine.items.size)
            assertEquals("Chapter 1: Hello", book.tableOfContents.first().label)
            val xhtml = EpubParser().parseChapter(book, 0)
            assertNotNull(xhtml)
            assertTrue(xhtml!!.contains("Hello &amp; &lt;World&gt;!"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
