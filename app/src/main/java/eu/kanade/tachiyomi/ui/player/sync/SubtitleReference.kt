package eu.kanade.tachiyomi.ui.player.sync

import eu.kanade.tachiyomi.ui.player.utils.isImageSubtitleCodec
import java.io.File
import java.net.URI
import java.util.Locale
import kotlin.math.abs

internal data class SyncTrack(
    val id: Int,
    val title: String,
    val language: String = "",
    val filename: String? = null,
    val external: Boolean = filename != null,
    val codec: String? = null,
    val forced: Boolean = false,
    val default: Boolean = false,
    val ffIndex: Int? = null,
)

internal data class SubtitleReference(val track: SyncTrack, val map: String)

private val partial = Regex(
    """(?i)\b(signs?|songs?|lyrics?|forced|karaoke|commentary|op|ed|s\s*&\s*s)\b|signs?\s*and\s*songs?""",
)
private val full = Regex("""(?i)\b(full|dialogue|dialog|complete|sdh|cc)\b""")
private val english = Regex("""(?i)\b(en|eng|english)\b""")

/** Only embedded streams and sidecars supplied with this video can be timing references. */
internal fun subtitleReferences(
    tracks: List<SyncTrack>,
    supplied: List<Pair<String, String>>,
    target: SyncTrack,
): List<SubtitleReference> {
    var ordinal = 0
    val ranked = mutableListOf<Pair<Int, SubtitleReference>>()
    fun consider(track: SyncTrack, map: String) {
        if (track.id == target.id || track.forced || isImageSubtitleCodec(track.codec)) return
        if (track.filename != null && track.filename == target.filename) return
        val title = (track.title + " " + track.language).replace('_', ' ')
        if (partial.containsMatchIn(title)) return
        var score = if (full.containsMatchIn(title)) 8 else 0
        if (english.containsMatchIn(title)) score += 4
        if (track.default) score += 2
        // A standalone VTT/SRT avoids a second pass over the entire movie.
        if (track.external) score++
        ranked.add(score to SubtitleReference(track, map))
    }
    for (track in tracks) {
        if (track.external) continue
        // Count *all* embedded subtitles, including filtered bitmap/forced tracks.
        val map = track.ffIndex?.takeIf { it >= 0 }?.let { "0:$it" } ?: "0:s:$ordinal"
        ordinal++
        consider(track, map)
    }
    for ((url, label) in supplied.distinctBy { it.first }) {
        if (!url.isWebUrl()) continue
        val track = tracks.find { it.filename == url }
        consider(track?.copy(title = label + " " + track.title) ?: SyncTrack(-1, label, filename = url), "0:s:0")
    }
    return ranked.sortedByDescending { it.first }.map { it.second }
}

internal fun String.isWebUrl() = startsWith("https://", true) || startsWith("http://", true)

internal fun String.localPath(): String? = when {
    startsWith("file:", true) -> runCatching { File(URI(this)).absolutePath }.getOrNull()
    File(this).isAbsolute -> this
    else -> null
}

internal data class AudioTrack(
    val id: Int,
    val filename: String? = null,
    val external: Boolean = filename != null,
    val ffIndex: Int? = null,
)

internal data class AudioSource(val input: String, val map: String)

internal fun selectedAudioSource(
    tracks: List<AudioTrack>,
    selectedAid: Int?,
    videoInput: String?,
): AudioSource? {
    var ordinal = 0
    var fallback: AudioSource? = null
    for (track in tracks) {
        val source = if (track.external) {
            track.filename?.let { AudioSource(it, "0:a:0") }
        } else {
            val map = track.ffIndex?.takeIf { it >= 0 }?.let { "0:$it" } ?: "0:a:$ordinal"
            ordinal++
            videoInput?.let { AudioSource(it, map) }
        }
        if (source != null) {
            if (track.id == selectedAid) return source
            if (fallback == null) fallback = source
        }
    }
    return fallback
}

internal fun audioProbeStartsSeconds(positionSec: Double, durationSec: Double, windowSec: Int = 90): List<Double> {
    val validDuration = durationSec.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val maxStart = if (validDuration > windowSec) validDuration - windowSec else 0.0
    val clampedPos = positionSec.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val primary = if (validDuration > 0.0) {
        (clampedPos - windowSec / 2.0).coerceIn(0.0, maxStart)
    } else {
        (clampedPos - windowSec / 2.0).coerceAtLeast(0.0)
    }
    val secondary = if (validDuration <= 0.0) {
        primary + 120.0
    } else {
        listOf(
            (primary + 120.0).coerceAtMost(maxStart),
            (primary - 120.0).coerceAtLeast(0.0),
        ).firstOrNull { abs(it - primary) >= 30.0 }
    }
    return if (secondary != null && abs(secondary - primary) >= 30.0) {
        listOf(primary, secondary)
    } else {
        listOf(primary)
    }
}

private fun MutableList<String>.addInputArgs(
    input: String,
    headers: List<Pair<String, String>>,
    forceMpegTs: Boolean,
    caFile: String?,
) {
    addAll(listOf("-nostdin", "-loglevel", "error"))
    if (input.isWebUrl()) {
        addAll(listOf("-rw_timeout", "15000000", "-protocol_whitelist", "http,https,tcp,tls,crypto,data"))
        if (input.startsWith("https:", true) && caFile != null) {
            addAll(listOf("-tls_verify", "1", "-ca_file", caFile))
        }
        val safe = headers.filter { (key, value) ->
            key.isNotBlank() && key.none { it == '\r' || it == '\n' || it == ':' } &&
                value.none { it == '\r' || it == '\n' }
        }
        if (safe.isNotEmpty()) {
            addAll(listOf("-headers", safe.joinToString("") { (name, value) -> "$name: $value\r\n" }))
        }
        // Loopback also serves plain MKV/MP4 files. HLS-only options break those inputs.
        if (input.substringBefore('?').endsWith(".m3u8", true) || forceMpegTs) {
            addAll(listOf("-allowed_extensions", "ALL", "-allowed_segment_extensions", "ALL", "-extension_picky", "0"))
        }
        if (forceMpegTs) addAll(listOf("-force_mpegts", "1"))
    }
}

internal fun subtitleExtractionArgs(
    input: String,
    map: String,
    output: String,
    headers: List<Pair<String, String>>,
    forceMpegTs: Boolean,
    caFile: String?,
): Array<String> = buildList {
    addInputArgs(input, headers, forceMpegTs, caFile)
    addAll(listOf("-i", input, "-map", map, "-vn", "-an", "-dn"))
    addAll(listOf("-c:s", "srt", "-f", "srt", "-fs", "4194304", "-y", output))
}.toTypedArray()

internal fun audioExtractionArgs(
    input: String,
    map: String,
    startSeconds: Double,
    durationSeconds: Int,
    output: String,
    headers: List<Pair<String, String>>,
    forceMpegTs: Boolean,
    caFile: String?,
): Array<String> = buildList {
    addInputArgs(input, headers, forceMpegTs, caFile)
    if (startSeconds > 0.0) {
        addAll(listOf("-ss", String.format(Locale.ROOT, "%.3f", startSeconds)))
    }
    addAll(listOf("-i", input, "-map", map, "-vn", "-sn", "-dn", "-t", durationSeconds.toString()))
    addAll(listOf("-ac", "1", "-ar", SileroVad.SAMPLE_RATE.toString(), "-f", "s16le", "-fs", "6291456", "-y", output))
}.toTypedArray()
