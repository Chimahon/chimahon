package eu.kanade.tachiyomi.ui.player.sync

import android.content.Context
import android.net.Uri
import com.arthenica.ffmpegkit.FFmpegKitConfig
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.ui.player.mining.FfmpegCommandResult
import eu.kanade.tachiyomi.ui.player.mining.FfmpegFailure
import eu.kanade.tachiyomi.ui.player.mining.FfmpegRunner
import eu.kanade.tachiyomi.ui.player.mining.NativeCleanup
import eu.kanade.tachiyomi.ui.player.mining.selectFfmpegRawInput
import eu.kanade.tachiyomi.ui.player.utils.SubtitleListTrack
import eu.kanade.tachiyomi.ui.player.utils.decodeSubtitleCues
import eu.kanade.tachiyomi.ui.player.utils.isImageSubtitleCodec
import eu.kanade.tachiyomi.util.system.toast
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

enum class SubtitleSyncMode {
    Auto,
    Subtitles,
    Audio,
}

/** One cancellable job per player. Only the player thread reads or changes mpv state. */
internal class SubtitleAutoSync(private val context: Context, private val scope: CoroutineScope) {
    private val busy = MutableStateFlow(false)
    val running = busy.asStateFlow()
    private var job: Job? = null
    private val copies = mutableListOf<File>()
    private val contentUris = ConcurrentHashMap<String, Uri>()

    fun rememberUri(path: String, uri: Uri) {
        if (uri.scheme == "content") contentUris[path] = uri
    }

    fun cancel() {
        job?.cancel()
    }

    fun reset() {
        job?.cancel()
        contentUris.clear()
        copies.forEach { it.delete() }
        copies.clear()
    }

    fun hasReference(slot: SubtitleListTrack, video: Video?): Boolean {
        val sid = if (slot == SubtitleListTrack.Primary) "sid" else "secondary-sid"
        val all = subtitleTracks()
        val selected = MPVLib.getPropertyString(sid)?.toIntOrNull()
        val target = all.find { it.id == selected } ?: return false
        val filename = target.filename ?: return false
        if (isImageSubtitleCodec(target.codec) || copies.any { it.absolutePath == filename }) return false
        return subtitleReferences(all, video?.subtitleTracks.orEmpty().map { it.url to it.lang }, target).isNotEmpty()
    }

    fun start(
        slot: SubtitleListTrack,
        video: Video?,
        fallbackHeaders: List<Pair<String, String>>,
        jimakuPath: String? = null,
        mode: SubtitleSyncMode = SubtitleSyncMode.Auto,
    ) {
        if (busy.value) {
            if (jimakuPath == null) job?.cancel()
            return
        }
        busy.value = true
        job = scope.launch {
            try {
                val message = withTimeoutOrNull(180_000) {
                    sync(slot, video, fallbackHeaders, jimakuPath, mode)
                } ?: MR.strings.player_subtitle_sync_failed
                val succeeded = message == MR.strings.player_subtitle_sync_done ||
                    message == MR.strings.player_subtitle_sync_audio_done
                if (jimakuPath == null || succeeded) context.toast(message)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Never log player paths, request headers or FFmpeg diagnostics containing signed URLs.
                if (jimakuPath == null) context.toast(MR.strings.player_subtitle_sync_failed)
            } finally {
                busy.value = false
            }
        }
    }

    private inline fun <T> readMpvTracks(type: String, build: (String, Int, String?, Boolean, Int?) -> T): List<T> =
        buildList {
            for (index in 0 until (MPVLib.getPropertyInt("track-list/count") ?: 0)) {
                val base = "track-list/$index"
                if (MPVLib.getPropertyString("$base/type") != type) continue
                val id = MPVLib.getPropertyInt("$base/id") ?: continue
                val filename = MPVLib.getPropertyString("$base/external-filename")?.takeIf { it.isNotBlank() }
                val external = filename != null || MPVLib.getPropertyBoolean("$base/external") == true
                val ffIndex = MPVLib.getPropertyInt("$base/ff-index")
                add(build(base, id, filename, external, ffIndex))
            }
        }

    private fun subtitleTracks(): List<SyncTrack> = readMpvTracks("sub") { base, id, filename, external, ffIndex ->
        fun text(key: String) = MPVLib.getPropertyString("$base/$key")?.takeIf { it.isNotBlank() }
        SyncTrack(
            id = id,
            title = text("title").orEmpty(),
            language = text("lang").orEmpty(),
            filename = filename,
            external = external,
            codec = text("codec"),
            forced = MPVLib.getPropertyBoolean("$base/forced") == true,
            default = MPVLib.getPropertyBoolean("$base/default") == true,
            ffIndex = ffIndex,
        )
    }

    private fun audioTracks(): List<AudioTrack> = readMpvTracks("audio") { _, id, filename, external, ffIndex ->
        AudioTrack(id = id, filename = filename, external = external, ffIndex = ffIndex)
    }

    private suspend fun sync(
        slot: SubtitleListTrack,
        video: Video?,
        fallbackHeaders: List<Pair<String, String>>,
        jimakuPath: String?,
        mode: SubtitleSyncMode,
    ): StringResource {
        val primary = slot == SubtitleListTrack.Primary
        val sid = if (primary) "sid" else "secondary-sid"
        val delayKey = if (primary) "sub-delay" else "secondary-sub-delay"
        val path = MPVLib.getPropertyString("path")
        val all = subtitleTracks()
        val selected = MPVLib.getPropertyString(sid)?.toIntOrNull()
        val target = all.find { it.id == selected }
        val filename = target?.filename ?: return MR.strings.player_subtitle_sync_external
        if (jimakuPath != null && filename != jimakuPath) return MR.strings.player_subtitle_sync_external
        if (isImageSubtitleCodec(target.codec) || copies.any { it.absolutePath == filename }) {
            return MR.strings.player_subtitle_sync_external
        }
        val references = subtitleReferences(all, video?.subtitleTracks.orEmpty().map { it.url to it.lang }, target)
        if (mode == SubtitleSyncMode.Subtitles && references.isEmpty()) return MR.strings.player_subtitle_sync_missing
        val originalDelay = MPVLib.getPropertyDouble(delayKey)
        val speed = MPVLib.getPropertyDouble("sub-speed")
        fun stillCurrent() = MPVLib.getPropertyString("path") == path &&
            MPVLib.getPropertyString(sid)?.toIntOrNull() == target.id &&
            MPVLib.getPropertyDouble(delayKey) == originalDelay && MPVLib.getPropertyDouble("sub-speed") == speed &&
            subtitleTracks().any { it.id == target.id && it.filename == filename }

        val videoInput = selectFfmpegRawInput(path, video?.videoUrl)
        val audioSource = selectedAudioSource(
            audioTracks(),
            MPVLib.getPropertyString("aid")?.toIntOrNull(),
            videoInput,
        )
        val wantsAudio = mode == SubtitleSyncMode.Audio || (mode == SubtitleSyncMode.Auto && references.isEmpty())
        if (wantsAudio && audioSource == null) {
            return if (mode == SubtitleSyncMode.Audio) {
                MR.strings.player_subtitle_sync_no_audio
            } else {
                MR.strings.player_subtitle_sync_missing
            }
        }
        val positionSec = MPVLib.getPropertyDouble("time-pos") ?: 0.0
        val durationSec = MPVLib.getPropertyDouble("duration") ?: 0.0

        val extractor = SubtitleExtractor(
            context,
            videoInput,
            video?.headers?.toList() ?: fallbackHeaders,
            video?.ffmpegStreamArgs.orEmpty().any { it.first == "force_mpegts" && it.second == "1" },
            contentUris,
        )
        val uri = contentUris[filename]
        val document = withContext(Dispatchers.IO) {
            when {
                uri != null -> context.contentResolver.openInputStream(uri)?.let(SubtitleDocument::read)
                filename.isWebUrl() -> extractor.extract(filename, "0:s:0")
                else -> filename.localPath()?.let { SubtitleDocument.read(File(it).inputStream()) }
            }
        } ?: return MR.strings.player_subtitle_sync_external

        // Try already decoded cues first. In particular, dual-subtitle users shouldn't have
        // to stream the movie a second time when the other track is fully loaded.
        val otherSid = MPVLib.getPropertyString(if (primary) "secondary-sid" else "sid")?.toIntOrNull()
        val raw = if (!wantsAudio && references.any { it.track.id == otherSid }) {
            MPVLib.getPropertyString(if (primary) "secondary-sub-lines" else "sub-lines")
        } else {
            null
        }
        var usedAudio = false
        val alignment = if (!wantsAudio) {
            withContext(Dispatchers.IO) {
                val coroutine = currentCoroutineContext()
                fun match(cues: List<CueTime>) = SubtitleAligner.align(document.cues, cues) { coroutine.ensureActive() }
                if (!raw.isNullOrBlank()) {
                    val times = decodeSubtitleCues(raw, Json { ignoreUnknownKeys = true }).mapNotNull { cue ->
                        val end = cue.endPositionSeconds ?: return@mapNotNull null
                        CueTime((cue.positionSeconds * 1000).toLong(), (end * 1000).toLong())
                    }
                    match(times)?.let { return@withContext it }
                }
                // At most one pass over a potentially very large remote video.
                var scannedVideo = false
                for (reference in references.take(3)) {
                    val input = reference.track.filename ?: videoInput ?: continue
                    if (!reference.track.external && input.isWebUrl()) {
                        if (scannedVideo) continue
                        scannedVideo = true
                    }
                    val cues = extractor.extract(input, reference.map)?.cues ?: continue
                    match(cues)?.let { return@withContext it }
                }
                null
            }
        } else {
            var vad: SileroVad? = null
            var result: SubtitleAlignment? = null
            for (startSec in audioProbeStartsSeconds(positionSec, durationSec)) {
                val pcm = withContext(Dispatchers.IO) {
                    extractor.extractAudioPcm(audioSource!!.input, audioSource.map, startSec)
                } ?: continue
                val matched = withContext(Dispatchers.Default) {
                    val coroutine = currentCoroutineContext()
                    val scorer = vad ?: SileroVad.load(context).also { vad = it }
                    val probs = scorer.score(pcm) { coroutine.ensureActive() }
                    AudioSubtitleAligner.align(
                        document.cues,
                        probs,
                        (startSec * 1000.0).toLong(),
                    ) { coroutine.ensureActive() }
                }
                if (matched != null) {
                    usedAudio = true
                    result = matched
                    break
                }
            }
            result
        } ?: return if (wantsAudio) {
            MR.strings.player_subtitle_sync_audio_poor_match
        } else {
            MR.strings.player_subtitle_sync_poor_match
        }

        if (!stillCurrent()) throw CancellationException()
        val name = target.title.ifBlank { uri?.lastPathSegment ?: File(filename.substringBefore('?')).name }
        val output = File.createTempFile("synced-", ".${document.extension}", context.cacheDir)
        var applied = false
        try {
            withContext(Dispatchers.IO) { document.write(output, alignment) }
            if (!stillCurrent()) throw CancellationException()
            val label = context.stringResource(MR.strings.player_subtitle_sync_label, name)
            MPVLib.command(arrayOf("sub-add", output.absolutePath, "auto", label, target.language))
            // sub-add may finish asynchronously. Select only our own copy, in the requested slot.
            val loaded = withTimeoutOrNull(3000) {
                var found = subtitleTracks().find { it.filename == output.absolutePath }
                while (found == null) {
                    delay(50)
                    found = subtitleTracks().find { it.filename == output.absolutePath }
                }
                found
            } ?: return MR.strings.player_subtitle_sync_failed
            if (!stillCurrent()) {
                MPVLib.command(arrayOf("sub-remove", loaded.id.toString()))
                throw CancellationException()
            }
            MPVLib.setPropertyInt(sid, loaded.id)
            if (MPVLib.getPropertyString(sid)?.toIntOrNull() != loaded.id) return MR.strings.player_subtitle_sync_failed
            MPVLib.setPropertyDouble(delayKey, 0.0)
            if (primary) MPVLib.setPropertyDouble("sub-speed", 1.0)
            copies += output
            applied = true
            return if (usedAudio) MR.strings.player_subtitle_sync_audio_done else MR.strings.player_subtitle_sync_done
        } finally {
            if (!applied) output.delete()
        }
    }
}

private class SubtitleExtractor(
    private val context: Context,
    private val videoInput: String?,
    private val headers: List<Pair<String, String>>,
    private val forceMpegTs: Boolean,
    private val contentUris: Map<String, Uri>,
) {
    suspend fun extract(input: String, map: String): SubtitleDocument? = runFfmpeg(
        input = input,
        prefix = "reference-",
        suffix = ".srt",
        maxBytes = 4L * 1024 * 1024,
        buildArgs = { source, output, ca ->
            subtitleExtractionArgs(
                input = source,
                map = map,
                output = output,
                headers = requestHeaders(input),
                forceMpegTs = input == videoInput && forceMpegTs,
                caFile = ca,
            )
        },
        parse = { SubtitleDocument.read(it.inputStream()) },
    ).first

    suspend fun extractAudioPcm(input: String, map: String, startSeconds: Double, durationSeconds: Int = 90): ShortArray? {
        suspend fun attempt(streamMap: String) = runFfmpeg(
            input = input,
            prefix = "audio-sync-",
            suffix = ".pcm",
            maxBytes = 6L * 1024 * 1024,
            buildArgs = { source, output, ca ->
                audioExtractionArgs(
                    input = source,
                    map = streamMap,
                    startSeconds = startSeconds,
                    durationSeconds = durationSeconds,
                    output = output,
                    headers = requestHeaders(input),
                    forceMpegTs = input == videoInput && forceMpegTs,
                    caFile = ca,
                )
            },
            parse = { file ->
                val bytes = file.readBytes()
                if (bytes.size < 2) return@runFfmpeg null
                val samples = ShortArray(bytes.size / 2)
                ByteBuffer.wrap(bytes, 0, samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
                samples
            },
        )
        val (primary, failure) = attempt(map)
        if (primary != null) return primary
        if (failure == FfmpegFailure.STREAM_MAPPING && map != "0:a:0") {
            return attempt("0:a:0").first
        }
        return null
    }

    private suspend fun <T> runFfmpeg(
        input: String,
        prefix: String,
        suffix: String,
        maxBytes: Long,
        buildArgs: (source: String, output: String, caFile: String?) -> Array<String>,
        parse: (File) -> T?,
    ): Pair<T?, FfmpegFailure?> {
        val resolvedInput = contentUris[input]?.toString() ?: input
        val source = when {
            resolvedInput.startsWith("content://") -> FFmpegKitConfig.getSafParameterForRead(context, Uri.parse(resolvedInput))
            resolvedInput.isWebUrl() -> resolvedInput
            else -> resolvedInput.localPath()
        } ?: return null to null
        val output = File.createTempFile(prefix, suffix, context.cacheDir)
        val cleanup = NativeCleanup(output::delete)
        try {
            val ca = File(context.filesDir, "cacert.pem").takeIf { it.isFile }?.absolutePath
            val result = FfmpegRunner.ffmpeg(buildArgs(source, output.absolutePath, ca), cleanup::nativeFinished)
            if (result !is FfmpegCommandResult.Success) {
                val failure = (result as? FfmpegCommandResult.FfmpegFailed)?.failure
                return null to failure
            }
            if (output.length() !in 1 until maxBytes) return null to null
            return parse(output) to null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            cleanup.nativeFinished()
            return null to null
        } finally {
            cleanup.release()
        }
    }

    private fun requestHeaders(input: String): List<Pair<String, String>> {
        if (!input.isWebUrl()) return emptyList()
        val origin = videoInput?.toHttpUrlOrNull()
        val destination = input.toHttpUrlOrNull() ?: return emptyList()
        if (origin != null && origin.host == destination.host &&
            origin.scheme == destination.scheme && origin.port == destination.port
        ) {
            return headers
        }
        // A third-party CDN should never receive cookies or authorization intended for the video.
        return headers.filter { it.first.lowercase() in setOf("referer", "origin", "user-agent", "accept") }
    }
}
