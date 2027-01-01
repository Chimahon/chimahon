package chimahon.dictionary

import chimahon.Frequency
import chimahon.FrequencyEntry
import chimahon.TermResult
import chimahon.dictionary.morph.Lexicon
import chimahon.dictionary.morph.frequencies
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class FrequencyListTest {

    @Test
    fun `a list says whether its numbers are counts or ranks`(@TempDir dir: File) {
        fun read(folder: String, index: String) = readFrequencyList(File(dir, folder).apply { mkdirs(); resolve("index.json").writeText(index) })
        assertEquals(FrequencyList("Counts", counts = true), read("a", """{"title":"Counts","frequencyMode":"occurrence-based"}"""))
        assertEquals(FrequencyList("Ranks", counts = false), read("b", """{"title":"Ranks","frequencyMode":"rank-based"}"""))
        assertEquals(FrequencyList("Old", counts = false), read("c", """{"title":"Old"}"""))
        assertEquals(null, readFrequencyList(File(dir, "missing")))
    }

    @Test
    fun `the more common word has the lower number in every list`() {
        fun term(expression: String, reading: String, vararg values: Pair<String, Int>) = TermResult(
            expression, reading, "", emptyArray(),
            values.map { (list, value) -> FrequencyEntry(list, arrayOf(Frequency(value, value.toString()))) }.toTypedArray(),
            emptyArray(),
        )
        val lists = listOf(FrequencyList("ranks", counts = false), FrequencyList("counts", counts = true))
        // The best of a word's entries counts; those of another word, and "no value" (-1), do not.
        val results = arrayOf(
            term("묻다", "", "ranks" to 300, "counts" to 20),
            term("묻다", "", "ranks" to 40, "counts" to 900),
            term("물다", "", "ranks" to 1, "counts" to 9000),
        )
        assertEquals(listOf(40, -900), frequencies("묻다", results, lists))
        assertEquals(listOf(Lexicon.UNLISTED, -5), frequencies("물다", arrayOf(term("물다", "", "ranks" to -1, "counts" to 5)), lists))
        assertEquals(emptyList<Int>(), frequencies("묻다", results, emptyList()))
    }
}
