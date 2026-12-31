package chimahon.novel.data.epub

import org.jsoup.Jsoup
import org.jsoup.parser.Parser

class TocParser {

    fun parse(tocContent: String, manifest: EpubManifest, tocPath: String = ""): List<TocEntry> {
        val doc = Jsoup.parse(tocContent, "", Parser.xmlParser())
        val elements = doc.select("*")

        return if (elements.any { it.tagName().endsWith("navMap", ignoreCase = true) }) {
            parseNcx(elements, tocPath)
        } else {
            parseXhtmlNav(elements, tocPath)
        }
    }

    private fun parseNcx(elements: org.jsoup.select.Elements, tocPath: String): List<TocEntry> {
        val navMap = elements.firstOrNull { it.tagName().endsWith("navMap", ignoreCase = true) } ?: return emptyList()
        return parseNavPoints(navMap, tocPath)
    }

    private fun parseNavPoints(parent: org.jsoup.nodes.Element, tocPath: String): List<TocEntry> {
        val entries = mutableListOf<TocEntry>()

        parent.children().filter { it.tagName().endsWith("navPoint", ignoreCase = true) }.forEach { point ->
            val id = point.attr("id").ifBlank { java.util.UUID.randomUUID().toString() }
            val labelNode = point.children().firstOrNull { it.tagName().endsWith("navLabel", ignoreCase = true) }
            val textNode = labelNode?.children()?.firstOrNull { it.tagName().endsWith("text", ignoreCase = true) }
            val label = textNode?.text() ?: labelNode?.text() ?: "Unknown"

            val contentNode = point.children().firstOrNull { it.tagName().endsWith("content", ignoreCase = true) }
            val href = resolveHref(tocPath, contentNode?.attr("src") ?: "")
            val children = parseNavPoints(point, tocPath)

            entries.add(
                TocEntry(
                    id = id,
                    label = label,
                    href = href,
                    children = children,
                ),
            )
        }

        return entries
    }

    private fun parseXhtmlNav(elements: org.jsoup.select.Elements, tocPath: String): List<TocEntry> {
        val nav = findTocNav(elements) ?: return emptyList()
        val list = nav.children().firstOrNull {
            it.tagName().endsWith("ol", ignoreCase = true) || it.tagName().endsWith("ul", ignoreCase = true)
        } ?: nav.selectFirst("ol, ul") ?: return emptyList()
        return parseList(list, tocPath)
    }

    private fun findTocNav(elements: org.jsoup.select.Elements): org.jsoup.nodes.Element? {
        val navs = elements.filter { it.tagName().endsWith("nav", ignoreCase = true) }
        return navs.firstOrNull { nav ->
            val type = nav.attr("epub:type").ifBlank { nav.attr("type") }
            type.split(WHITESPACE_REGEX).any { it.equals("toc", ignoreCase = true) }
        } ?: navs.firstOrNull()
    }

    private fun parseList(list: org.jsoup.nodes.Element, tocPath: String): List<TocEntry> {
        val entries = mutableListOf<TocEntry>()

        list.children().filter { it.tagName().endsWith("li", ignoreCase = true) }.forEach { li ->
            val a = li.children().firstOrNull { it.tagName().endsWith("a", ignoreCase = true) }
            val nestedList = li.children().firstOrNull {
                it.tagName().endsWith("ol", ignoreCase = true) || it.tagName().endsWith("ul", ignoreCase = true)
            }
            val children = if (nestedList != null) parseList(nestedList, tocPath) else emptyList()
            if (a != null) {
                val label = a.text().ifBlank { "Unknown" }
                val href = resolveHref(tocPath, a.attr("href"))

                entries.add(
                    TocEntry(
                        id = java.util.UUID.randomUUID().toString(),
                        label = label,
                        href = href,
                        children = children,
                    ),
                )
            } else if (children.isNotEmpty()) {
                val span = li.children().firstOrNull { it.tagName().endsWith("span", ignoreCase = true) }
                val label = span?.text()?.takeIf { it.isNotBlank() }
                if (label != null) {
                    entries.add(
                        TocEntry(
                            id = java.util.UUID.randomUUID().toString(),
                            label = label,
                            href = null,
                            children = children,
                        ),
                    )
                } else {
                    entries.addAll(children)
                }
            }
        }

        return entries
    }

    fun parseToc(tocId: String?, manifest: EpubManifest, extractor: EpubExtractorBase, contentDir: String): List<TocEntry> {
        val navId = manifest.items.entries.find { item ->
            item.value.properties?.split(WHITESPACE_REGEX)?.contains("nav") == true
        }?.key
        val candidates = listOfNotNull(navId, tocId).distinct()

        for (id in candidates) {
            val tocItem = manifest.items[id] ?: continue
            val tocPath = if (contentDir.isNotEmpty()) "$contentDir${tocItem.href}" else tocItem.href
            val tocContent = extractor.getFileContent(tocPath) ?: continue
            val parsed = parse(tocContent, manifest, tocPath)
            if (parsed.isNotEmpty()) return parsed
        }
        return emptyList()
    }

    companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")

        // URLDecoder turns literal '+' into ' '; encode '+' first so filenames/ids keep '+'.
        private fun percentDecode(raw: String): String =
            runCatching { java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)

        internal fun resolveHref(baseHref: String, rawHref: String): String {
            val trimmed = rawHref.trim()
            if (trimmed.isEmpty() || SCHEME_REGEX.containsMatchIn(trimmed)) return trimmed
            val fragment = trimmed.substringAfter('#', "")
            val pathPart = trimmed.substringBefore('#').substringBefore('?')
            val decodedPath = percentDecode(pathPart).replace('\\', '/')
            val baseDir = percentDecode(baseHref).replace('\\', '/').substringBeforeLast('/', "")
            val combined = when {
                decodedPath.isEmpty() -> percentDecode(baseHref).replace('\\', '/')
                decodedPath.startsWith("/") -> decodedPath
                baseDir.isEmpty() -> decodedPath
                else -> "$baseDir/$decodedPath"
            }
            val stack = ArrayDeque<String>()
            for (seg in combined.split('/')) {
                when {
                    seg.isEmpty() || seg == "." -> Unit
                    seg == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                    else -> stack.addLast(seg)
                }
            }
            val resolvedPath = stack.joinToString("/")
            return if (fragment.isNotEmpty()) "$resolvedPath#$fragment" else resolvedPath
        }
    }
}
