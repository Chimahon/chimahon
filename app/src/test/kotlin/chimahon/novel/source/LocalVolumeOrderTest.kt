package chimahon.novel.source

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LocalVolumeOrderTest {

    private fun sorted(vararg names: String): List<String> =
        names.toList().sortedWith(LocalVolumeOrder.comparator)

    @Test
    fun `natural numeric and decimal ordering`() {
        sorted(
            "Volume 10.epub",
            "Volume 2.epub",
            "Volume 1.5.epub",
            "Volume 1.epub",
        ) shouldBe listOf(
            "Volume 1.epub",
            "Volume 1.5.epub",
            "Volume 2.epub",
            "Volume 10.epub",
        )
    }

    @Test
    fun `prologue sorts before numbered volumes and extras sort after`() {
        sorted(
            "Extras.epub",
            "Volume 02.epub",
            "Prologue.epub",
            "Volume 01.epub",
            "Volume 01 Extra.epub",
        ) shouldBe listOf(
            "Prologue.epub",
            "Volume 01.epub",
            "Volume 02.epub",
            "Volume 01 Extra.epub",
            "Extras.epub",
        )
    }

    @Test
    fun `single number prefix sorts before multi-number range`() {
        sorted(
            "Volume 1 - 2.epub",
            "Volume 1.epub",
            "Volume 2.epub",
        ) shouldBe listOf(
            "Volume 1.epub",
            "Volume 1 - 2.epub",
            "Volume 2.epub",
        )
    }

    @Test
    fun `japanese part markers sort properly without misfiring on ordinary words`() {
        sorted(
            "物語 下.epub",
            "物語 上.epub",
            "物語 中.epub",
        ) shouldBe listOf(
            "物語 上.epub",
            "物語 中.epub",
            "物語 下.epub",
        )

        sorted(
            "地下迷宮 2.epub",
            "中国の歴史 1.epub",
            "Extraordinary 3.epub",
        ) shouldBe listOf(
            "中国の歴史 1.epub",
            "地下迷宮 2.epub",
            "Extraordinary 3.epub",
        )
    }

    @Test
    fun `epub extension stripping is case-insensitive`() {
        LocalVolumeOrder.stripEpubExtension("Volume 01.EPUB") shouldBe "Volume 01"
        LocalVolumeOrder.stripEpubExtension("Volume 02.Epub") shouldBe "Volume 02"
        LocalVolumeOrder.stripEpubExtension("Volume 03.epub") shouldBe "Volume 03"
    }
}
