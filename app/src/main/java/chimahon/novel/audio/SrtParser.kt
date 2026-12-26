package chimahon.novel.audio

import chimahon.novel.data.readLimited
import org.jsoup.Jsoup

/** One subtitle line: text plus its time span in the audio, in milliseconds. */
data class SrtLine(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
) {
    internal val matchText by lazy { text.audioMatchText() }
}

internal val cueSeparators = Regex("""[\s\p{Z}\p{P}]+""")

internal fun String.audioMatchText(): String = replace(cueSeparators, "")

internal fun List<SrtLine>.cueAt(sentence: String, offset: Int, activeIndex: Int? = null): SrtLine? {
    if (isEmpty() || offset !in sentence.indices) return null
    val text = sentence.audioMatchText()
    val position = sentence.substring(0, offset).audioMatchText().length
    if (position >= text.length) return null

    fun matches(cue: SrtLine): Boolean {
        val fragment = cue.matchText
        if (fragment.isEmpty()) return false
        if (text in fragment) return true
        val start = text.indexOf(fragment)
        // A repeated fragment within this sentence cannot identify a unique recording.
        return start >= 0 && position in start until start + fragment.length &&
            text.indexOf(fragment, start + 1) < 0
    }

    // Without a playback position, repeated dialogue cannot identify a unique recording.
    if (activeIndex == null) return singleOrNull(::matches)

    // Repeated dialogue elsewhere in the book is most likely to be the nearby cue.
    val active = activeIndex.coerceIn(indices)
    for (distance in 0..maxOf(active, lastIndex - active)) {
        getOrNull(active - distance)?.let { if (matches(it)) return it }
        if (distance > 0) getOrNull(active + distance)?.let { if (matches(it)) return it }
    }
    return null
}

object SrtParser {
    internal const val MAX_BYTES = 4 * 1024 * 1024

    internal suspend fun readText(input: java.io.InputStream): String {
        val bytes = input.readLimited(MAX_BYTES, "Subtitle file exceeds 4 MiB")
        return when {
            bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() ->
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() ->
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            else -> String(bytes, Charsets.UTF_8)
        }
    }

    private val TIME_LINE = Regex(
        """(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})""",
    )
    private val ASS_TAG = Regex("""\{\\[^}]*\}""")

    /**
     * Parses SRT text. Tolerant on purpose: BOM, CRLF, missing or non-numeric
     * counters, "." instead of "," in times, styling tags. Blocks without a valid
     * time line are skipped. Result is sorted by start time and re-indexed from 0.
     */
    fun parse(raw: String): List<SrtLine> {
        val text = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val result = ArrayList<SrtLine>()

        for (block in text.split(Regex("\n[ \t]*\n"))) {
            val rows = block.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            if (rows.isEmpty()) continue

            val timeRowIndex = rows.indexOfFirst { TIME_LINE.containsMatchIn(it) }
            if (timeRowIndex < 0) continue
            val match = TIME_LINE.find(rows[timeRowIndex]) ?: continue
            val g = match.groupValues

            val start = toMs(g[1], g[2], g[3], g[4])
            val end = toMs(g[5], g[6], g[7], g[8])

            val content = rows.drop(timeRowIndex + 1)
                .joinToString(" ") { clean(it) }
                .trim()
            if (content.isEmpty() || end <= start) continue

            result += SrtLine(index = 0, startMs = start, endMs = end, text = content)
        }

        return result
            .sortedBy { it.startMs }
            .mapIndexed { i, line -> line.copy(index = i) }
    }

    private fun clean(row: String): String {
        val text = row.replace(ASS_TAG, "").trim()
        return if ('<' in text || '&' in text) Jsoup.parseBodyFragment(text).body().text() else text
    }

    private fun toMs(h: String, m: String, s: String, frac: String): Long {
        // "5" means 500 ms, "05" means 50 ms: pad on the right to 3 digits.
        val millis = frac.padEnd(3, '0').take(3).toLong()
        return h.toLong() * 3_600_000L + m.toLong() * 60_000L + s.toLong() * 1_000L + millis
    }
}
