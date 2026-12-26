package chimahon.novel.audio

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import chimahon.novel.data.BookStorage
import chimahon.novel.source.LocalNovelFiles
import chimahon.novel.source.audioExtensions
import chimahon.novel.source.recoverOverwrites
import com.hippo.unifile.UniFile
import kotlinx.coroutines.sync.withLock
import java.io.File

// Single books keep the original key. Upstream stores each volume under
// staged_novels/<series>/volumes/<hash>, but its media lives beside the EPUB.
internal fun listeningKey(root: File, cache: File): String {
    val volumes = root.parentFile
    val series = volumes?.parentFile
    return if (volumes?.name == "volumes" && series?.parentFile == cache) {
        root.relativeTo(cache).invariantSeparatorsPath
    } else {
        root.name
    }
}

/** Resolve the volume's attachments on the IO dispatcher. Never retain a provider listing. */
internal class AudioFolder(private val context: Context, bookKey: String) {
    private val key = bookKey.substringBefore("/volumes/")
    private val volume = bookKey.substringAfter("/volumes/", "").ifEmpty { null }

    private fun canRead(value: String?): Boolean = value != null && runCatching {
        context.contentResolver.openInputStream(Uri.parse(value))?.use { true } == true
    }.getOrDefault(false)

    private fun directory(): UniFile? {
        if (key.isBlank() || key in setOf(".", "..") || File(key).name != key) return null
        val root = if (BookStorage.isSourceBook(key)) null else LocalNovelFiles.publicRootUni(context)
        return root?.findFile(key)?.takeIf { it.isDirectory }
            ?: File(BookStorage.getBooksDirectory(context), key).takeIf { it.isDirectory }?.let(UniFile::fromFile)
    }

    suspend fun checkFiles(state: AudioState): AudioState? {
        val audio = canRead(state.audioUri)
        val srt = canRead(state.srtUri)
        if (audio && srt) return state
        return LocalNovelFiles.mutationLock.withLock {
            runCatching { recovered()?.discover(state, audio, srt, volumeHash = volume) }.getOrNull()
        }
    }

    fun recovered() = directory()?.also { it.recoverOverwrites(context) }

    fun find(state: AudioState, rejected: Set<String>, restoreLinks: Boolean): AudioState? {
        fun survives(uri: String?) = restoreLinks && uri !in rejected && canRead(uri)
        return recovered()?.discover(state, survives(state.audioUri), survives(state.srtUri), rejected, volume)
    }

    fun link(state: AudioState): AudioState {
        val folder = directory() ?: return state
        val links = listOfNotNull(state.audioUri, state.srtUri)
        if (links.any { folder.mayContain(context, Uri.parse(it)) }) folder.recoverOverwrites(context)
        return state
    }
}

// A provider may use opaque document IDs. If it cannot establish ancestry, recover first.
private fun UniFile.mayContain(context: Context, file: Uri): Boolean = when {
    uri.scheme != file.scheme || uri.authority != file.authority -> false
    uri.scheme == "file" -> File(file.path.orEmpty()).canonicalFile.parentFile == File(uri.path.orEmpty()).canonicalFile
    uri.authority == "com.android.externalstorage.documents" ->
        runCatching { DocumentsContract.isChildDocument(context.contentResolver, uri, file) }.getOrDefault(true)
    else -> true
}

internal fun matchAudioFiles(
    names: Collection<String>,
    previousAudio: String? = null,
    previousSrt: String? = null,
    bookName: String? = null,
    folderName: String? = null,
): Pair<String, String>? {
    fun String.stem() = substringBeforeLast('.').lowercase()
    val sorted = names.sortedWith(compareBy<String> { it.lowercase() }.thenBy { it })
    val audio = sorted.filter { it == previousAudio || it.substringAfterLast('.', "").lowercase() in audioExtensions }
    val subtitles = sorted.filter { it == previousSrt || it.endsWith(".srt", true) }
    if (audio.isEmpty() || subtitles.isEmpty()) return null

    val lastAudio = previousAudio?.takeIf { it in audio }
    val lastSrt = previousSrt?.takeIf { it in subtitles }
    val bookStem = bookName?.stem()
    fun List<String>.preferred(stem: String?) = firstOrNull { it.stem() == stem }
        ?: firstOrNull { it.stem() == bookStem } ?: firstOrNull { it.stem() == folderName?.lowercase() } ?: first()
    if (lastAudio != null) return lastAudio to (lastSrt ?: subtitles.preferred(lastAudio.stem()))
    if (lastSrt != null) return audio.preferred(lastSrt.stem()) to lastSrt

    val subtitleStems = subtitles.mapTo(mutableSetOf()) { it.stem() }
    val matched = audio.filter { it.stem() in subtitleStems }
    val track = matched.ifEmpty { audio }.preferred(bookStem)
    return track to subtitles.preferred(track.stem())
}

internal fun UniFile.discover(
    state: AudioState,
    survivingAudio: Boolean = false,
    survivingSrt: Boolean = false,
    rejected: Set<String> = emptySet(),
    volumeHash: String? = null,
): AudioState? {
    val files = listFiles().orEmpty().filter { it.isFile && it.uri.toString() !in rejected }
    val uris = files.sortedByDescending { it.uri.toString() }.mapNotNull { file -> file.name?.let { it to file.uri.toString() } }.toMap().toMutableMap()
    fun previous(uri: String?, name: String?, survives: Boolean): String? {
        if (uri == null) return null
        if (survives && uri !in rejected && name != null) {
            uris[name] = uri
            return name
        }
        return files.firstOrNull { it.uri.toString() == uri }?.name?.also { uris[it] = uri }
            ?: name?.takeIf { it in uris }
    }
    val lastAudio = previous(state.audioUri, state.audioName, survivingAudio)
    val lastSrt = previous(state.srtUri, state.srtName, survivingSrt)
    val epub = if (volumeHash == null) {
        LocalNovelFiles.sourceEpub(files)?.name
    } else {
        LocalNovelFiles.eligibleEpubs(files).mapNotNull { it.name }
            .firstOrNull { LocalNovelFiles.volumeHash(it) == volumeHash } ?: return null
    }
    val (audio, srt) = matchAudioFiles(uris.keys, lastAudio, lastSrt, epub, name) ?: return null
    // Do not automatically link a sibling volume's narration.
    if (volumeHash != null) {
        val stem = requireNotNull(epub).substringBeforeLast('.')
        if (lastAudio == null && !audio.substringBeforeLast('.').equals(stem, true)) return null
        if (lastSrt == null && !srt.substringBeforeLast('.').equals(stem, true)) return null
    }
    return state.copy(audioUri = uris.getValue(audio), audioName = audio, srtUri = uris.getValue(srt), srtName = srt)
}
