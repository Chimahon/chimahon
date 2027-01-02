package chimahon.dictionary.ko.morph

import chimahon.dictionary.morph.Lexicon

/** Why [text] is not read to its end: each ending that refuses, and the argument that makes it; or what else it is. */
internal fun whyNotRead(text: String, grammar: Grammar, lexicon: Lexicon): List<String> {
    fun parses(g: Grammar) = KoreanAnalyzer(g).analyze(text, lexicon).filter { it.root != RootType.NONE }
    fun readings(g: Grammar) = parses(g).filter { it.end == text.length }
    readings(grammar).firstOrNull()?.let { return listOf("it is read: ${it.summary}") }

    val open = grammar.lines.map { line -> without(line).keys.fold(line) { l, argument -> without(l)[argument] ?: l } }
    val refusals = readings(Grammar(open, grammar.facts)).flatMap { reading ->
        reading.parts.map { part -> open.indexOfFirst { it === part.line } }.filter { it >= 0 }.flatMap { i ->
            without(grammar.lines[i]).filterValues { lifted ->
                val lines = grammar.lines.toMutableList().also { it[i] = lifted }
                readings(Grammar(lines, grammar.facts)).any { it.summary == reading.summary }
            }.keys.map { "`$it` of ${grammar.lines[i]} refuses it" to reading.summary }
        }
    }.distinctBy { it.first }.map { (refusal, summary) -> "$refusal: $summary" }
    if (refusals.isNotEmpty()) return refusals

    val read = parses(grammar).maxByOrNull { it.end }?.let { "only ${text.take(it.end)} is read: ${it.summary}" } ?: "nothing is read"
    return listOf("no single argument refuses it; $read. The dictionary lacks the word, no such ending is listed, or a sound or stacking rule forbids it")
}

/** [line] with one of its conditions lifted, by the name of the argument. */
private fun without(line: GrammarLine): Map<String, GrammarLine> = when (line) {
    is Prefinal -> mapOf("notAfter" to line.copy(notAfter = emptySet()), "onlyAfterConsonant" to line.copy(onlyAfterConsonant = false))
    is Final -> mapOf(
        "onlyAfter" to line.copy(onlyAfter = null),
        "notAfter" to line.copy(notAfter = emptySet()),
        "onlyAfterConsonant" to line.copy(onlyAfterConsonant = false),
        "takesYo" to line.copy(takesYo = true),
    )
    is Connective -> mapOf(
        "onlyAfter" to line.copy(onlyAfter = null),
        "notAfter" to line.copy(notAfter = emptySet()),
        "takesYo" to line.copy(takesYo = true),
    )
    is Adnominal -> mapOf("notAfter" to line.copy(notAfter = emptySet()))
    is Nominalizer -> mapOf("notAfter" to line.copy(notAfter = emptySet()))
    is Construction -> mapOf(
        "alsoAfter" to line.copy(alsoAfter = setOf(었, 었었, 겠, 리, 옵, 더)),
        "notAfter" to line.copy(notAfter = emptySet()),
    )
    is Quotative -> mapOf("onlyAfter" to line.copy(onlyAfter = null), "notAfter" to line.copy(notAfter = emptySet()))
    is Particle -> mapOf(
        "onlyAfterConsonant" to line.copy(onlyAfterConsonant = false),
        "onlyAfterVowel" to line.copy(onlyAfterVowel = false),
    )
    is QuoteMarker, is Suffix, is Phrase -> emptyMap()
}.filterValues { it != line }
