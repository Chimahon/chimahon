package chimahon.dictionary.ko.morph

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Generate, then analyze: every standard realization of a plain final or connective on a stem of
 * every conjugation class must come back as that lemma plus that one ending. A new ending line is
 * exercised here on every class without a hand-written case.
 */
class RoundTripTest {

    private val grammar = Grammar.default
    private val lexicon = Fixtures.lexiconA
    private val analyzer = Fixtures.analyzer

    /** One or more lemmas of each class, plus 하다, honorific-시 and ㄹ stems. */
    private val lemmas = listOf(
        "먹다", "가다", "오다", "보다", "되다", "개다", "쉬다", "하다", "마시다", "계시다",
        "듣다", "낫다", "눕다", "돕다", "모르다", "이르다", "따르다", "빨갛다", "하얗다", "푸다",
        "이러다", "알다", "날다", "크다", "바쁘다", "예쁘다", "놓다", "좁다", "있다", "없다",
    )

    /** Endings whose realization is [Phonology.join] alone: no 는 marker, host condition or register. */
    private val endings: List<Pair<GrammarLine, Variant>> = grammar.lines
        .filter { it.kind == Kind.FINAL || it.kind == Kind.CONN }
        .filter { it.hostCats.isEmpty() && !it.copulaOnly && it.shape == null && it.register == null && it.minHostSyllables == 0 }
        .filter { it.after == null || GrammarFile.STEM in it.after }
        .flatMap { line -> line.variants.map { line to it } }
        .filter { (_, v) -> v.register == null && v.rest.isEmpty() && v.head.marker == Marker.NONE }

    @Test
    fun `single endings round trip on every class`() {
        assertTrue(endings.size > 40, "only ${endings.size} endings qualify")
        val failures = ArrayList<String>()
        var checked = 0
        for (lemma in lemmas) {
            for (reading in grammar.stemClasses.readings(lemma, lexicon)) {
                val host = reading.host(lemma.dropLast(1))
                for ((line, variant) in endings) {
                    if (line.not.isNotEmpty() && lemma in line.not) continue
                    for (joined in Phonology.join(host, variant.head.piece)) {
                        if (joined.register != null) continue
                        val surface = joined.text
                        checked++
                        val parses = analyzer.analyze(surface, lexicon)
                        // Two lines that realize the same form are one reading (크냐: -(느/으)냐 and -냐).
                        val form = Phonology.allomorph(host, variant.head.piece)
                        val found = parses.any { p ->
                            val part = p.parts.singleOrNull()
                            p.lemma == lemma && p.end == surface.length && part != null &&
                                (part.label == variant.display || (part.kind == line.kind && part.form?.trim('-') == form))
                        }
                        if (!found) failures += "$surface ← $lemma + ${variant.display}: ${parses.take(3).map { it.summary }}"
                    }
                }
            }
        }
        assertTrue(checked > 1000, "only $checked surfaces checked")
        assertTrue(failures.isEmpty(), "${failures.size} of $checked failed:\n${failures.take(40).joinToString("\n")}")
    }
}
