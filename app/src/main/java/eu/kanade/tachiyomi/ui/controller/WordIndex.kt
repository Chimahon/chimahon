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
 * @param matchLength how many code points the longest dictionary word at the start of a text takes, up to a
 * limit. The text goes on after that, to tell when a word would end in the middle of another one in katakana.
 */
class WordFinder(val locale: Locale, val matchLength: (text: String, limit: Int) -> Int)

/** Finds the same words as a lookup with [profile]. */
fun Context.wordFinder(profile: AnkiProfile): WordFinder {
    val paths = getDictionaryPaths(this, profile)
    val repository = Injekt.get<DictionaryRepository>()
    return WordFinder(Locale.forLanguageTag(profile.languageCode)) { text, limit ->
        repository.matchLength(text, paths, profile.languageCode, limit)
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

    /** Text that belongs together: words do not go over punctuation or spaces. */
    private val runs: List<IntRange>
    private val wordsByRun = HashMap<IntRange, List<IntRange>>()
    private val matches = HashMap<Int, List<Int>>()

    init {
        val text = StringBuilder()
        val offsets = glyphs.map {
            if (it.startsRun) text.append('\n')
            text.length.also { _ -> text.appendCodePoint(it.codePoint) }
        }
        val iterator = BreakIterator.getWordInstance(finder.locale).apply { setText(text.toString()) }
        breaks = glyphs.indices.filterTo(HashSet()) { iterator.isBoundary(offsets[it]) }
        val punctuation = breaks.filterNotTo(HashSet(), ::isWord)
        val starts = glyphs.indices.filter {
            it == 0 || glyphs[it].startsRun || it in punctuation || it - 1 in punctuation
        }
        runs = starts.zip(starts.drop(1) + glyphs.size) { start, end -> start until end }
    }

    /** Where the word before [index] starts. Only what is needed for it is split up. */
    fun before(index: Int): Int? = runs.asReversed().firstNotNullOfOrNull { run ->
        if (run.first < index) wordStarts(run).lastOrNull { it < index } else null
    }

    fun after(index: Int): Int? = runs.firstNotNullOfOrNull { run ->
        if (run.last > index) wordStarts(run).firstOrNull { it > index } else null
    }

    /** The word at [index]. In the middle of one without spaces, what would be looked up from there. */
    fun around(index: Int): IntRange {
        val word = words(runAt(index)).first { index in it }
        if (index == word.first || !isUnspaced(index)) return word
        return index until index + (matches(index).firstOrNull() ?: 1)
    }

    private fun wordStarts(run: IntRange) = words(run).map { it.first }.filter(::isWord)

    private fun words(run: IntRange): List<IntRange> = wordsByRun.getOrPut(run) {
        val end = run.last + 1
        // From the end: where the best word from each character ends, and the cost from there on.
        val ends = IntArray(end)
        val costs = LongArray(end + 1)
        val unspaced = run.any(::isUnspaced)
        for (start in run.reversed()) {
            val found = if (unspaced) matches(start).map { start + it } else emptyList()
            // Numbers and Latin words may be part of a dictionary word, but are not split up by one.
            val useBreak = found.isEmpty() || !isUnspaced(start)
            val all = if (useBreak) found + (start + 1..end).first { it == end || it in breaks } else found
            // Between equally few words, some long ones are better than all of medium length, then the
            // ones that the system sees too.
            fun cost(to: Int) = costs[to] + WORD_COST - LENGTH_GAIN * (to - start) * (to - start) +
                if (to == end || to in breaks) 0 else 1
            ends[start] = all.minBy(::cost)
            costs[start] = cost(ends[start])
        }
        generateSequence(run.first) { ends[it] }.takeWhile { it < end }.map { it until ends[it] }.toList()
    }

    /** The lengths of the dictionary words that start at [start], longest first. */
    private fun matches(start: Int): List<Int> = matches.getOrPut(start) {
        val rest = (start..runAt(start).last).take(MAX_LENGTH + 1)
        val text = buildString { rest.forEach { appendCodePoint(glyphs[it].codePoint) } }
        generateSequence(finder.matchLength(text, MAX_LENGTH)) { finder.matchLength(text, it - 1) }
            .takeWhile { it > 0 }
            .toList()
    }

    private fun runAt(index: Int) = runs.first { index in it }

    private fun isWord(index: Int) = Character.isLetterOrDigit(glyphs[index].codePoint)

    /** Kanji and kana. */
    private fun isUnspaced(index: Int) = glyphs[index].codePoint.let {
        Character.isIdeographic(it) || it in 0x3005..0x3007 || it in 0x3040..0x30FF || it in 0xFF66..0xFF9F
    }
}

private const val MAX_LENGTH = 16

// Far enough apart that the smaller ones never add up to a larger one.
private const val WORD_COST = 1_000_000_000L
private const val LENGTH_GAIN = 1_000L
