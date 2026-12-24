package mihon.core.archive

import android.os.ParcelFileDescriptor
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import com.github.junrar.Archive as RarFile

/**
 * Desktop replacement for the libarchive-backed reader, whose native library
 * exists for Android only. Same public API; the format is detected by content.
 */
class ArchiveReader(pfd: ParcelFileDescriptor) : Closeable {
    private val archive = open(pfd.file)

    val archiveHashCode = pfd.hashCode()
    val entries: List<ArchiveEntry> = archive.entries
    val encrypted: Boolean = entries.any { it.isEncrypted }
    val wrongPassword: Boolean? = entries.find { it.isEncrypted }?.let(::isPasswordIncorrect)

    inline fun <T> useEntries(block: (Sequence<ArchiveEntry>) -> T): T = block(entries.asSequence())

    fun getInputStream(entryName: String): InputStream? {
        return if (entries.any { it.name == entryName }) archive.open(entryName) else null
    }

    private fun isPasswordIncorrect(entry: ArchiveEntry): Boolean = try {
        archive.open(entry.name).use { it.read() }
        false
    } catch (e: ZipException) {
        if (e.type != ZipException.Type.WRONG_PASSWORD) throw e
        true
    }

    override fun close() = archive.close()
}

private interface ArchiveFile : Closeable {
    val entries: List<ArchiveEntry>
    fun open(name: String): InputStream
}

private fun open(file: File): ArchiveFile {
    val signature = file.inputStream().use { it.readNBytes(4) }.toString(Charsets.ISO_8859_1)
    return when {
        signature == "Rar!" -> RarArchive(file)
        signature.startsWith("7z") -> SevenZipArchive(file)
        else -> ZipArchive(file)
    }
}

private class ZipArchive(file: File) : ArchiveFile {
    private val zip = ZipFile(file).apply { charset = Charsets.UTF_8 }
    override val entries = zip.fileHeaders.map { ArchiveEntry(it.fileName, !it.isDirectory, it.isEncrypted) }

    @Synchronized
    override fun open(name: String): InputStream {
        val header = zip.getFileHeader(name)
        if (header.isEncrypted) zip.setPassword(CbzCrypto.getDecryptedPasswordCbz().decodeToString().toCharArray())
        return zip.getInputStream(header)
    }

    override fun close() = zip.close()
}

private class RarArchive(file: File) : ArchiveFile {
    private val rar = RarFile(file)
    private val headers = rar.fileHeaders.associateBy { it.fileName.replace('\\', '/') }
    override val entries = headers.map { (name, header) -> ArchiveEntry(name, !header.isDirectory, false) }

    @Synchronized
    override fun open(name: String): InputStream {
        val bytes = ByteArrayOutputStream()
        rar.extractFile(headers.getValue(name), bytes)
        return bytes.toByteArray().inputStream()
    }

    override fun close() = rar.close()
}

private class SevenZipArchive(file: File) : ArchiveFile {
    private val sevenZip = SevenZFile.builder().setFile(file).get()
    private val headers = sevenZip.entries.associateBy { it.name }
    override val entries = headers.map { (name, header) -> ArchiveEntry(name, !header.isDirectory, false) }

    @Synchronized
    override fun open(name: String): InputStream =
        sevenZip.getInputStream(headers.getValue(name)).use { it.readBytes() }.inputStream()

    override fun close() = sevenZip.close()
}
