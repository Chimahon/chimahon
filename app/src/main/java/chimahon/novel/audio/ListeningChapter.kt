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

    data class Match(val line: Int, val at: Int, val source: IntRange) {
        fun canAdvanceTo(next: Int, visible: IntRange) = next > line && !visible.isEmpty() &&
            source.first <= visible.last && source.last >= visible.first
    }

    private fun match(line: Int, at: Int, length: Int) = Match(line, at, starts[at] until ends[at + length - 1])

    fun find(cues: CueIndex, active: Int, visible: IntRange, ahead: Boolean, tapped: Boolean = false): Match? {
        if (text.isEmpty() || cues.longest == 0) return null
        // A line may straddle either edge of the viewport.
        val first = if (ahead) starts.upperBound(visible.last) else ends.upperBound(visible.first)
        val limit = if (ahead) text.length else starts.upperBound(visible.last)
        val begin = if (ahead) first else (first - cues.longest + 1).coerceAtLeast(0)
        var earliest: Match? = null
        for (at in begin until limit) {
            if (insideWord(at)) continue
            var bestLine = -1
            var bestScore = -1
            var bestLength = 0
            cues.forEachMatch(text, at) { key ->
                val end = at + key.length
                if (end <= first || insideWord(end)) return@forEachMatch
                for (line in cues.indices.getValue(key)) {
                    val before = cues.keys.getOrNull(line - 1)
                    val after = cues.keys.getOrNull(line + 1)
                    var score = 0
                    if (!before.isNullOrEmpty() && text.startsWith(before, at - before.length)) score++
                    if (!after.isNullOrEmpty() && text.startsWith(after, end)) score++
                    if (score == 0 && !tapped && key.length < 3 &&
                        ((at > 0 && blocks[at - 1] == blocks[at]) ||
                            (end < text.length && blocks[end] == blocks[end - 1]))
                    ) continue
                    if (score > bestScore || (score == bestScore && key.length > bestLength)) {
                        bestLine = line
                        bestScore = score
                        bestLength = key.length
                    } else if (score == bestScore && key.length == bestLength) {
                        // Only an explicit tap allows a best guess for identical dialogue.
                        if (!tapped) bestLine = -1
                        else if (abs(line - active) < abs(bestLine - active)) bestLine = line
                    }
                }
            }
            if (bestLine < 0) continue
            if (ahead || bestLine == active) return match(bestLine, at, bestLength)
            if (earliest == null) earliest = match(bestLine, at, bestLength)
        }
        return earliest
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

    private fun insideWord(at: Int) = at in 1 until text.length && !separated[at] && text.insideAudioWord(at)

    private fun occurrence(key: String, from: Int, backwards: Boolean = false): Int {
        var start = from
        while (true) {
            val at = if (backwards) text.lastIndexOf(key, start) else text.indexOf(key, start)
            if (at < 0 || (!insideWord(at) && !insideWord(at + key.length))) return at
            start = at + if (backwards) -1 else 1
        }
    }

    fun locate(line: Int, value: String, before: String, after: String, previous: Match?, advancing: Boolean): Match? {
        val key = value.audioMatchText()
        if (key.isEmpty()) return null
        var at = when {
            previous == null -> occurrence(key, 0)
            line < previous.line -> occurrence(key, previous.at - 1, backwards = true)
            else -> occurrence(key, previous.at + if (line > previous.line) 1 else 0)
        }
        if (at < 0 && !advancing) at = occurrence(key, 0)
        if (at < 0) return null
        if (!advancing && (previous == null || abs(previous.line - line) > 1)) {
            val left = before.audioMatchText()
            val right = after.audioMatchText()
            var best = 0
            var pos = occurrence(key, 0)
            while (pos >= 0) {
                var l = 0
                var r = 0
                while (l < left.length && pos > l && text[pos - l - 1] == left[left.lastIndex - l]) l++
                while (r < right.length && pos + key.length + r < text.length && text[pos + key.length + r] == right[r]) r++
                if (l + r > best) {
                    at = pos
                    best = l + r
                }
                pos = occurrence(key, pos + 1)
            }
        }
        return match(line, at, key.length)
    }

    val lastSource get() = if (text.isEmpty()) -1 else ends[text.lastIndex] - 1

    private companion object {
        val punctuation = setOf(Character.DASH_PUNCTUATION, Character.START_PUNCTUATION, Character.END_PUNCTUATION,
            Character.CONNECTOR_PUNCTUATION, Character.OTHER_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION,
            Character.FINAL_QUOTE_PUNCTUATION).map { it.toInt() }.toSet()
    }
}
