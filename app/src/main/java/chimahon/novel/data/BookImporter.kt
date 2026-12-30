package chimahon.novel.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import chimahon.novel.data.epub.EpubParser
import chimahon.novel.data.epub.TxtToEpubConverter
import chimahon.novel.source.LocalNovelFiles
import kotlinx.coroutines.Dispatchers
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
    private const val MAX_TXT_BYTES = 64 * 1024 * 1024

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { return it }
                        }
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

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

            val displayName = resolveDisplayName(context, uri)
            val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()

            tempFile = File(context.cacheDir, "import_${System.currentTimeMillis()}.epub")
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile!!.outputStream().use { output -> input.copyTo(output) }
            } ?: return@withContext ImportResult(error = "Could not read file")

            Log.d(TAG, "Copied to temp: ${tempFile!!.absolutePath}, size: ${tempFile.length()}, name=$displayName, mime=$mimeType")

            val headerBytes = ByteArray(4)
            val headerLen = runCatching {
                tempFile!!.inputStream().use { it.read(headerBytes) }
            }.getOrDefault(0)
            val isZip = headerLen >= 4 && TxtToEpubConverter.looksLikeZip(headerBytes)
            if (!isZip && TxtToEpubConverter.isLikelyText(displayName, mimeType)) {
                val rawBytes = tempFile!!.readBytes()
                if (rawBytes.isEmpty()) {
                    return@withContext ImportResult(error = "File is empty")
                }
                if (rawBytes.size > MAX_TXT_BYTES) {
                    return@withContext ImportResult(error = "Text file is too large")
                }
                val fallbackTitle = displayName
                    ?.substringBeforeLast('.', displayName)
                    ?.trim()
                    .orEmpty()
                    .ifBlank { "Untitled" }
                val converted = File(context.cacheDir, "import_txt_${System.currentTimeMillis()}.epub")
                val parsed = TxtToEpubConverter.convertToEpub(rawBytes, fallbackTitle, converted)
                Log.d(
                    TAG,
                    "Converted TXT '${parsed.title}' (rule=${parsed.ruleName}, chapters=${parsed.chapters.size}) -> ${converted.length()} bytes",
                )
                tempFile!!.delete()
                tempFile = converted
            }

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
                return@withContext importStableBook(
                    context, stableFolderId, workFile, workDir, title, author,
                    extractedBook.language, categoryIds.orEmpty(), targetRoot, targetRootUni,
                )
            }

            // UniFile-first: one copy path for file and tree schemes alike.
            // Public holds ONLY the .epub (extraction always lives in the
            // private cache); cover stays null here and resolves from the
            // EPUB at read time.
            if (targetRootUni != null) {
                val uniDir = LocalNovelFiles.uniqueTitleDirUni(
                    targetRootUni, title,
                ) ?: return@withContext ImportResult(error = "Could not create book folder")
                // Reimports replace files (DB carries resume/history/stats).
                runCatching { uniDir.listFiles() }.getOrNull()
                    ?.forEach { runCatching { it.delete() } }
                val epubName = "${uniDir.name ?: title}.epub"
                val epubOk = runCatching {
                    val epubOut = uniDir.createFile(epubName)
                        ?: error("createFile returned null")
                    workFile.inputStream().use { input ->
                        epubOut.openOutputStream()?.use { output -> input.copyTo(output) }
                            ?: error("openOutputStream returned null")
                    }
                    uniDir.findFile(epubName) != null
                }.getOrDefault(false)
                workFile.delete()
                workDir.deleteRecursively()
                tempFile = null
                tempExtractDir = null
                // Never report success on an empty dir — that phantom is
                // exactly the "nothing happened" confusion.
                if (!epubOk) {
                    runCatching { uniDir.delete() }
                    return@withContext ImportResult(error = "Could not write EPUB file")
                }
                val dirName = uniDir.name ?: title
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

            // Reimports replace files; resume/history/stats live in the DB,
            // never in sidecars — nothing to preserve here.
            if (bookDir.exists()) {
                bookDir.deleteRecursively()
            }
            // renameTo fails silently (returns false) across filesystems —
            // fall back to copy, and never report success on an empty dir.
            val moved = workDir.renameTo(bookDir) || runCatching {
                workDir.copyRecursively(bookDir, overwrite = true)
                workDir.deleteRecursively()
                true
            }.getOrDefault(false)
            if (!moved || !BookStorage.hasImportedBookContent(bookDir)) {
                runCatching { bookDir.deleteRecursively() }
                return@withContext ImportResult(error = "Could not write book files")
            }

            // Keep the original EPUB next to the extraction, named after the novel.
            runCatching {
                workFile.copyTo(File(bookDir, "${bookDir.name}.epub"), overwrite = true)
            }

            workFile.delete()
            // workDir moved above; null the vars so `finally` skips them.
            tempFile = null
            tempExtractDir = null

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
                check(staged.length() == epub.length()) { "Incomplete EPUB copy" }
                if (previous != null) {
                    check(previous.renameTo("$transaction.backup")) { "Could not preserve previous EPUB" }
                    backedUp = true
                }
                check(staged.renameTo(name)) { "Could not finish EPUB import" }
                committed = true
                if (backedUp) previous?.delete()
                invalidateExtraction(context, id)
            } catch (error: Throwable) {
                if (!committed && backedUp) previous?.renameTo(name)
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
                extracted.copyRecursively(staged, overwrite = false)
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
