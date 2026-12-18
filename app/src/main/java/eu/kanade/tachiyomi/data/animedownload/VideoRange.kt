package eu.kanade.tachiyomi.data.animedownload

import java.io.IOException

private val contentRange = Regex("""bytes (\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)

/** The end is exclusive. A full response can stream without a known length. */
internal data class VideoRange(val start: Long, val end: Long, val total: Long) {
    fun isComplete(position: Long): Boolean {
        if (position <= start || end >= 0 && position != end) {
            throw IOException("Unexpected video length at byte $position, expected $end")
        }
        return total < 0 || position == total
    }
}

internal fun videoRange(
    code: Int,
    header: String?,
    length: Long,
    offset: Long,
    expectedTotal: Long?,
): VideoRange {
    // A server ignoring Range is sending a fresh representation. Discard any partial copy.
    if (code == 200 && length != 0L) return VideoRange(0, length, length)
    if (code != 206) throw IOException("Unexpected video response (HTTP $code)")
    val (start, last, total) = contentRange.matchEntire(header.orEmpty().trim())
        ?.destructured ?: throw IOException("Missing or invalid Content-Range: $header")
    val firstByte = start.toLongOrNull() ?: throw IOException("Invalid range offset")
    val lastByte = last.toLongOrNull() ?: throw IOException("Invalid range end")
    val size = total.toLongOrNull() ?: throw IOException("Invalid video length")
    if (firstByte != offset || lastByte !in firstByte until size ||
        expectedTotal != null && size != expectedTotal || length >= 0 && length != lastByte - firstByte + 1
    ) {
        throw IOException("Inconsistent Content-Range: $header at byte $offset")
    }
    return VideoRange(firstByte, lastByte + 1, size)
}
