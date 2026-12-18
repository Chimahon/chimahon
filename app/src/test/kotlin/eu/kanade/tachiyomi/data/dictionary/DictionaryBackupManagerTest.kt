package eu.kanade.tachiyomi.data.dictionary

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DictionaryBackupManagerTest {

    private fun makeTempDir(): File {
        val dir = java.nio.file.Files.createTempDirectory("dict-test").toFile()
        dir.deleteOnExit()
        return dir
    }

    @Test
    fun `rejects backups with an unsupported format version`() {
        val plainZip = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry(DictionaryBackupManager.MANIFEST_NAME))
                zip.write("""{"format":99,"app":"test","exportedAt":0,"dictionaries":[]}""".toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()

        val result = DictionaryBackupManager.import(
            input = ByteArrayInputStream(plainZip),
            tempZip = File(makeTempDir().parentFile, "tmp.zip"),
            dictionariesDir = makeTempDir(),
        )

        (result as DictionaryBackupManager.ImportResult.Failure).message shouldBe
            "Unsupported backup format (99). Expected 1."
    }

    @Test
    fun `rejects a zip without a manifest`() {
        val plainZip = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("term/jmdict/hash.table"))
                zip.write("data".toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()

        val result = DictionaryBackupManager.import(
            input = ByteArrayInputStream(plainZip),
            tempZip = File(makeTempDir().parentFile, "tmp.zip"),
            dictionariesDir = makeTempDir(),
        )

        (result as DictionaryBackupManager.ImportResult.Failure).message shouldBe
            "No manifest.json found - not a dictionary backup"
    }
}
