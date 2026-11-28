package chimahon.novel.data.epub

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class DirectoryExtractorTest {

    @Test
    fun `reads contained files and rejects path traversal outside directory`(@TempDir tempDir: File) {
        val outsideFile = File(tempDir, "secret.txt").apply { writeText("outside") }
        val bookDir = File(tempDir, "book").apply { mkdirs() }
        val chapterFile = File(bookDir, "OEBPS/ch1.xhtml").apply {
            parentFile?.mkdirs()
            writeText("<p>inside</p>")
        }

        val extractor = DirectoryExtractor(bookDir)

        assertEquals(chapterFile.readText(), extractor.getFileContent("OEBPS/ch1.xhtml"))
        assertEquals(
            chapterFile.readText(),
            extractor.getFileStream("OEBPS/ch1.xhtml")?.bufferedReader()?.use { it.readText() },
        )

        assertEquals("outside", outsideFile.readText())
        assertNull(extractor.getFileContent("../secret.txt"))
        assertNull(extractor.getFileStream("../secret.txt"))
        assertNull(extractor.getFileContent("OEBPS/../../secret.txt"))
        assertNull(extractor.getFileStream("OEBPS/../../secret.txt"))
    }
}
