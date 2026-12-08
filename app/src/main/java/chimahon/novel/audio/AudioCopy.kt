package chimahon.novel.audio

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import chimahon.novel.data.BookStorage
import chimahon.novel.data.sameContent
import chimahon.novel.source.isAudioOrSubtitleFile
import com.hippo.unifile.UniFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

internal data class AudioConflict(val name: String, val subtitle: Boolean, val uri: Uri, val digest: String)

private suspend fun UniFile.contentDigest(): String {
    val job = currentCoroutineContext()
    val digest = MessageDigest.getInstance("SHA-256")
    openInputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            job.ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return java.util.Base64.getEncoder().encodeToString(digest.digest())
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

internal class AudioCopy {
    val created = mutableListOf<UniFile>()
    private val backups = mutableListOf<Pair<UniFile, String>>()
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
        backups += file to name
    }

    fun finish() {
        val removed = committed || created.map { runCatching { it.delete() }.getOrDefault(false) }.all { it }
        val cleaned = backups.map { (file, name) ->
            runCatching { if (committed) file.delete() else file.renameTo(name) }.getOrDefault(false)
        }
        if (removed && cleaned.all { it } && creations.map { it.delete() }.all { it }) marker?.delete()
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
                .takeIf { isAudioOrSubtitleFile("file.$it") && it != "srt" } ?: "audio"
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
        val output = createFile(".chimahon-audio-${java.util.UUID.randomUUID()}.part") ?: error("Could not stage $base.$extension")
        transaction.created += output
        val digest = MessageDigest.getInstance("SHA-256")
        context.contentResolver.openInputStream(uri)?.use { input ->
            output.openOutputStream().use { stream ->
                val buffer = ByteArray(64 * 1024)
                var size = 0L
                while (true) {
                    job.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (subtitle) {
                        size += count
                        require(size <= SrtParser.MAX_BYTES) { "Subtitle file exceeds 4 MiB" }
                    }
                    digest.update(buffer, 0, count)
                    stream.write(buffer, 0, count)
                }
            }
        } ?: error("Could not read $base.$extension")
        // Both streams must finish before either new file becomes visible to discovery.
        return publish@{
            if (conflict != null && decisions?.get(conflict) == true) {
                val current = findFile(conflict.name)
                check(current != null && current.uri == conflict.uri && current.contentDigest() == conflict.digest) { "${conflict.name} changed. Please select the files again." }
                transaction.backUp(this, current, conflict.name)
                check(output.renameTo(conflict.name)) { "Could not replace ${conflict.name}" }
                return@publish output
            }
            var counter = 0
            var name = "$base.$extension"
            while (findFile(name) != null) {
                counter++
                name = "$base ($counter).$extension"
            }
            transaction.recordCreation(this, name, checkNotNull(output.name), digest.digest().joinToString("") { "%02x".format(it) })
            if (this.uri.scheme == "file") {
                val targetFile = File(checkNotNull(this.uri.path), name)
                Files.move(File(checkNotNull(output.uri.path)).toPath(), targetFile.toPath())
                val published = checkNotNull(UniFile.fromFile(targetFile))
                transaction.created.remove(output)
                transaction.created += published
                published
            } else {
                check(findFile(name) == null && output.renameTo(name)) { "Could not save $name" }
                output
            }
        }
    }
    val publishSrt = stage(srtTarget)
    val publishAudio = stage(audioTarget)
    val srt = publishSrt()
    val audio = publishAudio()
    return state.copy(audioUri = audio.uri.toString(), audioName = audio.name, srtUri = srt.uri.toString(), srtName = srt.name)
}
