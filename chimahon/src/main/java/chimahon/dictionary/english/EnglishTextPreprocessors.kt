package chimahon.dictionary.english

import java.text.Normalizer

object EnglishTextPreprocessors {
    private val apostrophes = Regex("[‘’ʼ＇`´]")
    private val hyphens = Regex("[‐‑]")
    private val spaces = Regex("""[\s\p{Z}]+""")
    private val wrappedHyphen = Regex("""(?<=[\p{L}\p{N}])- (?=[\p{L}\p{N}])""")
    private val firstPerson = Regex("""\bi(?=['’])""")

    /** Keep the OCR spelling first. Only dictionary candidates are normalized. */
    fun decapitalize(text: String): List<String> {
        val variants = linkedSetOf<String>()
        fun addCases(value: String) {
            val lower = value.lowercase()
            variants.add(value)
            variants.add(lower)
            if ('\'' in lower || '’' in lower) {
                variants.add(firstPerson.replace(lower, "I"))
            } else if (value != lower) {
                // All-caps lettering can hide the capitalization of names.
                variants.add(lower.split(' ').joinToString(" ") { it.replaceFirstChar(Char::titlecase) })
            }
        }

        addCases(text)
        val normalized = Normalizer.normalize(apostrophes.replace(text, "'"), Normalizer.Form.NFKC)
            .replace(hyphens, "-")
            .replace("\u00ad", "- ")
            .replace(spaces, " ")
        if (normalized != text) addCases(normalized)
        if ('\'' in normalized) addCases(normalized.replace('\'', '’'))
        if ("- " in normalized) {
            // Try both a discretionary line break and a real hyphenated compound.
            addCases(wrappedHyphen.replace(normalized, ""))
            addCases(wrappedHyphen.replace(normalized, "-"))
        }
        return variants.toList()
    }
}
