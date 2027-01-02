package chimahon.dictionary

/** How lookups in a language find a word's dictionary form. */
object ParserMode {
    /** The native lookup or the language's [Deinflector]. */
    const val Legacy = "legacy"

    /** The language's [MorphologicalAnalyzer], where [AnalyzerRegistry] has one. */
    const val Analyzer = "analyzer"
}
