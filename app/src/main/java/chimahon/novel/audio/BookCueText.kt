package chimahon.novel.audio

import org.jsoup.Jsoup

internal fun audioBody(html: String) = Jsoup.parse(html).body().apply {
    select("rt,rp,script,style").remove()
}

/** Matches locally available book text to cue indices. Audio and timing stay attached to the original cue. */
internal class BookCueText(lines: List<SrtLine>) {
    private val keys = lines.map { it.text.audioMatchText() }
    private val indices = keys.indices.filter { keys[it].isNotEmpty() }.groupBy { keys[it] }
    private val byPrefix = indices.keys.groupBy { it.take(4) }
    private val prefixLengths = byPrefix.keys.map { it.length }.distinct()
    private val matches = mutableMapOf<String, String?>()
    private val between = mutableMapOf<Int, String?>()

    private var firstCue: Int? = null

    fun addChapter(html: String): Int? {
        firstCue = null
        val body = audioBody(html)
        for (node in body.getAllElements().flatMap { it.textNodes() }) {
            if ('\n' in node.wholeText) node.text(node.wholeText.replace('\n', ' '))
        }
        body.select("p,div,li,h1,h2,h3,h4,h5,h6").forEach { it.appendText("\n") }
        var previous = ""
        var middle = ""
        for (line in body.wholeText().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }) {
            val key = matchFragments(line)
            // A single differing line between two unique, consecutive book anchors.
            val left = indices[previous]?.singleOrNull()
            val right = indices[key]?.singleOrNull()
            if (left != null && right == left + 2 && middle.isNotEmpty()) {
                val cue = keys[left + 1]
                val passage = middle.audioMatchText()
                if (passage.length in maxOf(1, cue.length / 2)..(cue.length * 2) &&
                    (cue.commonPrefixWith(passage).length >= 2 || cue.commonSuffixWith(passage).length >= 2)
                ) {
                    between.record(left + 1, middle)
                }
            }
            previous = middle.audioMatchText()
            middle = line
        }
        return firstCue
    }

    private fun matchFragments(line: String): String {
        val offsets = IntArray(line.length)
        val key = buildString {
            for (part in cueSeparators.splitToSequence(line)) {
                // Map each retained UTF-16 character back to its book offset.
                if (part.isEmpty()) continue
                val start = line.indexOf(part, if (isEmpty()) 0 else offsets[length - 1] + 1)
                for (i in part.indices) offsets[length + i] = start + i
                append(part)
            }
        }
        for (i in key.indices) {
            for (size in prefixLengths) {
                if (i + size > key.length) continue
                val candidates = byPrefix[key.substring(i, i + size)] ?: continue
                for (cue in candidates) {
                    if (!key.startsWith(cue, i)) continue
                    val end = i + cue.length
                    var startOffset = offsets[i]
                    var endOffset = offsets[end - 1] + 1
                    if (insideWord(line, startOffset) || insideWord(line, endOffset)) continue
                    if (firstCue == null) firstCue = indices[cue]?.singleOrNull()
                    if (i == 0) {
                        startOffset = 0
                    } else {
                        while (startOffset > offsets[i - 1] + 1 && line[startOffset - 1] in openingMarks) startOffset--
                    }
                    val limit = if (end == key.length) line.length else offsets[end]
                    while (endOffset < limit && line[endOffset] !in openingMarks) endOffset++
                    matches.record(cue, line.substring(startOffset, endOffset).trim())
                }
            }
        }
        return key
    }

    private fun insideWord(line: String, offset: Int): Boolean {
        if (offset !in 1 until line.length) return false
        fun Char.isWordLetter() = isDigit() || Character.UnicodeScript.of(code) in wordScripts
        return line[offset - 1].isWordLetter() && line[offset].isWordLetter()
    }

    private val wordScripts = setOf(Character.UnicodeScript.LATIN, Character.UnicodeScript.GREEK, Character.UnicodeScript.CYRILLIC)
    private val openingMarks = "「『（〈《【“‘(["

    // Different renderings of repeated words are ambiguous without more context.
    private fun <K> MutableMap<K, String?>.record(key: K, text: String) {
        if (key !in this) {
            put(key, text)
        } else if (get(key) != text) {
            put(key, null)
        }
    }

    fun result(): Map<Int, String> = buildMap {
        this@BookCueText.keys.forEachIndexed { index, key ->
            (between[index] ?: matches[key])?.let { put(index, it) }
        }
    }
}
