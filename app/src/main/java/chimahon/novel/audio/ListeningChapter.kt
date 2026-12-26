package chimahon.novel.audio

import kotlin.math.abs

/** Search the rendered base text, retaining the renderer's source byte offsets for navigation and paint. */
internal class ListeningChapter(glyphs: IntArray) {
    private val starts = IntArray(glyphs.size / 2)
    private val ends = IntArray(starts.size)
    private val blocks = IntArray(starts.size)
    private val separated = BooleanArray(starts.size)
    private val text = buildString {
        var gap = true
        for (i in glyphs.indices step 4) {
            val cp = glyphs[i]
            val separator = Character.isWhitespace(cp) || Character.isSpaceChar(cp) ||
                Character.getType(cp) in punctuation
            if (separator) {
                gap = true
                continue
            }
            val start = length
            appendCodePoint(cp)
            for (j in start until length) {
                starts[j] = glyphs[i + 1]
                ends[j] = glyphs[i + 2]
                blocks[j] = glyphs[i + 3]
            }
            separated[start] = gap || start == 0 || blocks[start - 1] != blocks[start]
            gap = false
        }
    }

    data class Match(val line: Int, val at: Int, val source: IntRange)
    private fun match(line: Int, at: Int, length: Int) = Match(line, at, starts[at] until ends[at + length - 1])

    fun find(lines: List<SrtLine>, active: Int, visible: IntRange, ahead: Boolean, tapped: Boolean = false): Match? {
        val keys = lines.map { it.matchText }
        val longest = keys.maxOfOrNull { it.length } ?: return null
        // A line may straddle either edge of the viewport.
        val first = if (ahead) starts.upperBound(visible.last) else ends.upperBound(visible.first)
        val limit = if (ahead) text.length else starts.upperBound(visible.last)
        val begin = if (ahead) first else (first - longest + 1).coerceAtLeast(0)
        val window = text.substring(begin.coerceAtMost(text.length), (limit + longest).coerceAtMost(text.length))
        data class Candidate(val line: Int, val score: Int, val length: Int)
        val candidates = mutableMapOf<Int, Candidate>()
        for ((line, key) in keys.withIndex()) {
            if (key.isEmpty()) continue
            var pos = window.indexOf(key)
            while (pos >= 0) {
                val at = begin + pos
                val end = at + key.length
                pos = window.indexOf(key, pos + 1)
                if (at >= limit || end <= first || (ahead && starts[at] <= visible.last)) continue
                val score = listOf(
                    keys.getOrNull(line - 1)?.let { it.isNotEmpty() && text.startsWith(it, at - it.length) },
                    keys.getOrNull(line + 1)?.let { it.isNotEmpty() && text.startsWith(it, end) },
                ).count { it == true }
                if (score == 0) {
                    if (insideWord(at) || insideWord(end)) continue
                    if (!tapped && key.length < 3 && ((at > 0 && blocks[at - 1] == blocks[at]) ||
                            (end < text.length && blocks[end] == blocks[end - 1]))) continue
                }
                val old = candidates[at]
                if (old == null || score > old.score || (score == old.score && key.length > old.length)) {
                    candidates[at] = Candidate(line, score, key.length)
                } else if (score == old.score && key.length == old.length) {
                    // Only an explicit tap allows a best guess for otherwise identical dialogue.
                    if (!tapped) candidates[at] = old.copy(line = -1)
                    else if (abs(line - active) < abs(old.line - active)) candidates[at] = old.copy(line = line)
                }
            }
        }
        val best = candidates.entries.filter { it.value.line >= 0 }.minWithOrNull(
            compareBy<Map.Entry<Int, Candidate>> { !ahead && it.value.line != active }.thenBy { it.key },
        ) ?: return null
        return match(best.value.line, best.key, best.value.length)
    }

    private fun IntArray.upperBound(value: Int): Int {
        var lo = 0
        var hi = text.length
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (this[mid] <= value) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun insideWord(at: Int): Boolean {
        if (at !in 1 until text.length || separated[at]) return false
        fun letter(cp: Int) = Character.isDigit(cp) || Character.UnicodeScript.of(cp) in wordScripts
        return letter(text.codePointBefore(at)) && letter(text.codePointAt(at))
    }

    fun locate(line: Int, value: String, before: String, after: String, previous: Match?, advancing: Boolean): Match? {
        val key = value.audioMatchText()
        if (key.isEmpty()) return null
        var at = when {
            previous == null -> text.indexOf(key)
            line < previous.line -> text.lastIndexOf(key, previous.at - 1)
            else -> text.indexOf(key, previous.at + if (line > previous.line) 1 else 0)
        }
        if (at < 0 && !advancing) at = text.indexOf(key)
        if (at < 0) return null
        if (previous == null || abs(previous.line - line) > 1) {
            val left = before.audioMatchText()
            val right = after.audioMatchText()
            var best = 0
            var pos = text.indexOf(key)
            while (pos >= 0) {
                var l = 0
                var r = 0
                while (l < left.length && pos > l && text[pos - l - 1] == left[left.lastIndex - l]) l++
                while (r < right.length && pos + key.length + r < text.length && text[pos + key.length + r] == right[r]) r++
                if (l + r > best) {
                    at = pos
                    best = l + r
                }
                pos = text.indexOf(key, pos + 1)
            }
        }
        return match(line, at, key.length)
    }

    val lastSource get() = if (text.isEmpty()) -1 else ends[text.lastIndex] - 1

    private companion object {
        val punctuation = setOf(Character.DASH_PUNCTUATION, Character.START_PUNCTUATION, Character.END_PUNCTUATION,
            Character.CONNECTOR_PUNCTUATION, Character.OTHER_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION,
            Character.FINAL_QUOTE_PUNCTUATION).map { it.toInt() }.toSet()
        val wordScripts = setOf(Character.UnicodeScript.LATIN, Character.UnicodeScript.GREEK, Character.UnicodeScript.CYRILLIC)
    }
}
