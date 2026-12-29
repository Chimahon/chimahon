package chimahon.novel.audio

import kotlin.math.abs

private val wordScripts = setOf(
    Character.UnicodeScript.LATIN,
    Character.UnicodeScript.GREEK,
    Character.UnicodeScript.CYRILLIC,
)

internal fun String.insideAudioWord(offset: Int): Boolean {
    if (offset !in 1 until length) return false
    fun letter(cp: Int) = Character.isDigit(cp) || Character.UnicodeScript.of(cp) in wordScripts
    return letter(codePointBefore(offset)) && letter(codePointAt(offset))
}

/** Keep word boundaries that would otherwise disappear when punctuation and spaces are stripped. */
internal class AudioText(value: String) {
    private val separated = BooleanArray(value.length + 1)
    val text = buildString {
        var start = 0
        for (gap in cueSeparators.findAll(value)) {
            append(value, start, gap.range.first)
            separated[length] = true
            start = gap.range.last + 1
        }
        append(value, start, value.length)
    }

    private fun boundary(at: Int) = separated[at] || !text.insideAudioWord(at)

    fun find(key: String, start: Int = 0): Int {
        var at = text.indexOf(key, start)
        while (at >= 0 && (!boundary(at) || !boundary(at + key.length))) {
            at = text.indexOf(key, at + 1)
        }
        return at
    }
}

/** Built once per subtitle text revision, shared by book, viewport and dictionary searches. */
internal class CueIndex(val lines: List<SrtLine>) {
    val keys = lines.map { it.matchText }
    val longest = keys.maxOfOrNull { it.length } ?: 0
    val indices = keys.indices.filter { keys[it].isNotEmpty() }.groupBy { keys[it] }
    private val byPrefix = indices.keys.groupBy { it.take(4) }
    private val prefixLengths = byPrefix.keys.map { it.length }.distinct().sorted().toIntArray()

    inline fun forEachMatch(text: String, at: Int, visit: (String) -> Unit) {
        for (size in prefixLengths) {
            if (at + size > text.length) break
            val candidates = byPrefix[text.substring(at, at + size)] ?: continue
            for (key in candidates) if (text.startsWith(key, at)) visit(key)
        }
    }

    fun cueAt(sentence: String, offset: Int, activeIndex: Int? = null): SrtLine? {
        if (longest == 0 || offset !in sentence.indices) return null
        val passage = AudioText(sentence)
        val key = passage.text
        val position = sentence.substring(0, offset).audioMatchText().length
        if (position >= key.length) return null
        val active = activeIndex?.coerceIn(lines.indices)
        // A nearby partial match must never override an exact (or ambiguously repeated) sentence.
        indices[key]?.let { exact ->
            val index = if (active == null) exact.singleOrNull() else exact.minBy { abs(it - active) }
            return index?.let(lines::get)
        }

        fun matches(index: Int): Boolean {
            val fragment = keys[index]
            if (fragment.isEmpty()) return false
            if (key in fragment) return AudioText(lines[index].text).find(key) >= 0
            val start = passage.find(fragment)
            return start >= 0 && position in start until start + fragment.length &&
                passage.find(fragment, start + 1) < 0
        }

        if (active == null) return lines.indices.singleOrNull(::matches)?.let(lines::get)
        for (distance in 0..maxOf(active, lines.lastIndex - active)) {
            val left = active - distance
            val right = active + distance
            if (left >= 0 && matches(left)) return lines[left]
            if (distance > 0 && right < lines.size && matches(right)) return lines[right]
        }
        return null
    }
}
