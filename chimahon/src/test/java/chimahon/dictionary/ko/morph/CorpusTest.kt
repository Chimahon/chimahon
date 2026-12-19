package chimahon.dictionary.ko.morph

import chimahon.dictionary.morph.Lexicon
import chimahon.dictionary.morph.Pos
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.io.File
import java.util.zip.ZipFile

/**
 * Opt-in: which words of a real text does the analyzer fail to parse with a real dictionary?
 *
 *     KO_CORPUS=<book.epub or text.txt> KO_DICT=<Yomitan dictionary.zip>
 *     ./gradlew :chimahon:testDebugUnitTest --tests "*CorpusTest"
 *
 * Every Hangul run of the text is one word. Each occurrence is looked up with the words after it,
 * as a reader tap is, and counts as parsed when the dictionary has the word or some parse covers
 * all of it. The report, `build/reports/ko-corpus.txt`, lists the unparsed
 * words by frequency and the best parse of the most frequent words, for review; `KO_PROBE=<file>`
 * adds every parse of the words in that file, one a line. It quotes the
 * text, so it stays in the build folder.
 */
@EnabledIfEnvironmentVariable(named = "KO_CORPUS", matches = ".+")
class CorpusTest {

    @Test
    fun `report unparsed words`() {
        val corpus = File(requireNotNull(System.getenv("KO_CORPUS")) { "set KO_CORPUS to an EPUB" })
        val dict = File(requireNotNull(System.getenv("KO_DICT")) { "set KO_DICT to a Yomitan dictionary zip" })
        val text = text(corpus)
        val runs = Regex("[가-힣]+").findAll(text).toList()
        val words = runs.map { it.value }.groupingBy { it }.eachCount()
        val lexicon = ZipLexicon(dict)
        val analyzer = Fixtures.analyzer

        // Like a reader tap, each word is sent with what follows it up to the first character
        // that is neither Hangul nor a space, so 먹지도 is read in 먹지도 않았다.
        val covers = HashMap<String, Int>()
        val misses = HashMap<String, Int>()
        val started = System.nanoTime()
        for (run in runs) {
            val word = run.value
            val tail = text.substring(run.range.first, minOf(text.length, run.range.first + 24))
            val query = tail.substring(0, tail.indexOfFirst { !(it in '가'..'힣' || it == ' ') }.let { if (it < 0) tail.length else it }).trimEnd()
            val end = covers.getOrPut(query) { analyzer.analyze(query, lexicon).maxOfOrNull { it.end } ?: 0 }
            if (end < word.length && !lexicon.has(word)) misses.merge(word, 1, Int::plus)
        }
        val ms = (System.nanoTime() - started) / 1_000_000
        val unparsed = misses.toList()

        val total = words.values.sum()
        val missed = unparsed.sumOf { it.second }
        val report = buildString {
            appendLine("${words.size} distinct words, $total in all; ${covers.size} lookups in $ms ms (${"%.2f".format(ms.toDouble() / covers.size)} ms a lookup)")
            appendLine("unparsed: ${unparsed.size} distinct (${"%.1f".format(100.0 * unparsed.size / words.size)}%), $missed in all (${"%.1f".format(100.0 * missed / total)}%)")
            appendLine()
            appendLine("## Unparsed, most frequent first")
            unparsed.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first }).forEach { (w, n) -> appendLine("$n\t$w") }
            appendLine()
            System.getenv("KO_PROBE")?.let { File(it).readLines().map(String::trim).filter(String::isNotEmpty) }?.let { probes ->
                appendLine("## Every parse of KO_PROBE words")
                for (w in probes) appendLine("$w\n" + Fixtures.dump(analyzer.analyze(w.trim(), lexicon), limit = 12))
                appendLine()
            }
            // Homographs the ranking decides without frequency data: a noun reading first while
            // a predicate reading covers the same word (간대 + 도 vs 가다 + … 간대도).
            appendLine("## Noun reading first, predicate reading also complete")
            words.entries.sortedByDescending { it.value }.forEach { (w, n) ->
                val all = analyzer.analyze(w, lexicon).filter { it.end == w.length }
                val best = all.firstOrNull() ?: return@forEach
                if (best.exact || best.root != RootType.NOUN) return@forEach
                val pred = all.firstOrNull { it.root == RootType.PREDICATE } ?: return@forEach
                appendLine("$n\t$w\t${best.summary}\t|\t${pred.summary}")
            }
            appendLine()
            appendLine("## Best parse of the 300 most frequent words")
            words.entries.sortedByDescending { it.value }.take(300).forEach { (w, n) ->
                val p = analyzer.analyze(w, lexicon).firstOrNull { it.end == w.length }
                val flags = if (p == null || p.flags.isEmpty()) "" else "  [${p.flags.joinToString { it.label }}]"
                appendLine("$n\t$w\t${p?.summary ?: "(headword only)"}$flags")
            }
        }
        File("build/reports").mkdirs()
        File("build/reports/ko-corpus.txt").writeText(report)
        println(report.lineSequence().take(2).joinToString("\n"))
    }

    /** The text of an EPUB's (X)HTML documents, or of a plain-text file. */
    private fun text(file: File): String {
        if (!file.name.endsWith(".epub", ignoreCase = true)) return file.readText()
        val sb = StringBuilder()
        ZipFile(file).use { zip ->
            for (entry in zip.entries().asSequence().sortedBy { it.name }) {
                if (!Regex(".*\\.x?html?$", RegexOption.IGNORE_CASE).matches(entry.name)) continue
                val html = zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
                sb.append(html.replace(Regex("<[^>]*>"), " ").replace(Regex("&[a-zA-Z#0-9]+;"), " ")).append('\n')
            }
        }
        return sb.toString()
    }
}

/**
 * A Yomitan dictionary zip held compactly enough for a test JVM: each entry is a 64-bit hash of
 * its term with the parts of speech its `rules` give in the low bits, in one sorted array.
 */
private class ZipLexicon(zip: File) : Lexicon {

    private var keys = LongArray(1 shl 21)
    private var size = 0

    init {
        val json = Json { ignoreUnknownKeys = true }
        ZipFile(zip).use { z ->
            for (entry in z.entries()) {
                if (!entry.name.startsWith("term_bank")) continue
                val bank = z.getInputStream(entry).use { json.parseToJsonElement(it.readBytes().toString(Charsets.UTF_8)) }.jsonArray
                for (row in bank) {
                    val cols = row.jsonArray
                    val rules = (cols[3] as? JsonPrimitive)?.content.orEmpty()
                    add(cols[0].jsonPrimitive.content, KoreanMorphologyLookup.rulePos.of(rules))
                }
            }
        }
        keys = keys.copyOf(size).also { it.sort() }
    }

    private fun add(term: String, pos: Set<Pos>) {
        if (size == keys.size) keys = keys.copyOf(size * 2)
        var bits = 0L
        for (p in pos) bits = bits or (1L shl p.ordinal)
        keys[size++] = (hash(term) shl LOW_BITS) or bits
    }

    private fun hash(term: String): Long {
        var h = -0x340d631b7bdddcdbL
        for (c in term) h = (h xor c.code.toLong()) * 0x100000001b3L
        return h ushr LOW_BITS
    }

    /** The OR of the low bits of every entry for [term], or -1 when there is none. */
    private fun bits(term: String): Long {
        val base = hash(term) shl LOW_BITS
        var i = keys.binarySearch(base).let { if (it < 0) -it - 1 else it }
        while (i > 0 && keys[i - 1] and LOW.inv() == base) i--
        var out = -1L
        while (i < keys.size && keys[i] and LOW.inv() == base) {
            out = (if (out < 0) 0L else out) or (keys[i] and LOW)
            i++
        }
        return out
    }

    override fun has(term: String): Boolean = bits(term) >= 0

    override fun pos(term: String): Set<Pos> {
        val b = bits(term)
        if (b < 0) return emptySet()
        return Pos.entries.filter { b and (1L shl it.ordinal) != 0L }.toSet()
    }

    private companion object {
        const val LOW_BITS = 3
        const val LOW = (1L shl LOW_BITS) - 1
    }
}
