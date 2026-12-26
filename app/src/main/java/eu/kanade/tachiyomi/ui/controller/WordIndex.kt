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
 * word breaker. Only the text around the words that are asked for is read.
 */
class WordIndex(private val glyphs: List<CursorGlyph>, private val finder: WordFinder) {
    private val breaker = BreakIterator.getWordInstance(finder.locale)

    /** Where the system sees a new word, or the punctuation between words. */
    private val breaks = HashSet<Int>()

    // All by character.
    /** The text that belongs together: words do not go over punctuation or spaces. */
    private val runs = HashMap<Int, IntRange>()
    private val words = HashMap<Int, IntRange>()
    private val matches = HashMap<Int, List<Int>>()

    /** Where the word before [index] starts. */
    fun before(index: Int): Int? = starts(index - 1) { it.first - 1 }.firstOrNull()

    fun after(index: Int): Int? = starts(maxOf(index, 0)) { it.last + 1 }.firstOrNull { it > index }

    /** The word at [index]. In the middle of one without spaces, what would be looked up from there. */
    fun around(index: Int): IntRange {
        val word = wordAt(index)
        if (index == word.first || !isUnspacedAt(index)) return word
        return index until index + (matches(index).firstOrNull() ?: 1)
    }

    /** Where words start, from the one at [index] to the [next] ones. */
    private fun starts(index: Int, next: (IntRange) -> Int) = generateSequence(index) { next(wordAt(it)) }
        .takeWhile { it in glyphs.indices }
        .map { wordAt(it).first }
        .filter(::isWord)

    private fun wordAt(index: Int): IntRange {
        val run = runAt(index)
        while (index !in words) split(run, start = run.first { it !in words })
        return words.getValue(index)
    }

    /** Finds the words from [start] to the first place that none could go over: what follows changes nothing. */
    private fun split(run: IntRange, start: Int) {
        val choices = ArrayList<List<Int>>()
        var end = start + 1
        while (start + choices.size < end) {
            choices += ends(run, start + choices.size)
            end = maxOf(end, choices.last().max())
        }
        // From the end: where the best word from each character ends, and the cost from there on.
        val best = IntArray(choices.size)
        val costs = LongArray(choices.size + 1)
        for (i in choices.indices.reversed()) {
            // Between equally few words, some long ones are better than all of medium length, then the
            // ones that the system sees too.
            fun cost(to: Int): Long {
                val length = to - start - i
                return costs[to - start] + WORD_COST - LENGTH_GAIN * length * length + if (to in breaks) 0 else 1
            }
            best[i] = choices[i].minBy(::cost)
            costs[i] = cost(best[i])
        }
        generateSequence(start) { best[it - start] }.takeWhile { it < end }.forEach { from ->
            val word = from until best[from - start]
            word.associateWithTo(words) { word }
        }
    }

    /** Where a word from [start] could end. */
    private fun ends(run: IntRange, start: Int): List<Int> {
        val found = if (run.any(::isUnspacedAt)) matches(start).map { start + it } else emptyList()
        // Numbers and Latin words may be part of a dictionary word, but are not split up by one.
        if (found.isNotEmpty() && isUnspacedAt(start)) return found
        return found + (start + 1..run.last + 1).first { it > run.last || it in breaks }
    }

    /** The lengths of the dictionary words that start at [start], longest first. */
    private fun matches(start: Int): List<Int> = matches.getOrPut(start) {
        val rest = (start..runAt(start).last).take(MAX_LENGTH + 1)
        val text = buildString { rest.forEach { appendCodePoint(glyphs[it].codePoint) } }
        generateSequence(finder.matchLength(text, MAX_LENGTH)) { finder.matchLength(text, it - 1) }
            .takeWhile { it > 0 }
            .toList()
    }

    private fun runAt(index: Int): IntRange = runs.getOrElse(index) {
        // The system gets everything up to the next space, paragraph or text box.
        val start = (index downTo 0).first { it == 0 || glyphs[it].startsRun }
        val end = (index + 1..glyphs.size).first { it == glyphs.size || glyphs[it].startsRun }
        val part = start until end
        val text = StringBuilder()
        val offsets = part.map { i -> text.length.also { text.appendCodePoint(glyphs[i].codePoint) } }
        breaker.setText(text.toString())
        part.filterTo(breaks) { breaker.isBoundary(offsets[it - start]) }
        fun isPunctuation(at: Int) = at in breaks && !isWord(at)
        val starts = part.filter { it == start || isPunctuation(it) || isPunctuation(it - 1) }
        for ((from, to) in (starts + end).zipWithNext()) {
            val run = from until to
            for (i in run) runs[i] = run
        }
        runs.getValue(index)
    }

    private fun isWord(index: Int) = Character.isLetterOrDigit(glyphs[index].codePoint)

    private fun isUnspacedAt(index: Int) = isUnspaced(glyphs[index].codePoint)
}

/** Kanji and kana, which are written without spaces. */
fun isUnspaced(codePoint: Int) = Character.isIdeographic(codePoint) ||
    codePoint in 0x3005..0x3007 || codePoint in 0x3040..0x30FF || codePoint in 0xFF66..0xFF9F

private const val MAX_LENGTH = 16

// Far enough apart that the smaller ones never add up to a larger one.
private const val WORD_COST = 1_000_000_000L
private const val LENGTH_GAIN = 1_000L
