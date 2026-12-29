package chimahon.novel.audio

import android.content.Context
import androidx.core.util.AtomicFile
import chimahon.novel.source.LocalNovelFiles
import chimahon.novel.source.LocalVolumeOrder
import dev.icerock.moko.resources.StringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tachiyomi.i18n.MR
import java.io.File
import java.util.WeakHashMap

/** How playback responds when a line is selected. */
enum class PlayMode(
    val label: StringResource,
    val description: StringResource,
    val playOnStep: Boolean,
    val continuous: Boolean,
) {
    CONTINUOUS(MR.strings.label_auto, MR.strings.listening_continuous_summary, playOnStep = true, continuous = true),
    ALL(MR.strings.action_pause, MR.strings.listening_pause_summary, playOnStep = true, continuous = false),
    MANUAL(MR.strings.listening_manual, MR.strings.listening_manual_summary, playOnStep = false, continuous = false),
}

/** Everything remembered about a book's audio. Stored as one small JSON file. */
@Serializable
data class AudioState(
    val audioUri: String? = null,
    val srtUri: String? = null,
    val audioName: String? = null,
    val srtName: String? = null,
    val lineIndex: Int = 0,
    val mode: String = PlayMode.CONTINUOUS.name,
    val speed: Float = 1f,
    val positionMs: Long? = null,
    val listening: Boolean = false,
    val filesUnlinked: Boolean = false,
) {
    internal val hasFiles get() = audioUri != null && srtUri != null

    /** A rediscovered edition may have moved. A manual replacement at a new URI starts over. */
    internal fun withRecording(files: AudioState, selected: AudioState?, lastIndex: Int): AudioState {
        val chosen = selected ?: files
        val sameNames = selected == null && audioName != null && srtName != null &&
            audioName == files.audioName && srtName == files.srtName
        val resume = sameNames || (audioUri == chosen.audioUri && srtUri == chosen.srtUri)
        return withFilesFrom(files).copy(
            lineIndex = if (resume) lineIndex.coerceIn(0, lastIndex) else 0,
            positionMs = positionMs.takeIf { resume },
            filesUnlinked = false,
        )
    }

    internal fun withFilesFrom(selection: AudioState) = copy(
        audioUri = selection.audioUri,
        audioName = selection.audioName,
        srtUri = selection.srtUri,
        srtName = selection.srtName,
    )
}

object AudioStore {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun fileFor(context: Context, bookKey: String): File {
        val dir = File(context.filesDir, "audiobook")
        val safe = java.util.UUID.nameUUIDFromBytes(bookKey.toByteArray()).toString()
        return File(dir, "$safe.json")
    }

    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    // Deleting a book invalidates its open readers, including late saves from release().
    internal class Session(val bookKey: String)
    private val pending = WeakHashMap<Session, AudioState?>()

    @Synchronized
    internal fun open(bookKey: String): Session =
        pending.keys.firstOrNull { it.bookKey == bookKey } ?: Session(bookKey).also { pending[it] = null }

    private fun read(context: Context, key: String): AudioState? = runCatching {
        json.decodeFromString<AudioState>(AtomicFile(fileFor(context, key)).readFully().decodeToString())
    }.getOrNull()

    private fun AudioState.namesVolume(fileName: String): Boolean {
        val stem = LocalVolumeOrder.stripEpubExtension(fileName)
        return stem.equals(audioName?.substringBeforeLast('.'), true) &&
            stem.equals(srtName?.substringBeforeLast('.'), true)
    }

    // Resolve against the actual EPUB filename. Reconstructing it from a media name
    // changes the case-sensitive cache key for extensions such as .EPUB.
    private suspend fun migrateVolume(context: Context, bookKey: String): AudioState? {
        val hash = bookKey.substringAfter("/volumes/", "")
        if (hash.isEmpty()) return null
        val series = bookKey.substringBefore("/volumes/")
        val legacy = read(context, series) ?: return null
        val volumes = withContext(Dispatchers.IO) { LocalNovelFiles.listVolumeFiles(context, series) }
        val volume = volumes.singleOrNull { LocalNovelFiles.volumeHash(it.fileName) == hash } ?: return null
        // An explicit unlink has no pair of filenames. Preserve it for a single book,
        // but never assign a sibling's links or position based on folder order.
        val unlinked = legacy.filesUnlinked && volumes.size == 1
        if (!unlinked && volumes.singleOrNull { legacy.namesVolume(it.fileName) } != volume) return null
        // The writer was free to process saves and deletions during the provider lookup.
        read(context, bookKey)?.let { return it }
        if (read(context, series) != legacy) return null
        if (write(context, bookKey, legacy)) deleteKeys(context, setOf(series))
        return legacy
    }

    suspend fun load(context: Context, bookKey: String, default: () -> AudioState = { AudioState() }): AudioState = withContext(writer) {
        val state = read(context, bookKey) ?: migrateVolume(context, bookKey) ?: default()
        if (state.mode == "QUOTES") state.copy(mode = PlayMode.MANUAL.name) else state
    }

    @Synchronized
    internal fun save(context: Context, session: Session, state: AudioState) {
        if (session !in pending) return
        val app = context.applicationContext
        if (pending.put(session, state) != null) return
        writer.executor.execute {
            val latest = synchronized(this) {
                pending[session]?.also { pending[session] = null }
            } ?: return@execute
            write(app, session.bookKey, latest)
        }
    }

    suspend fun delete(context: Context, bookKeys: Set<String>) {
        if (bookKeys.isEmpty()) return
        withContext(writer + NonCancellable) { deleteKeys(context, bookKeys) }
    }

    internal suspend fun deleteVolume(context: Context, series: String, fileName: String) {
        withContext(writer + NonCancellable) {
            val keys = mutableSetOf("$series/volumes/${LocalNovelFiles.volumeHash(fileName)}")
            if (read(context, series)?.namesVolume(fileName) == true) keys += series
            deleteKeys(context, keys)
        }
    }

    private fun deleteKeys(context: Context, bookKeys: Set<String>) {
        synchronized(this) { pending.keys.removeAll { it.bookKey in bookKeys } }
        for (key in bookKeys) AtomicFile(fileFor(context, key)).delete()
    }

    private fun write(context: Context, bookKey: String, state: AudioState): Boolean {
        return runCatching {
            val bytes = json.encodeToString(state).encodeToByteArray()
            val file = AtomicFile(fileFor(context, bookKey))
            val stream = file.startWrite()
            try {
                stream.write(bytes)
                file.finishWrite(stream)
            } catch (error: Throwable) {
                file.failWrite(stream)
                throw error
            }
        }.isSuccess
    }
}
