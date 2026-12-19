package chimahon.dictionary.ko.morph

import chimahon.dictionary.morph.Pos
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.io.File

/**
 * Opt-in (`KO_AUDIT=<endings.tsv>`): can the grammar produce every modern 어미 / 조사 headword of a
 * dictionary snapshot after some host? The snapshot (`term <TAB> kind <TAB> headword`, as
 * `tools/ko-morph/audit.py` writes it) is dictionary data, so it stays out of the repository. A headword counts as produced when a word built from a host and it is
 * analyzed, whole, as that host plus at least one morpheme.
 *
 * Gaps must be listed in `coverage_waivers.tsv` with a reason. The full report, waived gaps
 * included, goes to `build/reports/ko-audit.txt`.
 */
@EnabledIfEnvironmentVariable(named = "KO_AUDIT", matches = ".+")
class CoverageAuditTest {

    private val analyzer = Fixtures.analyzer

    private val verbs = listOf("먹다", "가다", "잡다", "하다", "알다", "오다", "보다", "주다", "듣다", "마시다", "계시다")
    private val adjectives = listOf("좋다", "크다", "작다", "예쁘다")
    private val exist = listOf("있다", "없다")
    private val nouns = listOf("학생", "사과", "학교", "책", "나")

    private val lexicon = FixtureLexicon(
        verbs.associateWith { setOf(Pos.VERB) } + adjectives.associateWith { setOf(Pos.ADJ) } +
            exist.associateWith { setOf(Pos.ADJ) } + nouns.associateWith { setOf(Pos.NOUN) } +
            mapOf("이다" to emptySet(), "아니다" to emptySet()),
    )

    private data class Row(val term: String, val kind: String, val headword: String)

    /** `term <TAB> kind <TAB> reason`; the reason is required. */
    private fun waivers(): Map<Pair<String, String>, String> = Fixtures.tsv("ko/audit/coverage_waivers.tsv").associate { cols ->
        require(cols.size >= 3 && cols[2].isNotBlank()) { "a waiver needs a reason: $cols" }
        (cols[0] to cols[1]) to cols[2]
    }

    /** [stem] + [ending], a leading final jamo written as the stem's 받침 (가 + ㄴ다 → 간다). */
    private fun attach(stem: String, ending: String): String? {
        val first = ending.first()
        if (!Hangul.isJamo(first)) return stem + ending
        val last = stem.last()
        if (Hangul.hasFinal(last)) {
            // ㄹ stems drop their ㄹ under a final (알 + ㅂ니다 → 압니다).
            if (Hangul.final(last) != 'ㄹ') return null
            return stem.dropLast(1) + (Hangul.addFinal(Hangul.withoutFinal(last), first) ?: return null) + ending.drop(1)
        }
        return stem.dropLast(1) + (Hangul.addFinal(last, first) ?: return null) + ending.drop(1)
    }

    /** Words to try, each with the lemma it must be analyzed as. */
    private fun surfaces(row: Row): List<Pair<String, String>> {
        val t = row.term
        val out = ArrayList<Pair<String, String>>()
        when {
            row.kind == "particle" -> {
                for (noun in nouns) attach(noun, t)?.let { out += it to noun }
                // Particles that follow other particles or endings: 학교에도, 먹고는, 먹는다마는.
                attach("학교에", t)?.let { out += it to "학교" }
                for (host in listOf("먹고", "먹어", "먹는다", "먹었다", "먹습니다", "먹지")) attach(host, t)?.let { out += it to "먹다" }
                for (host in listOf("가고", "가다", "간다")) attach(host, t)?.let { out += it to "가다" }
            }
            row.headword.endsWith("-") -> {
                // A pre-final: try it before a few common endings (먹었고, 가시다, 먹더라).
                for (lemma in verbs + adjectives + exist) {
                    for (tail in listOf("다", "고", "지", "어", "라", "니", "군", "는", "ㄴ")) {
                        val stem = attach(lemma.dropLast(1), t) ?: continue
                        attach(stem, tail)?.let { out += it to lemma }
                    }
                }
            }
            else -> {
                for (lemma in verbs + adjectives + exist) attach(lemma.dropLast(1), t)?.let { out += it to lemma }
                for (noun in nouns) {
                    attach(noun, t)?.let { out += it to noun }
                    out += noun + "이" + t to noun
                    attach(noun + "이", t)?.let { out += it to noun }
                }
            }
        }
        return out.distinct()
    }

    /** A word that shows [Row.term], and its best breakdown. */
    private data class Example(val surface: String, val parse: Parse) {
        override fun toString() = surface
    }

    private fun covered(row: Row): Example? {
        for ((surface, lemma) in surfaces(row)) {
            val parse = analyzer.analyze(surface, lexicon)
                .firstOrNull { it.lemma == lemma && it.end == surface.length && it.parts.isNotEmpty() }
            if (parse != null) return Example(surface, parse)
        }
        return null
    }

    /** The grammar makes [row] from several lines: either a dictionary composite or a missing line. */
    private fun combined(row: Row, example: Example): Boolean {
        val shown = example.parse.parts.filter { !it.unwritten && it.label != "-이-" }
        val term = row.term.trimStart('-').trimEnd('-')
        return shown.size > 1 && shown.none { it.label.replace(Regex("[-()/ ]"), "").contains(term) }
    }

    @Test
    fun `every modern ending and particle is produced or waived`() {
        val rows = File(requireNotNull(System.getenv("KO_AUDIT")) { "set KO_AUDIT to an endings snapshot" }).readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .map { cols -> Row(cols[0], cols[1], cols.getOrElse(2) { cols[0] }) }
        val waivers = waivers()
        val gaps = ArrayList<Row>()
        val stale = ArrayList<String>()
        val examples = rows.associateWith { covered(it) }
        for (row in rows) {
            val example = examples[row]
            val waived = waivers[row.term to row.kind]
            if (example == null && waived == null) gaps += row
            if (example != null && waived != null) stale += "${row.term}\t${row.kind}\t(now produced: $example)"
        }
        val waivedGaps = rows.filter { examples[it] == null && waivers.containsKey(it.term to it.kind) }
        val report = buildString {
            appendLine("${rows.size} headwords; ${gaps.size} unexplained gaps; ${waivedGaps.size} waived; ${stale.size} stale waivers")
            appendLine()
            appendLine("## Unexplained gaps")
            gaps.forEach { appendLine("${it.term}\t${it.kind}\t${it.headword}") }
            appendLine()
            appendLine("## Stale waivers (produced now; remove them)")
            stale.forEach { appendLine(it) }
            appendLine()
            appendLine("## Waived")
            waivedGaps.forEach { appendLine("${it.term}\t${it.kind}\t${waivers[it.term to it.kind]}") }
            appendLine()
            appendLine("## Produced as a combination (a dictionary composite, or a line worth adding)")
            for (row in rows) {
                val example = examples[row] ?: continue
                if (!combined(row, example)) continue
                appendLine("${row.term}\t${row.kind}\t${example.surface}\t${example.parse.summary}")
            }
        }
        File("build/reports").mkdirs()
        File("build/reports/ko-audit.txt").writeText(report)
        assertTrue(gaps.isEmpty(), "${gaps.size} unexplained gaps (see build/reports/ko-audit.txt):\n" + gaps.take(60).joinToString("\n") { "${it.term}\t${it.kind}\t${it.headword}" })
    }
}
