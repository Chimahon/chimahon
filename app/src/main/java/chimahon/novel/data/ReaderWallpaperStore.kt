package chimahon.novel.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

sealed interface WallpaperImportResult {
    data class Success(val fileName: String) : WallpaperImportResult
    data object TooLarge : WallpaperImportResult
    data object InvalidImage : WallpaperImportResult
    data object LimitReached : WallpaperImportResult
    data object Failed : WallpaperImportResult
}

data class WallpaperBatchImportResult(
    val importedCount: Int = 0,
    val tooLargeCount: Int = 0,
    val invalidCount: Int = 0,
    val limitReachedCount: Int = 0,
    val failureCount: Int = 0,
) {
    val totalCount: Int get() = importedCount + tooLargeCount + invalidCount + limitReachedCount + failureCount
    val errorCount: Int get() = totalCount - importedCount
}

/**
 * Stores the novel reader wallpaper in app-internal storage.
 *
 * A SAF/content URI can be revoked or point at a file the user later moves or
 * deletes, and absolute paths do not survive restore onto another device.
 * Copying the picked image into [Context.getFilesDir] and persisting a
 * relative file name keeps the wallpaper working across restarts and
 * restores. Each import gets a fresh name so Coil never serves a stale image
 * from its memory cache when the wallpaper is replaced.
 */
object ReaderWallpaperStore {
    private const val DIRECTORY = "reader_wallpapers"

    // Bounded copy: a picked image cannot exhaust internal storage. Larger
    // images are rejected with a clear result instead of failing mid-write.
    private const val MAX_BYTES = 32L * 1024L * 1024L
    // Bound the pixel count too, so Coil never has to decode an absurdly large
    // image on a low-memory device.
    private const val MAX_PIXELS = 64_000_000L

    private fun directory(context: Context): File = File(context.filesDir, DIRECTORY)

    private fun namespaceKey(namespace: String?): String {
        if (namespace.isNullOrEmpty()) return "default"
        return MessageDigest.getInstance("SHA-256")
            .digest(namespace.toByteArray(Charsets.UTF_8))
            .take(8)
            .joinToString("") { "%02x".format(it) }
    }

    private fun resolveFile(context: Context, storedName: String?): File? {
        if (storedName.isNullOrBlank()) return null
        // Only a plain file name created by this store is accepted. This also
        // rejects legacy content:// values and any path traversal.
        if (storedName.contains('/') || storedName.contains('\\') ||
            storedName == "." || storedName == ".."
        ) {
            return null
        }
        return File(directory(context), storedName)
    }

    fun uriFor(context: Context, storedName: String?): String {
        val file = resolveFile(context, storedName) ?: return ""
        return if (file.isFile && file.length() > 0L) Uri.fromFile(file).toString() else ""
    }

    suspend fun import(context: Context, namespace: String?, uri: Uri): WallpaperImportResult =
        withContext(Dispatchers.IO) {
            val dir = directory(context)
            if (!dir.exists() && !dir.mkdirs()) {
                return@withContext WallpaperImportResult.Failed
            }
            val pending = try {
                File.createTempFile("wallpaper_", ".tmp", dir)
            } catch (_: IOException) {
                return@withContext WallpaperImportResult.Failed
            }
            try {
                val input = try {
                    context.contentResolver.openInputStream(uri)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                } ?: return@withContext WallpaperImportResult.InvalidImage

                var tooLarge = false
                input.use { source ->
                    pending.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val read = source.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            total += read
                            if (total > MAX_BYTES) {
                                tooLarge = true
                                break
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
                if (tooLarge) return@withContext WallpaperImportResult.TooLarge
                if (pending.length() == 0L) return@withContext WallpaperImportResult.InvalidImage

                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                FileInputStream(pending).use { BitmapFactory.decodeStream(it, null, options) }
                val width = options.outWidth
                val height = options.outHeight
                if (width <= 0 || height <= 0) return@withContext WallpaperImportResult.InvalidImage
                if (width.toLong() * height.toLong() > MAX_PIXELS) {
                    return@withContext WallpaperImportResult.TooLarge
                }

                val extension = extensionFor(options.outMimeType)
                val fileName = "wallpaper_${namespaceKey(namespace)}_${UUID.randomUUID()}.$extension"
                val target = File(dir, fileName)
                try {
                    try {
                        Files.move(
                            pending.toPath(),
                            target.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE,
                        )
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(
                            pending.toPath(),
                            target.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                        )
                    }
                } catch (_: Exception) {
                    return@withContext WallpaperImportResult.Failed
                }
                WallpaperImportResult.Success(fileName)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                WallpaperImportResult.Failed
            } finally {
                if (pending.exists()) pending.delete()
            }
        }

    suspend fun delete(context: Context, storedName: String?) = withContext(NonCancellable + Dispatchers.IO) {
        val file = resolveFile(context, storedName) ?: return@withContext
        runCatching { file.delete() }
    }

    private fun extensionFor(mimeType: String?): String = when (mimeType?.lowercase()) {
        "image/jpeg", "image/jpg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/bmp", "image/x-ms-bmp" -> "bmp"
        "image/heic", "image/heif" -> "heic"
        "image/avif" -> "avif"
        else -> "img"
    }
}
