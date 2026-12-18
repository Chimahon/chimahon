package eu.kanade.tachiyomi.ui.dictionary

// The kanji bank importer stores the escaped contents of each JSON string.
// Match escaped backslashes first so a literal \\n stays literal.
private val kanjiLineEscape = Regex("""\\\\|\\r\\n|\\nln(?![a-zA-Z])|\\[rn]""")

internal fun decodeKanjiDefinition(definition: String): String {
    if ('\\' !in definition) return definition
    return kanjiLineEscape.replace(definition) { escape ->
        when (escape.value) {
            "\\\\" -> "\\"
            "\\nln" -> "\n\n"
            else -> "\n"
        }
    }
}
