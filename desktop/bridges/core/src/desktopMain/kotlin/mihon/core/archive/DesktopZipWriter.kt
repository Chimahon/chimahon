package mihon.core.archive

import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.core.security.SecurityPreferences.EncryptionType
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.Closeable
import java.io.InputStream

/** Desktop replacement for the libarchive-backed writer. Same public API. */
class ZipWriter(
    val context: Context,
    file: UniFile,
    private val encrypt: Boolean = false,
) : Closeable {
    private val zip = ZipOutputStream(
        file.openOutputStream(),
        if (encrypt) CbzCrypto.getDecryptedPasswordCbz().decodeToString().toCharArray() else null,
        Charsets.UTF_8,
    )

    fun write(file: UniFile) {
        file.openInputStream().use { write(it, file.length(), file.name!!) }
    }

    fun write(fileData: ByteArray, fileName: String) {
        write(fileData.inputStream(), fileData.size.toLong(), fileName)
    }

    private fun write(input: InputStream, size: Long, name: String) {
        val parameters = ZipParameters().apply {
            fileNameInZip = name
            entrySize = size
            compressionMethod = CompressionMethod.STORE
            if (encrypt) {
                isEncryptFiles = true
                when (CbzCrypto.getEncryptionType()) {
                    EncryptionType.AES_256 -> aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                    EncryptionType.AES_128 -> aesKeyStrength = AesKeyStrength.KEY_STRENGTH_128
                    EncryptionType.ZIP_STANDARD -> encryptionMethod = EncryptionMethod.ZIP_STANDARD
                }
                if (encryptionMethod == EncryptionMethod.NONE) encryptionMethod = EncryptionMethod.AES
            }
        }
        zip.putNextEntry(parameters)
        input.copyTo(zip)
        zip.closeEntry()
    }

    override fun close() = zip.close()
}
