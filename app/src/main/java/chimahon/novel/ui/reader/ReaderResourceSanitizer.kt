package chimahon.novel.ui.reader


/**
 * Preserves publisher styling while removing EPUB layout declarations that
 * conflict with the reader's writing mode and pagination.
 *
 * Processing stays within CSS rule boundaries, so a missing final semicolon
 * cannot remove the first declaration of the next rule.
 */
internal fun sanitizeReaderCss(css: String): String =
    stripNoWrapCss(stripPublisherWritingModeCss(sanitizeEpubPrivateCss(sanitizeCalibreCss(css))))

private fun sanitizeCalibreCss(css: String): String {
    var didStripLineHeight = false
    val result = calibreRuleRegex.replace(css) { match ->
        val selector = match.groupValues[1]
        val declarations = match.groupValues[2].split(';')
        if (declarations.any { it.propertyName() == "line-height" }) {
            didStripLineHeight = true
        }
        val stripHeight = declarations.any { it.propertyName() in writingModeProperties }
        val cleaned = declarations
            .mapNotNull { it.sanitizeCalibreDeclaration(stripHeight) }
            .joinToString(separator = ";")
        "$selector{$cleaned}"
    }
    return if (didStripLineHeight) {
        result + "\nbody { line-height: 1.65; }\n"
    } else {
        result
    }
}

private fun sanitizeEpubPrivateCss(css: String): String =
    epubPrivateDeclarationRegex.replace(css) { match ->
        val indent = match.groups["indent"]?.value.orEmpty()
        val property = match.groups["property"]?.value.orEmpty().lowercase()
        val value = match.groups["value"]?.value?.trim().orEmpty()
        replacementDeclarations(indent, property, value)
    }

private fun stripPublisherWritingModeCss(css: String): String =
    publisherWritingModeDeclarationRegex.replace(css) { match -> match.groupValues[1] }

private fun stripNoWrapCss(css: String): String =
    whiteSpaceNoWrapDeclarationRegex.replace(css) { match -> match.groupValues[1] }

private fun String.sanitizeCalibreDeclaration(stripHeight: Boolean): String? =
    when (propertyName()) {
        in writingModeProperties -> null
        "line-height" -> null
        "height" -> if (stripHeight) null else this
        "text-indent" -> {
            val value = substringAfter(':', missingDelimiterValue = "").trim()
            if (value.startsWith("-")) this else " text-indent: 0"
        }
        else -> this
    }

private fun String.propertyName(): String =
    substringBefore(':')
        .trim()
        .lowercase()

private fun replacementDeclarations(indent: String, property: String, value: String): String =
    when (property) {
        "writing-mode" -> ""
        "line-break" -> declarations(
            indent,
            "-webkit-line-break" to value,
            "line-break" to value,
        )
        "word-break" -> declarations(indent, "word-break" to value)
        "hyphens" -> declarations(
            indent,
            "-webkit-hyphens" to value,
            "-hyphens" to value,
        )
        "text-underline-position" -> declarations(indent, "text-underline-position" to value)
        "text-combine" -> declarations(
            indent,
            "-webkit-text-combine" to value,
            "text-combine-upright" to if (value.equals("horizontal", ignoreCase = true)) "all" else value,
        )
        "text-orientation" -> declarations(
            indent,
            "-webkit-text-orientation" to value,
            "text-orientation" to value,
        )
        "text-emphasis-style" -> declarations(
            indent,
            "-webkit-text-emphasis-style" to value,
            "text-emphasis-style" to value,
        )
        "text-emphasis-color" -> declarations(
            indent,
            "-webkit-text-emphasis-color" to value,
            "text-emphasis-color" to value,
        )
        else -> ""
    }

private fun declarations(indent: String, vararg pairs: Pair<String, String>): String =
    pairs.joinToString(separator = "\n", postfix = "\n") { (property, value) ->
        "$indent$property: $value;"
    }

/**
 * Removes `<script>` elements from chapter HTML before it reaches the
 * WebView. Publisher files (notably KADOKAWA's kobo-style header) ship
 * self-closing `<script ... />` tags, which are valid XHTML but lethal as
 * `text/html`: the HTML parser does not honor the self-close, so the rest
 * of the document — head remainder included — is consumed as script text
 * and the page renders blank. Everything else is left byte-identical.
 */
internal fun sanitizeReaderHtml(html: String): String {
    val withoutScripts = readerScriptRegex.replace(html, "")
    val cssSanitized = readerStyleBlockRegex.replace(withoutScripts) { match ->
        "${match.groupValues[1]}${sanitizeReaderCss(match.groupValues[2])}${match.groupValues[3]}"
    }
    return promoteBareDivParagraphs(cssSanitized)
}

/**
 * Some web-novel sources (e.g. Novelight) emit every paragraph as a bare
 * `<div>...</div>` with zero `<p>` elements, so the reader's `p` paragraph
 * spacing rule matches nothing. Promote only unattributed leaf `<div>` blocks
 * containing non-blank text (no nested block elements) to `<p>`.
 */
internal fun promoteBareDivParagraphs(html: String): String =
    bareLeafDivRegex.replace(html) { match ->
        val inner = match.groupValues[1]
        if (inner.isBlank()) match.value else "<p>$inner</p>"
    }

private val readerScriptRegex =
    Regex(
        """<script\b[^>]*?(?:/>|>.*?</script\s*>)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

private val readerStyleBlockRegex =
    Regex(
        """(<style\b[^>]*>)(.*?)(</style\s*>)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

private val calibreRuleRegex =
    Regex(
        """^(\s*\.(?:calibre\d*|body|c\d*|p\d+)\s*)\{(.*?)\}""",
        setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL),
    )

private val writingModeProperties = setOf(
    "writing-mode",
    "-webkit-writing-mode",
    "-epub-writing-mode",
)

private val epubPrivateDeclarationRegex =
    Regex("""(?im)^(?<indent>[ \t]*)-epub-(?<property>[^:;{}\r\n]+)[ \t]*:[ \t]*(?<value>[^;{}\r\n]*)[ \t]*;[ \t]*(?:\r?\n)?""")

private val publisherWritingModeDeclarationRegex =
    Regex("""(?i)(^|[;{])\s*(?:-webkit-)?writing-mode\s*:\s*[^;{}]+;?""")

private val whiteSpaceNoWrapDeclarationRegex =
    Regex("""(?i)(^|[;{])\s*white-space\s*:\s*nowrap(?:\s*!\s*important)?\s*;?""")

private val bareLeafDivRegex =
    Regex(
        """<div\s*>((?:(?!<(?:div|p|table|ul|ol|li|blockquote|section|article|header|footer|nav|aside|figure|figcaption|form|pre|h[1-6]|hr|script|style)\b)[\s\S])*?)</div\s*>""",
        setOf(RegexOption.IGNORE_CASE),
    )
