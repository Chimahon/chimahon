package mihon.core.archive

import android.app.Application
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import tachiyomi.core.common.util.system.ImageUtil
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Desktop replacement for the Android Keystore-backed CbzCrypto leaf.
 * Same public API and archive-cover detection; credentials are encrypted with
 * AES/CBC using a per-installation key stored under the app files dir.
 */
object CbzCrypto {
    const val DATABASE_NAME = "tachiyomiEncrypted.db"
    private const val DEFAULT_COVER_NAME = "cover.jpg"
    private const val CRYPTO_SETTINGS = "AES/CBC/PKCS5Padding"
    private const val IV_SIZE = 16

    private val securityPreferences: SecurityPreferences by injectLazy()

    private val secretKey: SecretKey by lazy {
        val app = Injekt.get<Application>()
        val keyFile = File(app.filesDir, "cbz_crypto.key")
        val bytes = if (keyFile.isFile) {
            keyFile.readBytes()
        } else {
            ByteArray(32).also { SecureRandom().nextBytes(it) }.also {
                keyFile.parentFile?.mkdirs()
                keyFile.writeBytes(it)
            }
        }
        SecretKeySpec(bytes, "AES")
    }

    private fun encrypt(password: ByteArray, alias: String): String {
        val cipher = Cipher.getInstance(CRYPTO_SETTINGS)
        val iv = ByteArray(IV_SIZE).also { SecureRandom().nextBytes(it) }
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, IvParameterSpec(iv))
        val encrypted = cipher.doFinal(password)
        return Base64.getEncoder().encodeToString(iv + encrypted)
    }

    private fun decrypt(encryptedPassword: String, alias: String): ByteArray {
        val raw = Base64.getDecoder().decode(encryptedPassword)
        val iv = raw.copyOfRange(0, IV_SIZE)
        val cipher = Cipher.getInstance(CRYPTO_SETTINGS)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, IvParameterSpec(iv))
        return cipher.doFinal(raw, IV_SIZE, raw.size - IV_SIZE)
    }

    fun deleteKeyCbz() {
        val app = Injekt.get<Application>()
        File(app.filesDir, "cbz_crypto.key").delete()
    }

    fun encryptCbz(password: String): String = encrypt(password.toByteArray(), "cbzPw")

    fun getDecryptedPasswordCbz(): ByteArray {
        val encryptedPassword = securityPreferences.cbzPassword().get()
        if (encryptedPassword.isBlank()) error("This archive is encrypted please set a password")
        return decrypt(encryptedPassword, "cbzPw")
    }

    private fun generateAndEncryptSqlPw() {
        val charPool = ('a'..'z') + ('A'..'Z') + ('0'..'9')
        val password = List(32) { charPool[SecureRandom().nextInt(charPool.size)] }.joinToString("")
        securityPreferences.sqlPassword().set(encrypt(password.toByteArray(), "sqlPw"))
    }

    fun getDecryptedPasswordSql(): ByteArray {
        if (securityPreferences.sqlPassword().get().isBlank()) generateAndEncryptSqlPw()
        return decrypt(securityPreferences.sqlPassword().get(), "sqlPw")
    }

    fun isPasswordSet(): Boolean = securityPreferences.cbzPassword().get().isNotEmpty()

    fun isPasswordSetState(scope: CoroutineScope): StateFlow<Boolean> {
        return securityPreferences.cbzPassword().changes()
            .map { it.isNotEmpty() }
            .stateIn(scope, SharingStarted.Eagerly, false)
    }

    fun getPasswordProtectDlPref(): Boolean = securityPreferences.passwordProtectDownloads().get()

    fun createComicInfoPadding(): String? {
        if (!getPasswordProtectDlPref()) return null
        val charPool = ('a'..'z') + ('A'..'Z') + ('0'..'9')
        return List(SecureRandom().nextInt(100) + 42) { charPool.random() }.joinToString("")
    }

    fun getPreferredEncryptionAlgo(): ByteArray =
        when (securityPreferences.encryptionType().get()) {
            SecurityPreferences.EncryptionType.AES_256 -> "zip:encryption=aes256".toByteArray()
            SecurityPreferences.EncryptionType.AES_128 -> "zip:encryption=aes128".toByteArray()
            SecurityPreferences.EncryptionType.ZIP_STANDARD -> "zip:encryption=zipcrypt".toByteArray()
        }

    fun detectCoverImageArchive(stream: InputStream): Boolean {
        val bytes = ByteArray(128)
        if (stream.markSupported()) {
            stream.mark(bytes.size)
            stream.read(bytes, 0, bytes.size)
            stream.reset()
        } else {
            stream.read(bytes, 0, bytes.size)
        }
        return String(bytes).contains(DEFAULT_COVER_NAME, ignoreCase = true)
    }

    fun ArchiveReader.getCoverStream(): BufferedInputStream? {
        this.getInputStream(DEFAULT_COVER_NAME)?.let { stream ->
            if (ImageUtil.isImage(DEFAULT_COVER_NAME) { stream }) {
                return this.getInputStream(DEFAULT_COVER_NAME)?.buffered()
            }
        }
        return null
    }

    fun clear() {
    }
}
