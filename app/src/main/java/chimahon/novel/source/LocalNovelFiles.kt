package chimahon.novel.source

import android.content.ContentResolver
import android.content.Context
import chimahon.novel.data.BookImporter
import chimahon.novel.data.BookStorage
import com.hippo.unifile.UniFile
import kotlinx.coroutines.sync.withLock
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.UUID

/**
 * Public local-novels folder (`<base>/localnovel/`, manga `<base>/local/`
 * mirror), named after the novel. Falls back to the private dir when the
 * public root is unresolvable, so imports never fail.
 *
 * SAF (manga/anime parity): the storage base is a document tree that often
 * has no raw file path, so every File-based lookup has a UniFile twin.
 * Public book folders hold the EPUB and optional audio files. Extraction lives in the private
 * cache (see [ensureExtracted]), so the whole File-based engine (parser,
 * reader, downloads) keeps working unchanged on any scheme. Cache dirs are
 * named by stableId, keeping DB/URL identity intact.
 */
object LocalNovelFiles {
    fun publicRoot(context: Context): File? = runCatching {
        val manager: StorageManager = Injekt.get()
        val uri = manager.getLocalNovelSourceDirectory()?.uri ?: return null
        if (uri.scheme != "file") return null
        val dir = File(uri.path!!)
        if (dir.isDirectory || dir.mkdirs()) dir else null
    }.getOrNull()

    /** Document-tree root with no scheme restriction (SAF twin of [publicRoot]). */
    fun publicRootUni(context: Context): UniFile? = runCatching {
        val manager: StorageManager = Injekt.get()
        manager.getLocalNovelSourceDirectory()?.takeIf { it.isDirectory }
    }.getOrNull()

    // On-disk dir keeps the legacy "staged_novels" name so existing caches
    // (and their markers) stay valid across the rename.
    fun extractedCacheRoot(context: Context): File = File(context.filesDir, "staged_novels")

    fun extractedCacheDir(context: Context, stableId: String): File =
        File(extractedCacheRoot(context), stableId)

    /** True without extracting anything: marker present. */
    fun hasExtractedCache(context: Context, stableId: String): Boolean =
        File(extractedCacheDir(context, stableId), EXTRACT_MARKER).isFile

    /**
     * A discovered `.epub` volume inside a local novel series folder.
     * Either [uniFile] (public SAF/file tree) or [privateFile] (private storage) is non-null.
     */
    data class LocalVolumeFile(
        val fileName: String,
        val uniFile: UniFile? = null,
        val privateFile: File? = null,
    ) {
        val length: Long get() = uniFile?.length() ?: privateFile?.length() ?: 0L
        val lastModified: Long get() = uniFile?.lastModified() ?: privateFile?.lastModified() ?: 0L
    }

    /**
     * Ordered list of `.epub` volume files inside [stableId], checking the
     * public localnovel folder first and falling back to private storage.
     */
    fun listVolumeFiles(context: Context, stableId: String): List<LocalVolumeFile> {
        if (stableId.isBlank()) return emptyList()
        val publicFiles = publicRootUni(context)?.findFile(stableId)
            ?.takeIf { it.isDirectory }
            ?.let { dir -> runCatching { dir.listFiles() }.getOrNull() }
            ?.let { eligibleEpubs(it.asList()) }
            ?.mapNotNull { file -> file.name?.let { LocalVolumeFile(fileName = it, uniFile = file) } }
            ?.toList()
            .orEmpty()
        if (publicFiles.isNotEmpty()) {
            return publicFiles.sortedWith(compareBy(LocalVolumeOrder.comparator) { it.fileName })
        }
        val privateDir = BookStorage.getBookDirectory(context, stableId)
        val privateFiles = if (privateDir.isDirectory) {
            privateDir.listFiles()
                ?.filter { it.isFile && it.extension.equals("epub", ignoreCase = true) }
                ?.map { LocalVolumeFile(fileName = it.name, privateFile = it) }
                .orEmpty()
        } else {
            emptyList()
        }
        return privateFiles.sortedWith(compareBy(LocalVolumeOrder.comparator) { it.fileName })
    }

    /**
     * Custom series cover (`cover.{jpg,jpeg,png,webp}`) inside [stableId], if present.
     */
    fun findCustomCoverUri(context: Context, stableId: String): String? {
        if (stableId.isBlank()) return null
        val publicCover = publicRootUni(context)?.findFile(stableId)
            ?.takeIf { it.isDirectory }
            ?.let { dir -> runCatching { dir.listFiles() }.getOrNull() }
            ?.firstOrNull { it.isFile && it.name?.lowercase() in CUSTOM_COVER_NAMES }
        if (publicCover != null) return publicCover.uri.toString()

        val privateDir = BookStorage.getBookDirectory(context, stableId)
        val privateCover = if (privateDir.isDirectory) {
            privateDir.listFiles()
                ?.firstOrNull { it.isFile && it.name.lowercase() in CUSTOM_COVER_NAMES }
        } else {
            null
        }
        return privateCover?.let { "file://${it.absolutePath}" }
    }

    fun volumeCacheDir(context: Context, stableId: String, volumeFileName: String): File {
        val hash = volumeHash(volumeFileName)
        return File(File(extractedCacheDir(context, stableId), "volumes"), hash)
    }

    /**
     * The book's `.epub` in the public tree, any scheme. When [volumeFileName]
     * is omitted, returns the first volume in [LocalVolumeOrder].
     */
    fun findSourceEpub(context: Context, stableId: String, volumeFileName: String? = null): UniFile? {
        if (stableId.isBlank()) return null
        val bookUni = publicRootUni(context)?.findFile(stableId)
            ?.takeIf { it.isDirectory } ?: return null
        if (!volumeFileName.isNullOrBlank()) {
            return bookUni.findFile(volumeFileName)
                ?.takeIf { it.isFile && it.name?.endsWith(".epub", ignoreCase = true) == true }
        }
        return sourceEpub(bookUni.listFiles().orEmpty().asList())
    }

    internal fun volumeHash(fileName: String) = UUID.nameUUIDFromBytes(fileName.toByteArray()).toString()

    private fun matchesExtraction(directory: File, marker: File, fingerprint: String): Boolean {
        if (!marker.isFile || !BookStorage.hasImportedBookContent(directory)) return false
        val saved = runCatching { marker.readText() }.getOrNull() ?: return false
        if (saved == fingerprint) return true
        // Upgrade the old length:mtime marker in place on the first successful resolve.
        if (saved != fingerprint.substringBeforeLast(':')) return false
        marker.writeText(fingerprint)
        return true
    }

    internal fun stagedVolumeHash(directory: File): String? = runCatching {
        val marker = File(directory, EXTRACT_MARKER)
        if (!marker.isFile || marker.length() > 128) return null
        UUID.fromString(marker.readText().substringAfterLast(':')).toString()
    }.getOrNull()

    internal fun importMarker(name: String) = ".chimahon-import-${UUID.nameUUIDFromBytes(name.encodeToByteArray())}.part"

    internal fun sourceEpub(files: List<UniFile>): UniFile? = eligibleEpubs(files)
        .minWithOrNull(compareBy(LocalVolumeOrder.comparator) { it.name.orEmpty() })

    internal fun eligibleEpubs(files: List<UniFile>): Sequence<UniFile> {
        val markers = files.filter { it.name?.startsWith(".chimahon-import-") == true }.associateBy { it.name }
        // Older builds could leave an incomplete EPUB beside its import marker.
        return files.asSequence()
            .filter { it.isFile && it.name?.endsWith(".epub", ignoreCase = true) == true }
            .filter { file ->
                if (markers.isEmpty()) return@filter true
                val marker = markers[importMarker(file.name.orEmpty())]
                marker == null || marker.openInputStream().use { it.read() == 1 }
            }
    }

    /** A public book folder exists (any scheme) — light check, never extracts. */
    fun hasPublicBook(context: Context, stableId: String): Boolean {
        if (stableId.isBlank()) return false
        return publicRootUni(context)?.findFile(stableId)?.isDirectory == true
    }

    /** A public book folder holding a top-level `.epub` — light check, never extracts. */
    fun hasPublicBookEpub(context: Context, stableId: String): Boolean {
        if (stableId.isBlank()) return false
        val book = publicRootUni(context)?.findFile(stableId)?.takeIf { it.isDirectory } ?: return false
        return runCatching { eligibleEpubs(book.listFiles().orEmpty().asList()).any() }.getOrDefault(false)
    }

    /**
     * Deletes everything inside a document-tree book dir except top-level
     * `.epub` files, audio, subtitles and custom `cover.*` images. Best-effort per entry; true
     * when anything was removed.
     */
    internal fun pruneExtractedFiles(dir: UniFile, context: Context? = null): Boolean {
        var pruned = false
        for ((name, file) in dir.recoverOverwrites(context)) {
            val keepEpub = name.endsWith(".epub", true)
            if (keepEpub || name.lowercase() in CUSTOM_COVER_NAMES || isAudioOrSubtitleFile(name) || name.startsWith(".chimahon-import-")) continue
            if (runCatching { file.delete() }.getOrDefault(false)) {
                pruned = true
            }
        }
        return pruned
    }

    /**
     * Readable File dir for a book or specific volume: directly-readable
     * extracted content wins for legacy single-book dirs, otherwise the
     * target `.epub` extracts into the private cache on first call.
     */
    fun ensureReadableDir(context: Context, stableId: String, volumeFileName: String? = null): File? {
        if (stableId.isBlank()) return null
        if (!volumeFileName.isNullOrBlank() && volumeFileName != LEGACY_EXTRACTED_VOLUME) {
            return ensureVolumeExtracted(context, stableId, volumeFileName)
        }
        val volumes = listVolumeFiles(context, stableId)
        if (volumes.size > 1) {
            return ensureVolumeExtracted(context, stableId, volumes.first().fileName)
        }
        val direct = BookStorage.getBookDirectory(context, stableId)
        if (direct == extractedCacheDir(context, stableId) && volumes.singleOrNull()?.uniFile != null) {
            // A sibling may have been removed since this series-level cache was written.
            return ensureVolumeExtracted(context, stableId, volumes.single().fileName)
        }
        if (BookStorage.hasImportedBookContent(direct)) return direct
        return ensureExtracted(context, stableId)
    }

    /**
     * Extraction cache for a specific volume `.epub` inside [stableId].
     * Reuses the legacy root cache dir when the folder has only one `.epub`
     * whose fingerprint matches, avoiding redundant re-extraction on upgrade.
     */
    fun ensureVolumeExtracted(context: Context, stableId: String, volumeFileName: String): File? = runCatching {
        if (stableId.isBlank() || volumeFileName.isBlank()) return null
        val volumes = listVolumeFiles(context, stableId)
        val volume = volumes.firstOrNull { it.fileName == volumeFileName } ?: return null
        val fingerprint = "${volume.length}:${volume.lastModified}:${volumeHash(volume.fileName)}"

        val extracted = if (volumes.size == 1) {
            extractedCacheDir(context, stableId)
        } else {
            volumeCacheDir(context, stableId, volumeFileName)
        }
        val epubDest = File(extracted, "book.epub")
        val marker = File(extracted, EXTRACT_MARKER)
        if (!matchesExtraction(extracted, marker, fingerprint)) {
            extracted.mkdirs()
            when {
                volume.uniFile != null -> {
                    context.contentResolver.openInputStream(volume.uniFile.uri)?.use { input ->
                        epubDest.outputStream().use { output -> input.copyTo(output) }
                    } ?: return@runCatching null
                }
                volume.privateFile != null -> {
                    volume.privateFile.inputStream().use { input ->
                        epubDest.outputStream().use { output -> input.copyTo(output) }
                    }
                }
                else -> return@runCatching null
            }
            extracted.listFiles()
                ?.filter { it.name != "book.epub" && it.name != EXTRACT_MARKER && it.name != "volumes" }
                ?.forEach { runCatching { if (it.isDirectory) it.deleteRecursively() else it.delete() } }
            BookImporter.extractZip(epubDest, extracted)
            BookImporter.normaliseTree(extracted)
            marker.writeText(fingerprint)
        }
        extracted.takeIf { BookStorage.hasImportedBookContent(it) }
    }.getOrNull()

    /**
     * Deletes a single volume `.epub` from public/private storage and removes
     * its extracted cache directory.
     */
    suspend fun deleteVolumeFile(context: Context, stableId: String, volumeFileName: String): Boolean = NovelFolderLocks.forBook(stableId).withLock {
        if (stableId.isBlank() || volumeFileName.isBlank()) return false
        var deleted = false
        runCatching {
            publicRootUni(context)?.findFile(stableId)?.findFile(volumeFileName)?.let { uni ->
                if (uni.isFile && uni.delete()) deleted = true
            }
        }
        val privateFile = File(BookStorage.getBookDirectory(context, stableId), volumeFileName)
        if (privateFile.isFile && privateFile.delete()) deleted = true
        val volCache = volumeCacheDir(context, stableId, volumeFileName)
        if (volCache.exists()) volCache.deleteRecursively()
        if (deleted) {
            chimahon.novel.audio.AudioStore.deleteVolume(context, stableId, volumeFileName)
        }
        deleted
    }

    /**
     * Extraction cache for a public book: copy its `.epub` beside the private
     * files and extract it. The marker tracks the EPUB filename, length and mtime.
     * Re-extracts when the source changes. Never throws.
     */
    fun ensureExtracted(context: Context, stableId: String): File? = runCatching {
        if (stableId.isBlank()) return null
        val extracted = extractedCacheDir(context, stableId)
        val source = findSourceEpub(context, stableId) ?: return null
        val epubDest = File(extracted, "book.epub")
        val marker = File(extracted, EXTRACT_MARKER)
        val fingerprint = "${source.length()}:${source.lastModified()}:${volumeHash(checkNotNull(source.name))}"
        if (!matchesExtraction(extracted, marker, fingerprint)) {
            extracted.mkdirs()
            // Copy via stream (uniform for file and tree schemes).
            context.contentResolver.openInputStream(source.uri)?.use { input ->
                epubDest.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            // Fresh extraction: drop the old tree, unzip slip-safe, then
            // downsample oversized images (served images must never OOM).
            extracted.listFiles()
                ?.filter { it.name != "book.epub" && it.name != EXTRACT_MARKER && it.name != "volumes" }
                ?.forEach { runCatching { if (it.isDirectory) it.deleteRecursively() else it.delete() } }
            BookImporter.extractZip(epubDest, extracted)
            BookImporter.normaliseTree(extracted)
            marker.writeText(fingerprint)
        }
        extracted.takeIf { BookStorage.hasImportedBookContent(it) }
    }.getOrNull()

    /**
     * Public folders holding a top-level `.epub` (once per scan — backs the
     * orphan/content checks; tapping an unstaged book extracts on demand).
     * Uni-first: one listing for file and tree schemes alike.
     */
    fun foldersWithEpub(context: Context): Set<String> {
        val uniRoot = publicRootUni(context) ?: return emptySet()
        return runCatching { uniRoot.listFiles() }.getOrNull()
            ?.filter { it.isDirectory }
            ?.filter { dir ->
                runCatching { eligibleEpubs(dir.listFiles().orEmpty().asList()).any() }.getOrDefault(false)
            }
            ?.mapNotNull { it.name }
            .orEmpty()
            .toSet()
    }

    /** Read a legacy sidecar JSON file from a document-tree book dir. */
    fun readSidecarText(resolver: ContentResolver, bookUni: UniFile, fileName: String): String? = runCatching {
        val file = bookUni.findFile(fileName)?.takeIf { it.isFile } ?: return null
        resolver.openInputStream(file.uri)?.use { it.bufferedReader().readText() }
    }.getOrNull()

    /** `<Title>` dir inside a document-tree root (folder is the identity). */
    suspend fun uniqueTitleDirUni(rootUni: UniFile, title: String): UniFile? = runCatching {
        val base = BookStorage.sanitizeFileName(title.ifBlank { "Unknown" })
        rootUni.findFile(base)?.takeIf { it.isDirectory }
            ?: rootUni.createDirectory(base)
    }.getOrNull()

    // Marker filename keeps its legacy value so existing caches stay valid.
    private const val EXTRACT_MARKER = ".staged"
    const val LEGACY_EXTRACTED_VOLUME = "__book__"
    val CUSTOM_COVER_NAMES = setOf("cover.jpg", "cover.jpeg", "cover.png", "cover.webp")
}
