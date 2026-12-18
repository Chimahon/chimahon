package chimahon.ocr

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class MokuroPageTest {
    private val first = MokuroPage(imgPath = "A/11.jpg", imgWidth = 100, imgHeight = 200, blocks = emptyList())
    private val second = first.copy(imgPath = "A\\1.jpg")
    private val third = first.copy(imgPath = "B/1.jpg")
    private val volume = MokuroVolume(pages = listOf(first, second, third))

    @Test
    fun usesPageOrderWhenArchiveListingIsUnavailable() {
        assertSame(second, resolveMokuroPage(volume, emptyList(), 1))
        assertNull(resolveMokuroPage(volume, emptyList(), -1))
        assertNull(resolveMokuroPage(volume, emptyList(), 3))
    }

    @Test
    fun matchesWholeFilenamesAndPrefersTheCorrectFolder() {
        fun resolve(path: String) = resolveMokuroPage(volume, listOf(ImageFileInfo("1.jpg", path, "1")), 0)

        assertSame(second, resolve("A/1.jpg"))
        assertSame(third, resolve("B/1.jpg"))
        assertSame(third, resolve("volume/B/1.jpg"))
        assertSame(second, resolve("other/1.jpg"))
    }

    @Test
    fun readsFractionalFontSizesWithoutRequiringLibraryMetadata() {
        val parsed = requireNotNull(
            parseMokuro(
                """
                {"pages":[{"img_path":"1.jpg","img_width":100,"img_height":200,"blocks":[
                  {"box":[10,20,80,180],"font_size":18.6,"vertical":true,"lines":["こんにちは"]}
                ]}]}
                """.trimIndent(),
            ),
        )
        val page = parsed.pages.single()
        assertEquals(19, page.blocks.single().fontSize)
        val block = convertMokuroBlocks(page).single()
        assertEquals(listOf("こんにちは"), block.lines)
        assertEquals(0.1f, block.xmin)
        assertEquals(0.9f, block.ymax)
        assertEquals(parsed, parseMokuro(MokuroExporter.encode(parsed)))
    }

    @Test
    fun rejectsInvalidPageData() {
        assertNull(parseMokuro("""{"pages":[{}]}"""))
    }
}
