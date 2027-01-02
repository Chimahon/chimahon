package tachiyomi.core.common.util.system

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.util.system.ImageUtil.ImageType
import java.io.EOFException

class ImageDecoderSelectionTest {

    @Test
    fun `HEIF and AVIF require a payload and leave the source readable`() {
        for (type in listOf(ImageType.HEIF, ImageType.AVIF)) {
            val source = Buffer().writeInt(20).writeUtf8("ftyp${type.extension}").writeInt(0).writeUtf8("mif1")
            assertThrows(EOFException::class.java) { type.needsCustomDecoder(source) }
            source.writeInt(8).writeUtf8("meta")
            val original = source.snapshot()
            assertTrue(type.needsCustomDecoder(source))
            assertEquals(original, source.snapshot())
        }
    }

    @Test
    fun `raw JXL skips HEIF checks and common formats keep the platform decoder`() {
        assertTrue(ImageType.JXL.needsCustomDecoder(Buffer().writeShort(0xff0a)))
        for (type in listOf(ImageType.JPEG, ImageType.PNG, ImageType.WEBP, ImageType.GIF)) {
            assertFalse(type.needsCustomDecoder(Buffer()))
        }
    }
}
