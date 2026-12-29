package chimahon.novel.audio

import chimahon.novel.data.epub.EpubBook
import chimahon.novel.data.epub.EpubSpine
import chimahon.novel.data.epub.SpineItem
import chimahon.novel.ui.reader.ReaderViewModel
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class ReaderAudioTextTest {
    @Test
    fun `play reuses voiced and silent chapters and invalidates changed text or subtitles`(): Unit = runBlocking {
        val pages = listOf("<p>begin.</p>", "<p>theatre!</p>", "<p>second!</p>")
        val book = EpubBook(spine = EpubSpine(items = pages.indices.map { SpineItem(it.toString()) }))
        assertSame(book.linearSpineItems, book.linearSpineItems)
        val reader = mockk<ReaderViewModel>()
        every { reader.document } returns book
        every { reader.cachedChapterHtml(any()) } answers { pages[firstArg<Int>()] }
        val matcher = ReaderAudioText(reader)
        val cues = CueIndex(listOf(SrtLine(0, 0, 100, "begin"), SrtLine(1, 100, 200, "second")))
        val aligned = matcher.bookCueText(cues)
        repeat(3) { matcher.nextVoicedChapter(0, aligned) shouldBe (2 to 1) }
        verify(exactly = 1) { reader.cachedChapterHtml(1) }
        verify(exactly = 1) { reader.cachedChapterHtml(2) }

        book.contentOverride[1] = "<p>second?</p>"
        matcher.nextVoicedChapter(0, aligned) shouldBe (1 to 1)
        val other = CueIndex(listOf(SrtLine(0, 0, 100, "theatre")))
        matcher.nextVoicedChapter(0, other) shouldBe null
        book.contentOverride.remove(1)
        matcher.nextVoicedChapter(0, other) shouldBe (1 to 0)
    }
}
