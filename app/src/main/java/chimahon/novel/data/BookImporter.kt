package chimahon.novel.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import chimahon.novel.data.epub.EpubParser
import chimahon.novel.source.LocalNovelFiles
import chimahon.novel.source.isAudioOrSubtitleFile
import chimahon.novel.source.recoverOverwrites
import chimahon.novel.source.userAttachments
import com.hippo.unifile.UniFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

data class ImportResult(
    val metadata: BookMetadata? = null,
    val error: String? = null,
)

object BookImporter {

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

            tempFile = File(context.cacheDir, "import_${System.currentTimeMillis()}.epub")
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
            tempExtractDir = File(context.cacheDir, "temp_extract_${System.currentTimeMillis()}").canonicalFile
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

            if (stableFolderId != null) {
                require(stableFolderId.matches(Regex("opds_[0-9a-f]{32}"))) { "Invalid book folder identity" }
                return@withContext LocalNovelFiles.mutationLock.withLock {
                    importStableBook(
                        context, stableFolderId, workFile, workDir, title, author,
                        extractedBook.language, categoryIds.orEmpty(), targetRoot, targetRootUni,
                    )
                }
            }

            // UniFile-first: one copy path for file and tree schemes alike.
            // Public holds the EPUB and optional attachments (extraction lives in the
            // private cache); cover stays null here and resolves from the
            // EPUB at read time.
            if (targetRootUni != null) {
                val uniDir = LocalNovelFiles.uniqueTitleDirUni(
                    targetRootUni, title,
                ) ?: return@withContext ImportResult(error = "Could not create book folder")
                val dirName = uniDir.name ?: title
                LocalNovelFiles.mutationLock.withLock {
                    if (!importPublicEpub(uniDir, "$dirName.epub", workFile, context)) {
                        return@withContext ImportResult(error = "Could not write EPUB file")
                    }
                }
                invalidateExtraction(context, dirName)
                return@withContext ImportResult(
                    metadata = BookMetadata(
                        id = dirName,
                        title = title,
                        author = author,
                        cover = null,
                        folder = dirName,
                        lastAccess = System.currentTimeMillis(),
                        dateAdded = System.currentTimeMillis(),
                        hash = dirName,
                        lang = extractedBook.language,
                        categoryIds = categoryIds.orEmpty(),
                    ),
                )
            }

            // File fallback: explicit root wins, else the private dir.
            // Books live in title folders (manga local mirror): the folder is
            // the identity.
            val booksDir = BookStorage.getBooksDirectory(context).apply { mkdirs() }
            Log.d(TAG, "Books directory: ${booksDir.absolutePath}")
            val root = targetRoot?.takeIf { it.isDirectory || it.mkdirs() } ?: booksDir
            val bookDir = BookStorage.uniqueTitleDir(root, title)

            Log.d(TAG, "Import folder: ${bookDir.absolutePath} ($title | $author)")

            LocalNovelFiles.mutationLock.withLock { replaceLocalBook(bookDir, workDir, workFile) }

            Log.d(TAG, "Extracted to: ${bookDir.absolutePath}")
            val extractedFiles = bookDir.walkTopDown().take(20).map { it.relativeTo(bookDir).path }.toList()
            Log.d(TAG, "Extracted files (first 20): $extractedFiles")

            Log.d(TAG, "Finalized to: ${bookDir.absolutePath}")

            val coverAbsPath = extractedBook.coverPath?.let { File(bookDir, it).absolutePath }

            Log.d(TAG, "Parsed EPUB: title=$title, contentDir=${extractedBook.contentDirectory}, chapters=${extractedBook.spine.items.size}")

            // Transient descriptor for the caller (registration builds the DB
            // row; nothing is written to disk as JSON anymore).
            val metadata = BookMetadata(
                id = bookDir.name,
                title = title,
                author = author,
                cover = coverAbsPath,
                folder = bookDir.name,
                lastAccess = System.currentTimeMillis(),
                dateAdded = System.currentTimeMillis(),
                hash = bookDir.name,
                lang = extractedBook.language,
                categoryIds = categoryIds.orEmpty(),
            )

            return@withContext ImportResult(metadata = metadata)
        } catch (e: Exception) {
            Log.e(TAG, "Import failed", e)
            return@withContext ImportResult(error = "Import failed: ${e.message}")
        } finally {
            // Success paths consume their temps (rename/delete + nulled vars);
            // whatever remains is failed-import debris in cache — drop it.
            tempFile?.takeIf { it.exists() }?.delete()
            tempExtractDir?.takeIf { it.exists() }?.deleteRecursively()
        }
    }

    private fun invalidateExtraction(context: Context, id: String) {
        // A readable extracted directory can be returned directly, without checking its marker.
        val cache = LocalNovelFiles.extractedCacheDir(context, id)
        check(!cache.exists() || cache.deleteRecursively()) { "Could not clear cached EPUB" }
    }

    /** OPDS-only replacement: validate and stage first; never delete the previous book on failure. */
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
        if (publicRoot != null) {
            val directory = publicRoot.findFile(id)?.takeIf { it.isDirectory }
                ?: publicRoot.createDirectory(id) ?: error("Could not create book folder")
            replaceCatalogEpub(directory, id, epub)
            invalidateExtraction(context, id)
        } else {
            val root = targetRoot ?: BookStorage.getBooksDirectory(context).apply { mkdirs() }
            val destination = File(root, id)
            replaceStagedBook(destination, extracted, epub, attachmentsIn(destination))
        }
        return ImportResult(metadata = BookMetadata(
            id = id, title = title, author = author, folder = id,
            hash = id, lang = language, categoryIds = categories,
        ))
    }

    internal fun importPublicEpub(directory: UniFile, name: String, epub: File, context: Context? = null): Boolean {
        directory.recoverOverwrites(context)
        val files = checkNotNull(directory.listFiles())
        files.filterNot {
            it.isFile && (
                isAudioOrSubtitleFile(it.name) || it.name?.lowercase() in LocalNovelFiles.CUSTOM_COVER_NAMES ||
                    (it.name != name && it.name?.endsWith(".epub", true) == true)
                )
        }.forEach { runCatching { it.delete() } }
        val written = runCatching {
            val output = directory.createFile(name) ?: error("Could not create EPUB")
            epub.inputStream().use { input -> output.openOutputStream().use { input.copyTo(it) } }
            directory.findFile(name) != null
        }.getOrDefault(false)
        if (!written) {
            directory.findFile(name)?.delete()
            if (directory.listFiles()?.isEmpty() == true) directory.delete()
        }
        return written
    }

    internal fun replaceCatalogEpub(directory: UniFile, id: String, epub: File) {
        val transaction = java.util.UUID.randomUUID()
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
            check(staged.length() == epub.length()) { "Incomplete EPUB copy" }
            if (previous != null) {
                check(previous.renameTo("$transaction.backup")) { "Could not preserve previous EPUB" }
                backedUp = true
            }
            check(staged.renameTo(name)) { "Could not finish EPUB import" }
            committed = true
            if (backedUp) previous?.delete()
        } catch (error: Throwable) {
            if (!committed && backedUp) previous?.renameTo(name)
            throw error
        } finally {
            // After rename, the UniFile points to the final EPUB; delete only a remaining staging file.
            directory.findFile("$transaction.part")?.delete()
        }
        // Older fork releases could leave a marker hiding this filename.
        directory.findFile(LocalNovelFiles.importMarker(name))?.delete()
    }

    internal fun replaceLocalBook(destination: File, extracted: File, epub: File) {
        val attachments = attachmentsIn(destination)
        if (attachments.isNotEmpty()) {
            replaceStagedBook(destination, extracted, epub, attachments)
            return
        }
        if (destination.exists()) destination.deleteRecursively()
        val moved = extracted.renameTo(destination) || runCatching {
            extracted.copyRecursively(destination, overwrite = true)
            extracted.deleteRecursively()
            true
        }.getOrDefault(false)
        if (!moved || !BookStorage.hasImportedBookContent(destination)) {
            destination.deleteRecursively()
            error("Could not write book files")
        }
        runCatching { epub.copyTo(File(destination, "${destination.name}.epub"), overwrite = true) }
    }

    private fun attachmentsIn(directory: File): List<File> {
        if (directory.isDirectory) checkNotNull(UniFile.fromFile(directory)).recoverOverwrites()
        return directory.userAttachments()
    }

    private fun replaceStagedBook(destination: File, extracted: File, epub: File, attachments: List<File>) {
        val transaction = java.util.UUID.randomUUID()
        val root = destination.parentFile
        val id = destination.name
        val staged = File(root, ".$id.$transaction.part")
        val backup = File(root, ".$id.$transaction.backup")
        var backedUp = false
        var committed = false
        try {
            extracted.copyRecursively(staged, overwrite = false)
            attachments.forEach {
                val target = File(staged, it.name)
                if (target.exists()) {
                    val identical = it.length() == target.length() && it.inputStream().use { existing ->
                        target.inputStream().use { incoming -> sameContent(existing, incoming) }
                    }
                    check(identical) {
                        "EPUB content conflicts with the existing audio file ${it.name}"
                    }
                } else {
                    it.copyTo(target)
                }
            }
            epub.copyTo(File(staged, "$id.epub"))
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
