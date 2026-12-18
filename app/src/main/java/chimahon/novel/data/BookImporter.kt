package chimahon.novel.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import chimahon.novel.data.epub.EpubParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.hippo.unifile.UniFile
import java.io.File
import java.util.zip.ZipFile

data class ImportResult(
    val metadata: BookMetadata? = null,
    val error: String? = null,
)

object BookImporter {

    private val publishMutex = Mutex()
    private const val TAG = "BookImporter"
    private const val MAX_DIM = 2048
    private const val MAX_PIXELS = 4_000_000L

    suspend fun importEpub(
        context: Context,
        uri: Uri,
        categoryIds: List<String>? = null,
        targetRoot: File? = null,
        targetRootUni: com.hippo.unifile.UniFile? = null,
        stableFolderId: String? = null,
    ): ImportResult = withContext(Dispatchers.IO) {
        // Temps are always cache-resident; success paths consume them
        // (rename/delete), so anything left in `finally` is failed-import
        // debris — never a book.
        var tempFile: File? = null
        var tempExtractDir: File? = null
        try {
            Log.d(TAG, "Starting import from URI: $uri")

            tempFile = File.createTempFile("import_", ".epub", context.cacheDir)
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile!!.outputStream().use { output -> input.copyTo(output) }
            } ?: return@withContext ImportResult(error = "Could not read file")

            Log.d(TAG, "Copied to temp: ${tempFile!!.absolutePath}, size: ${tempFile.length()}")

            try {
                ZipFile(tempFile).use { zip ->
                    val entries = zip.entries().asSequence().toList()
                    Log.d(TAG, "ZIP contains ${entries.size} entries")
                    if (entries.isEmpty()) {
                        return@withContext ImportResult(error = "File is empty")
                    }
                }
            } catch (e: Exception) {
                return@withContext ImportResult(error = "Not a valid EPUB file: ${e.message}")
            }

            // Extraction happens in cache first; the target is picked below
            // (UniFile-first, File fallback).
            tempExtractDir = File(context.cacheDir, "temp_extract_${java.util.UUID.randomUUID()}").canonicalFile
            tempExtractDir!!.mkdirs()

            extractZip(tempFile!!, tempExtractDir!!)

            // Non-null from here on; `finally` still guards the failure paths above.
            val workFile = tempFile!!
            val workDir = tempExtractDir!!

            val extractedBook = EpubParser.parse(workDir)
            val title = extractedBook.title ?: "Unknown"
            val author = extractedBook.author ?: ""

            // Normalize large images before the tree lands anywhere (both
            // targets below). Reader layout is applied at render time;
            // imported markup stays untouched.
            normaliseTree(workDir)

            publishMutex.withLock {
                if (stableFolderId != null) {
                    require(stableFolderId.matches(Regex("opds_[0-9a-f]{32}"))) { "Invalid book folder identity" }
                }
                val root = targetRoot ?: BookStorage.getBooksDirectory(context)
                if (targetRootUni == null) check(root.isDirectory || root.mkdirs())
                val base = BookStorage.sanitizeFileName(title)
                var id = stableFolderId ?: base
                // A sanitized title is not proof of identity. Reuse an identical
                // book, but preserve distinct editions and unknown files.
                if (stableFolderId == null) {
                    var suffix = 0
                    while (true) {
                        val dir = if (targetRootUni != null) {
                            targetRootUni.findFile(id)
                        } else {
                            File(root, id).takeIf { it.exists() }?.let { UniFile.fromFile(it) }
                        } ?: break
                        val files = dir.listFiles()
                        if (dir.isDirectory && files?.isEmpty() == true) break
                        val previous = files?.singleOrNull { it.name?.endsWith(".epub", true) == true }
                        if (previous != null && matchesEpub(workFile, previous)) {
                            return@withLock ImportResult(metadata = BookMetadata(
                                id = id, title = title, author = author, folder = id,
                                hash = id, lang = extractedBook.language, categoryIds = categoryIds.orEmpty(),
                            ))
                        }
                        id = "$base (${++suffix})"
                    }
                }
                importStableBook(
                    context, id, workFile, workDir, title, author,
                    extractedBook.language, categoryIds.orEmpty(), root, targetRootUni,
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Import failed", e)
            return@withContext ImportResult(error = "Import failed: ${e.message}")
        } finally {
            // Publication uses separate staging files, even on success.
            tempFile?.takeIf { it.exists() }?.delete()
            tempExtractDir?.takeIf { it.exists() }?.deleteRecursively()
        }
    }

    internal fun matchesEpub(epub: File, copy: UniFile): Boolean {
        if (epub.length() <= 0 || copy.length() != epub.length()) return false
        fun digest(stream: java.io.InputStream): ByteArray = stream.use {
            val hash = java.security.MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = it.read(buffer)
                if (read < 0) break
                hash.update(buffer, 0, read)
            }
            hash.digest()
        }
        return digest(epub.inputStream()).contentEquals(digest(copy.openInputStream()))
    }

    /** Keep the previous book recoverable until the staged copy is complete. */
    private fun importStableBook(
        context: Context,
        id: String,
        epub: File,
        extracted: File,
        title: String,
        author: String,
        language: String?,
        categories: List<String>,
        targetRoot: File?,
        publicRoot: com.hippo.unifile.UniFile?,
    ): ImportResult {
        val transaction = java.util.UUID.randomUUID().toString()
        if (publicRoot != null) {
            val directory = publicRoot.findFile(id)?.takeIf { it.isDirectory }
                ?: publicRoot.createDirectory(id) ?: error("Could not create book folder")
            val name = "$id.epub"
            val staged = directory.createFile("$transaction.part") ?: error("Could not stage book")
            val previous = directory.findFile(name)
            var backedUp = false
            var committed = false
            try {
                epub.inputStream().use { input ->
                    staged.openOutputStream()?.use { output -> input.copyTo(output) }
                        ?: error("Could not write EPUB")
                }
                check(matchesEpub(epub, staged)) { "Incomplete EPUB copy" }
                if (previous != null) {
                    check(previous.renameTo("$transaction.backup")) { "Could not preserve previous EPUB" }
                    backedUp = true
                }
                check(staged.renameTo(name)) { "Could not finish EPUB import" }
                check(matchesEpub(epub, checkNotNull(directory.findFile(name)))) { "Incomplete published EPUB" }
                committed = true
                if (backedUp) directory.findFile("$transaction.backup")?.delete()
                // Source timestamps can have low resolution; force a fresh extraction after replacement.
                File(chimahon.novel.source.LocalNovelFiles.extractedCacheDir(context, id), ".staged").delete()
            } catch (error: Throwable) {
                if (!committed && backedUp) {
                    val old = directory.findFile("$transaction.backup")
                    if (old != null) {
                        directory.findFile(name)?.delete()
                        check(old.renameTo(name)) { "Previous EPUB retained as $transaction.backup" }
                    }
                }
                throw error
            } finally {
                // After rename, the UniFile points to the final EPUB; delete only a remaining staging file.
                directory.findFile("$transaction.part")?.delete()
            }
        } else {
            val root = targetRoot ?: BookStorage.getBooksDirectory(context).apply { mkdirs() }
            val destination = File(root, id)
            val staged = File(root, ".$id.$transaction.part")
            val backup = File(root, ".$id.$transaction.backup")
            var backedUp = false
            var committed = false
            try {
                check(extracted.copyRecursively(staged, overwrite = false))
                check(epub.copyTo(File(staged, "$id.epub")).length() == epub.length())
                check(BookStorage.hasImportedBookContent(staged)) { "Incomplete extracted EPUB" }
                if (destination.exists()) {
                    check(destination.renameTo(backup)) { "Could not preserve previous book" }
                    backedUp = true
                }
                check(staged.renameTo(destination)) { "Could not finish EPUB import" }
                committed = true
            } finally {
                staged.deleteRecursively()
                if (!committed && backedUp) backup.renameTo(destination)
                if (committed) backup.deleteRecursively()
            }
        }
        return ImportResult(metadata = BookMetadata(
            id = id, title = title, author = author, folder = id,
            hash = id, lang = language, categoryIds = categories,
        ))
    }

    /**
     * Slip-safe EPUB extraction, shared by import and the extraction cache
     * (public books keep only the `.epub`; the cache is the readable copy).
     */
    fun extractZip(epubFile: File, destDir: File) {
        val canonicalDest = destDir.canonicalFile
        ZipFile(epubFile).use { zip ->
            zip.entries().asSequence().forEach { entry ->
                val file = File(canonicalDest, entry.name).canonicalFile
                if (!file.path.startsWith(canonicalDest.path + File.separator)) {
                    throw SecurityException("Unsafe zip entry: ${entry.name}")
                }
                if (entry.isDirectory) {
                    file.mkdirs()
                } else {
                    file.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        file.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
        }
    }

    /**
     * Downsample oversized images in place (shared by import and the
     * extraction cache — served images must never OOM the reader).
     */
    fun normaliseTree(root: File) {
        root.walkTopDown().forEach { file ->
            val ext = file.extension.lowercase()
            if (ext == "jpg" || ext == "jpeg" || ext == "png" || ext == "webp" || ext == "gif") {
                normaliseImageInPlace(file)
            }
        }
    }

    private fun normaliseImageInPlace(file: File) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)

            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) {
                Log.w(TAG, "normalise: could not read bounds for ${file.name} — skipping")
                return
            }

            val needsDownsample = w > MAX_DIM || h > MAX_DIM || (w.toLong() * h) > MAX_PIXELS
            if (!needsDownsample) return // small enough — leave it alone

            val sampleSize = calculateInSampleSize(w, h)
            Log.w(TAG, "normalise: ${file.name} ${w}x$h → 1:$sampleSize sample")

            val mimeType = bounds.outMimeType ?: ""
            val mightHaveAlpha = mimeType.contains("png", ignoreCase = true) ||
                mimeType.contains("gif", ignoreCase = true) ||
                mimeType.contains("webp", ignoreCase = true)

            val decodeOpts = BitmapFactory.Options().apply {
                inJustDecodeBounds = false
                inSampleSize = sampleSize
                inPreferredConfig = if (mightHaveAlpha) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
            }
            val bitmap: Bitmap? = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
            if (bitmap == null) {
                Log.e(TAG, "normalise: decode returned null for ${file.name} — skipping")
                return
            }

            try {
                val hasAlpha = bitmap.hasAlpha() && mightHaveAlpha

                @Suppress("DEPRECATION")
                val format: Bitmap.CompressFormat
                val quality: Int
                if (hasAlpha) {
                    // Lossless WebP to preserve transparency
                    format = if (android.os.Build.VERSION.SDK_INT >= 30) {
                        Bitmap.CompressFormat.WEBP_LOSSLESS
                    } else {
                        Bitmap.CompressFormat.WEBP
                    }
                    quality = 100
                } else {
                    // Lossy WebP — smallest file, no transparency needed
                    format = if (android.os.Build.VERSION.SDK_INT >= 30) {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    } else {
                        Bitmap.CompressFormat.WEBP
                    }
                    quality = 82
                }

                val tmp = File(file.parent, "${file.name}.norm.tmp")
                val ok = try {
                    tmp.outputStream().use { out -> bitmap.compress(format, quality, out) }
                } catch (e: Exception) {
                    Log.e(TAG, "normalise: compress failed for ${file.name}", e)
                    tmp.delete()
                    false
                }

                if (ok) {
                    if (!tmp.renameTo(file)) {
                        // renameTo can fail cross-device; fall back to copy + delete
                        tmp.inputStream().use { src -> file.outputStream().use { dst -> src.copyTo(dst) } }
                        tmp.delete()
                    }
                    Log.d(TAG, "normalise: ${file.name} compressed OK (alpha=$hasAlpha)")
                } else {
                    Log.e(TAG, "normalise: compress returned false for ${file.name} — keeping original")
                    tmp.delete()
                }
            } finally {
                bitmap.recycle()
            }
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "normalise: OOM on ${file.name} — keeping original", e)
        } catch (e: Exception) {
            Log.e(TAG, "normalise: unexpected error for ${file.name} — keeping original", e)
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int): Int {
        var inSampleSize = 1
        var w = width
        var h = height
        while (w > MAX_DIM || h > MAX_DIM || (w.toLong() * h) > MAX_PIXELS) {
            inSampleSize *= 2
            w = width / inSampleSize
            h = height / inSampleSize
        }
        return inSampleSize
    }
}
