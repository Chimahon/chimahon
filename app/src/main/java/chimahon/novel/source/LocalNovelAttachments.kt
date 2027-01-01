package chimahon.novel.source

import android.content.Context
import android.provider.DocumentsContract
import chimahon.novel.data.audioDigest
import chimahon.novel.data.sameContent
import com.hippo.unifile.UniFile
import java.io.DataInputStream
import java.io.File
import java.util.zip.ZipFile

internal val audioExtensions = setOf("audio", "mp3", "m4b", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "mp4", "webm", "amr", "3gp")

internal fun isAudioOrSubtitleFile(name: String?): Boolean {
    val extension = name?.substringAfterLast('.', "")?.lowercase()
    return extension != null && (extension == "srt" || extension in audioExtensions)
}

private const val STAGING_RETENTION_MS = 24 * 60 * 60 * 1000L

private const val TRANSACTION_ID = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"
private val abandonedCopyName = Regex("""\.chimahon-audio-$TRANSACTION_ID\.part""")
private val backupName = Regex("""\.chimahon-audio-($TRANSACTION_ID)\.(.+)\.backup""")
private val creationName = Regex("""\.chimahon-audio-($TRANSACTION_ID)\.$TRANSACTION_ID\.new""")
private val commitName = Regex("""\.chimahon-audio-($TRANSACTION_ID)\.commit""")

// UniFile tolerates provider query errors by returning partial lists. An overwrite decision
// needs the complete list, including the commit marker and every backup.
internal fun UniFile.verifyListing(context: Context, names: List<String>) {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri))
    val cursor = checkNotNull(context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null))
    cursor.use {
        val listed = mutableListOf<String>()
        while (it.moveToNext()) listed.add(checkNotNull(it.getString(0)))
        check(!it.extras.getBoolean(DocumentsContract.EXTRA_LOADING) && it.extras.getString(DocumentsContract.EXTRA_ERROR) == null && listed.sorted() == names.sorted()) {
            "Incomplete novel folder listing"
        }
    }
}

// A committed pair keeps its replacements. An interrupted overwrite restores its originals.
internal fun UniFile.recoverOverwrites(context: Context? = null): List<Pair<String, UniFile>> {
    val files = checkNotNull(listFiles()) { "Could not inspect novel files for interrupted overwrites" }
    val named = files.map { checkNotNull(it.name) { "Missing novel file name" } to it }
    val backups = named.mapNotNull { (name, file) ->
        backupName.matchEntire(name)?.destructured?.let { (id, target) ->
            if (isAudioOrSubtitleFile(target)) Triple(target, id, file) else null
        }
    }
    val markers = named.mapNotNull { (name, file) ->
        commitName.matchEntire(name)?.let { it.groupValues[1] to file }
    }
    val creations = named.mapNotNull { (name, record) ->
        creationName.matchEntire(name)?.let { it to record }
    }
    if (context != null && uri.scheme == "content") verifyListing(context, named.map { it.first })
    val markerIds = markers.map { it.first }.toSet()
    val rolledBack = mutableSetOf<String>()
    for ((match, record) in creations) {
        val id = match.groupValues[1]
        if (id !in markerIds) {
            val (target, staging, digest) = DataInputStream(record.openInputStream()).use {
                Triple(it.readUTF(), it.readUTF(), it.readUTF())
            }
            check(isAudioOrSubtitleFile(target)) { "Invalid audio import record" }
            val targets = named.filter { it.first == target }
            check(targets.size <= 1) { "Multiple files named $target" }
            targets.singleOrNull()?.second?.takeIf { named.none { (name, _) -> name == staging } }?.let { file ->
                if (file.isFile && file.openInputStream().use { it.audioDigest() } == digest) {
                    check(file.delete()) { "Could not roll back $target" }
                    rolledBack += target
                }
            }
        }
        check(record.delete()) { "Could not clean up audio import record" }
    }
    // Only the journal above can prove a target belongs to the failed import.
    // Keep later edits (and unverified targets from older app versions) in place.
    val occupied = if (backups.isEmpty()) emptySet() else named.mapTo(mutableSetOf()) { it.first } - rolledBack
    for ((name, id, file) in backups) {
        check(file.isFile) { "Could not inspect backup for $name" }
        if (id in markerIds) {
            check(file.delete()) { "Could not clean up the backup of $name" }
        } else {
            var destination = name
            var counter = 0
            while (destination in occupied || findFile(destination) != null) {
                counter++
                destination = "${name.substringBeforeLast('.')} (recovered $counter).${name.substringAfterLast('.')}"
            }
            check(file.renameTo(destination)) { "Could not restore $name" }
        }
    }
    markers.forEach { (_, file) -> file.delete() }
    // A process kill can interrupt a large copy before its finally block runs.
    val cutoff = System.currentTimeMillis() - STAGING_RETENTION_MS
    files.filter {
        it.isFile && abandonedCopyName.matches(it.name.orEmpty()) && it.lastModified() in 1 until cutoff
    }.forEach { runCatching { it.delete() } }
    val remaining = if (creations.isEmpty() && backups.isEmpty()) named else checkNotNull(listFiles()).map { checkNotNull(it.name) to it }
    return remaining.filterNot { (name, _) -> backupName.matches(name) || commitName.matches(name) || abandonedCopyName.matches(name) }
}

// Legacy private books mix extracted EPUB resources with loose user attachments.
internal fun File.userAttachments(): List<File> {
    if (!exists()) return emptyList()
    val files = checkNotNull(listFiles())
    val media = files.filter { it.isFile && isAudioOrSubtitleFile(it.name) }
    if (media.isEmpty()) return media
    val archive = files.firstOrNull { it.name == "$name.epub" }
        ?: files.singleOrNull { it.isFile && it.extension.equals("epub", true) }
        ?: return media
    val zip = try {
        ZipFile(archive)
    } catch (_: java.io.IOException) {
        return media
    }
    return zip.use {
        media.filterNot { file ->
            val entry = zip.getEntry(file.name) ?: return@filterNot false
            entry.size == file.length() && zip.getInputStream(entry).use { original ->
                file.inputStream().use { sameContent(it, original) }
            }
        }
    }
}
