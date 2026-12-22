package eu.kanade.tachiyomi.ui.controller

import android.content.Context
import chimahon.DictionaryRepository
import chimahon.anki.AnkiProfile
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryPaths
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.text.BreakIterator
import java.util.Locale

/**
 * What tells words apart.
 *
 * @param matchLength how many code points at the start of a text the longest word in the dictionaries takes
 */
class WordFinder(val locale: Locale, val matchLength: (String) -> Int)

/** Finds the same words as a lookup with [profile]. */
fun Context.wordFinder(profile: AnkiProfile): WordFinder {
    val paths = getDictionaryPaths(this, profile)
    val repository = Injekt.get<DictionaryRepository>()
    return WordFinder(Locale.forLanguageTag(profile.languageCode)) {
        repository.matchLength(it, paths, profile.languageCode, WordIndex.MAX_LENGTH)
    }
}

/**
 * Word positions in a page of text. Text written without spaces is split into as few dictionary words as
 * possible, which gives long ones. The rest, and what is not in the dictionaries, is left to the system's
 * word breaker.
 */
class WordIndex(private val glyphs: List<CursorGlyph>, private val finder: WordFinder) {
    /** Where the system sees a new word, or the punctuation between words. */
    private val breaks: Set<Int>

    /** Where text that belongs together starts: words do not go over punctuation or spaces. */
    private val runs: List<Int>
    private val wordsByRun = HashMap<Int, List<IntRange>>()
    private val matches = HashMap<Int, List<Int>>()

    init {
        val text = StringBuilder()
        val offsets = glyphs.map {
            if (it.startsRun) text.append('\n')
            text.length.also { _ -> text.appendCodePoint(it.codePoint) }
        }
        val iterator = BreakIterator.getWordInstance(finder.locale).apply { setText(text.toString()) }
        breaks = glyphs.indices.filterTo(LinkedHashSet()) { iterator.isBoundary(offsets[it]) }
        val edges = breaks.filter { !isWord(it) }.flatMap { listOf(it, it + 1) }
        runs = (glyphs.indices.filter { it == 0 || glyphs[it].startsRun } + edges)
            .filter { it in glyphs.indices }.distinct().sorted()
    }

    fun before(index: Int): Int? = runs.asReversed().asSequence()
        .filter { it < index }
        .firstNotNullOfOrNull { run -> words(run).lastOrNull { it.first < index && isWord(it.first) }?.first }

    fun after(index: Int): Int? = runs.asSequence()
        .filter { runEnd(it) > index }
        .firstNotNullOfOrNull { run -> words(run).firstOrNull { it.first > index && isWord(it.first) }?.first }

    /** The word at [index]. In the middle of one without spaces, what would be looked up from there. */
    fun around(index: Int): IntRange {
        val word = words(runs.last { it <= index }).first { index in it }
        if (index == word.first || !isUnspaced(index)) return word
        return index until index + (matches(index).firstOrNull() ?: 1)
    }

    private fun words(run: Int): List<IntRange> = wordsByRun.getOrPut(run) {
        val end = runEnd(run)
        fun toBreak(start: Int) = (breaks.firstOrNull { it > start } ?: end).coerceAtMost(end)
        // From the end: the best word to continue with at each character, and the cost up to the end.
        val next = IntArray(end - run)
        val costs = LongArray(end - run + 1)
        val unspaced = (run until end).any(::isUnspaced)
        for (start in end - 1 downTo run) {
            val found = if (unspaced) matches(start).map { start + it } else emptyList()
            // Numbers and Latin words may be part of a dictionary word, but are not split up by one.
            val ends = if (found.isEmpty() || !isUnspaced(start)) found + toBreak(start) else found
            // Between equally few words, some long ones are better than all of medium length, then the
            // ones that the system sees too.
            fun cost(to: Int) = costs[to - run] + WORD_COST - LENGTH_GAIN * (to - start) * (to - start) +
                if (to == end || to in breaks) 0 else 1
            val best = ends.minBy(::cost)
            next[start - run] = best
            costs[start - run] = cost(best)
        }
        generateSequence(run) { next[it - run] }.takeWhile { it < end }.map { it until next[it - run] }.toList()
    }

    /** The lengths of the dictionary words that start at [start], longest first. */
    private fun matches(start: Int): List<Int> = matches.getOrPut(start) {
        val end = minOf(runEnd(runs.last { it <= start }), start + MAX_LENGTH)
        fun longest(length: Int) = finder.matchLength(
            buildString { for (i in start until start + length) appendCodePoint(glyphs[i].codePoint) },
        ).coerceAtMost(length)
        generateSequence(longest(end - start)) { if (it > 1) longest(it - 1) else 0 }.takeWhile { it > 0 }.toList()
    }

    private fun runEnd(run: Int) = runs.firstOrNull { it > run } ?: glyphs.size

    private fun isWord(index: Int) = Character.isLetterOrDigit(glyphs[index].codePoint)

    /** Kanji and kana. */
    private fun isUnspaced(index: Int) = glyphs[index].codePoint.let {
        Character.isIdeographic(it) || it in 0x3005..0x3007 || it in 0x3040..0x30FF || it in 0xFF66..0xFF9F
    }

    companion object {
        const val MAX_LENGTH = 16

        // Far enough apart that the smaller ones never add up to a larger one.
        private const val WORD_COST = 1_000_000_000L
        private const val LENGTH_GAIN = 1_000L
    }
}
