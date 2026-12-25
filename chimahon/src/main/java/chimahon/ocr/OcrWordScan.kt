package chimahon.ocr

// Keep internal apostrophes and compounds together. OCR can flatten a line break
// after a hyphen to a space, so either half of "NEIGH- BORS" belongs to one word.
private const val LETTERS = """[\p{L}\p{M}\p{N}]++"""
private val word = Regex("""$LETTERS(?:(?:['‘’ʼ＇`´]|[-‐‑\u00ad][\s\p{Z}]*+)$LETTERS)*+""")
private const val MAX_WORDS = 8
private const val MAX_CHARACTERS = 80

/**
 * Start at the tapped word and include a bounded run of following words for
 * phrase lookup. The range refers to the original sentence, before preprocessing.
 */
fun ocrWordRange(text: String, tapOffset: Int): IntRange? {
    if (tapOffset !in text.indices || text[tapOffset].isWhitespace()) return null
    val words = word.findAll(text).iterator()
    for (first in words) {
        if (first.range.first > tapOffset) break
        if (tapOffset !in first.range) continue

        val start = first.range.first
        var end = first.range.last
        var count = 1
        while (count < MAX_WORDS && words.hasNext()) {
            val next = words.next().range
            if (next.last - start >= MAX_CHARACTERS) break
            if ((end + 1 until next.first).any { !text[it].isWhitespace() }) break
            end = next.last
            count++
        }
        return start..end
    }
    return null
}

/** Word resolution must never try "as so" between "as soon" and "as". */
internal fun wordSearchPrefixes(query: String): Sequence<String> = sequence {
    yield(query)
    val ends = word.findAll(query).map { it.range.last + 1 }.toList()
    for (end in ends.asReversed()) {
        if (end < query.length) yield(query.substring(0, end))
    }
}
