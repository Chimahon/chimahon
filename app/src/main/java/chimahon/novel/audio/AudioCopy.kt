package chimahon.novel.audio

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import chimahon.novel.data.BookStorage
import chimahon.novel.data.audioDigest
import chimahon.novel.data.sameContent
import chimahon.novel.source.NovelFolderLocks
import chimahon.novel.source.audioExtensions
import chimahon.novel.source.recoverOverwrites
import com.hippo.unifile.UniFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.UUID

internal data class AudioConflict(val name: String, val subtitle: Boolean, val uri: Uri, val digest: String)

private suspend fun UniFile.contentDigest(): String {
    val job = currentCoroutineContext()
    return openInputStream().use { it.audioDigest { job.ensureActive() } }
}

internal class ConfirmAudioOverwrite(val files: List<AudioConflict>) : Exception()

private data class CopyTarget(
    val source: Uri,
    val base: String,
    val extension: String,
    val subtitle: Boolean,
    val sameFile: UniFile?,
    val existing: UniFile?,
) {
    suspend fun conflict(): AudioConflict? {
        val file = existing ?: return null
        if (sameFile != null) return null
        return AudioConflict(checkNotNull(file.name), subtitle, file.uri, file.contentDigest())
    }
}

/** Keep uncommitted replacements isolated from recovery in this folder until validation completes. */
internal suspend fun withAudioCopy(context: Context, bookKey: String, block: suspend (AudioCopy) -> Unit) {
    NovelFolderLocks.forBook(bookKey).withLock {
        val copy = AudioCopy()
        try {
            block(copy)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { copy.finish(context) }
        }
    }
}

internal class AudioCopy {
    val staged = mutableListOf<UniFile>()
    private val backups = mutableListOf<UniFile>()
    private val creations = mutableListOf<UniFile>()
    private val id = UUID.randomUUID()
    private var folder: UniFile? = null
    private var marker: UniFile? = null
    var committed = false
        private set

    fun commit() {
        if (backups.isNotEmpty() || creations.isNotEmpty()) {
            marker = checkNotNull(folder?.createFile(".chimahon-audio-$id.commit"))
        }
        committed = true
    }

    fun recordCreation(directory: UniFile, name: String, stagingName: String, digest: String) {
        folder = directory
        val entry = UUID.randomUUID()
        val record = checkNotNull(directory.createFile(".chimahon-audio-$entry.part"))
        try {
            DataOutputStream(record.openOutputStream()).use {
                it.writeUTF(name)
                it.writeUTF(stagingName)
                it.writeUTF(digest)
            }
            check(record.renameTo(".chimahon-audio-$id.$entry.new")) { "Could not record import of $name" }
            creations += record
        } catch (e: Exception) {
            record.delete()
            throw e
        }
    }

    fun backUp(directory: UniFile, file: UniFile, name: String) {
        folder = directory
        check(file.renameTo(".chimahon-audio-$id.$name.backup")) { "Could not preserve $name" }
        backups += file
    }

    fun finish(context: Context? = null) {
        try {
            if (committed) {
                val cleaned = (backups + creations).map { runCatching { it.delete() }.getOrDefault(false) }
                if (cleaned.all { it }) marker?.delete()
            } else {
                // Use the same digest and staging checks for cancellation and crash recovery.
                folder?.recoverOverwrites(context)
            }
        } finally {
            staged.forEach { runCatching { it.delete() } }
        }
    }
}

internal suspend fun UniFile.copySelection(
    context: Context,
    state: AudioState,
    transaction: AudioCopy,
    decisions: Map<AudioConflict, Boolean>?,
): AudioState {
    val files = listFiles().orEmpty()
    fun target(source: String, displayName: String?, subtitle: Boolean): CopyTarget {
        val uri = Uri.parse(source)
        val original = displayName ?: if (subtitle) "Audio.srt" else "Audio.audio"
        val base = BookStorage.sanitizeFileName(original.substringBeforeLast('.'))
        val extension = if (subtitle) {
            "srt"
        } else {
            original.substringAfterLast('.', "").lowercase()
                .takeIf { it in audioExtensions } ?: "audio"
        }
        val documentId = if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.getDocumentId(uri) else null
        val same = files.firstOrNull {
            it.uri == uri || (
                documentId != null && it.uri.authority == uri.authority &&
                    DocumentsContract.isDocumentUri(context, it.uri) && DocumentsContract.getDocumentId(it.uri) == documentId
                )
        }
        val existing = files.firstOrNull { it.isFile && it.name.equals("$base.$extension", true) }
        return CopyTarget(uri, base, extension, subtitle, same, existing)
    }
    val audioTarget = target(checkNotNull(state.audioUri), state.audioName, false)
    val srtTarget = target(checkNotNull(state.srtUri), state.srtName, true)
    val conflicts = listOfNotNull(audioTarget.conflict(), srtTarget.conflict())
    if (conflicts.any { decisions?.containsKey(it) != true }) throw ConfirmAudioOverwrite(conflicts)

    suspend fun stage(target: CopyTarget): suspend () -> UniFile {
        val (uri, base, extension, subtitle, sameFile, existing) = target
        if (sameFile != null) return { sameFile }
        val conflict = conflicts.firstOrNull { it.subtitle == subtitle }
        val job = currentCoroutineContext()
        if (existing != null) {
            val same = context.contentResolver.openInputStream(uri)?.use { source ->
                existing.openInputStream().use { local -> sameContent(source, local) { job.ensureActive() } }
            }
            if (same == true) return { existing }
        }
        val output = createFile(".chimahon-audio-${UUID.randomUUID()}.part") ?: error("Could not stage $base.$extension")
        transaction.staged += output
        val limit = if (subtitle) SrtParser.MAX_BYTES.toLong() else Long.MAX_VALUE
        val digest = context.contentResolver.openInputStream(uri)?.use { input ->
            output.openOutputStream().use { stream ->
                input.audioDigest(stream, limit) { job.ensureActive() }
            }
        } ?: error("Could not read $base.$extension")
        // Both streams must finish before either new file becomes visible to discovery.
        return {
            val replace = conflict?.takeIf { decisions?.get(it) == true }
            val name = if (replace != null) {
                val current = findFile(replace.name)
                check(current != null && current.uri == replace.uri && current.contentDigest() == replace.digest) {
                    "${replace.name} changed. Please select the files again."
                }
                transaction.backUp(this, current, replace.name)
                replace.name
            } else {
                var counter = 0
                var candidate = "$base.$extension"
                while (findFile(candidate) != null) {
                    counter++
                    candidate = "$base ($counter).$extension"
                }
                candidate
            }
            transaction.recordCreation(this, name, checkNotNull(output.name), digest)
            val published = if (this.uri.scheme == "file") {
                val targetFile = File(checkNotNull(this.uri.path), name)
                Files.move(File(checkNotNull(output.uri.path)).toPath(), targetFile.toPath())
                checkNotNull(UniFile.fromFile(targetFile))
            } else {
                check(findFile(name) == null && output.renameTo(name)) { "Could not save $name" }
                output
            }
            transaction.staged.remove(output)
            published
        }
    }
    val publishSrt = stage(srtTarget)
    val publishAudio = stage(audioTarget)
    val srt = publishSrt()
    val audio = publishAudio()
    return state.copy(audioUri = audio.uri.toString(), audioName = audio.name, srtUri = srt.uri.toString(), srtName = srt.name)
}
