package eu.kanade.tachiyomi.ui.player.sync

import java.io.File
import java.io.InputStream
import java.util.Locale

/** Replace only timestamps. Preserve styling, positioning, line breaks and the original text encoding. */
internal class SubtitleDocument private constructor(
    private val content: String,
    private val times: List<MatchResult>,
    val cues: List<CueTime>,
    private val ass: Boolean,
) {
    val extension: String
        get() = when {
            ass -> "ass"
            "WEBVTT" in content.take(16) -> "vtt"
            else -> "srt"
        }

    fun write(file: File, alignment: SubtitleAlignment) {
        // ISO-8859-1 gives a reversible byte-to-char mapping, even for Shift-JIS text.
        file.bufferedWriter(Charsets.ISO_8859_1).use { writer ->
            var pos = 0
            for ((index, match) in times.withIndex()) {
                val cue = alignment.apply(cues[index])
                val start = match.groups[1]!!.range
                val end = match.groups[2]!!.range
                val separator = if (ass || '.' in match.groupValues[1]) '.' else ','
                writer.write(content, pos, start.first - pos)
                writer.write(timestamp(cue.start, separator))
                writer.write(content, start.last + 1, end.first - start.last - 1)
                writer.write(timestamp(cue.end, separator))
                pos = end.last + 1
            }
            writer.write(content, pos, content.length - pos)
        }
    }

    private fun timestamp(ms: Long, separator: Char): String {
        val format = if (ass) "%d:%02d:%02d.%02d" else "%02d:%02d:%02d$separator%03d"
        val t = if (ass) (ms + 5) / 10 * 10 else ms
        val fraction = if (ass) t % 1000 / 10 else t % 1000
        return String.format(Locale.ROOT, format, t / 3600000, t / 60000 % 60, t / 1000 % 60, fraction)
    }

    companion object {
        private const val MAX_BYTES = 4 * 1024 * 1024
        private const val TIME = """((?:\d{1,3}:)?[0-5]\d:[0-5]\d[.,]\d{2,3})"""
        private val dialogue = Regex("""(?im)^Dialogue:[^,\r\n]*,[ \t]*$TIME[ \t]*,[ \t]*$TIME(?=,)""")
        private val arrow = Regex("""(?m)^[ \t]*$TIME[ \t]+-->[ \t]+$TIME(?=[ \t\r\n]|$)""")

        private fun millis(value: String): Long {
            val parts = value.split(':', '.', ',')
            val hours = if (parts.size == 4) parts[0].toLong() else 0L
            return hours * 3600000 + parts[parts.size - 3].toLong() * 60000 +
                parts[parts.size - 2].toLong() * 1000 + parts.last().padEnd(3, '0').toLong()
        }

        fun read(input: InputStream): SubtitleDocument? {
            val content = input.bufferedReader(Charsets.ISO_8859_1).use { reader ->
                val buffer = CharArray(8192)
                buildString {
                    while (true) {
                        val n = reader.read(buffer)
                        if (n < 0) break
                        if (length + n > MAX_BYTES) return null
                        append(buffer, 0, n)
                    }
                }
            }
            val ass = dialogue.containsMatchIn(content)
            val times = (if (ass) dialogue else arrow).findAll(content).take(10_001).toList()
            if (times.isEmpty() || times.size > 10_000) return null
            val cues = times.map { CueTime(millis(it.groupValues[1]), millis(it.groupValues[2])) }
            return SubtitleDocument(content, times, cues, ass)
        }
    }
}
