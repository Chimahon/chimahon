package chimahon.dictionary

import chimahon.dictionary.ko.morph.KoreanMorphologyLookup

/**
 * Registry of the [MorphologicalAnalyzer]s. A language with one may be switched to it with
 * [ParserMode.Analyzer]; every other lookup uses [DeinflectorRegistry] or the native lookup.
 */
object AnalyzerRegistry {

    val all: List<MorphologicalAnalyzer> = listOf(KoreanMorphologyLookup)

    fun get(languageCode: String): MorphologicalAnalyzer? = all.firstOrNull { it.languageCode == languageCode }
}
