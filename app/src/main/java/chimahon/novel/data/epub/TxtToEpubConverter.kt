package chimahon.novel.data.epub

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object TxtToEpubConverter {

    data class DetectedChapter(
        val title: String,
        val lines: List<String>,
    )

    data class ParsedTxtBook(
        val title: String,
        val author: String,
        val language: String?,
        val ruleName: String,
        val chapters: List<DetectedChapter>,
    )

    private data class ChapterRule(
        val name: String,
        val matcher: (trimmed: String) -> String?,
        val minMatchesToWin: Int = 2,
        val allowSingleMatch: Boolean = false,
        val applyProseGuards: Boolean = true,
        val maxLength: Int = 80,
    )

    private val AOZORA_MIDASHI_REGEX = Regex(
        """^(?:［＃[^］]*字下げ］)?\s*(.+?)\s*［＃「[^」]+」は?(?:同行|窓)?(?:大|中|小)?見出し］\s*$""",
    )

    private val CJK_DECORATOR_PREFIX = Regex("""^(?:正文[\s:：]+|[☆★◆◇■□●○※✦✧]+\s*[、,.\s]*|[【［\[「『]+|[─―—\-=*~～·•]{2,}\s*)""")
    private val CJK_DECORATOR_SUFFIX = Regex("""[\s】］\]」』─―—\-=*~～·•]+$""")

    private val CJK_NUMBERED_REGEX = Regex(
        """^第\s*[0-9０-９零一二三四五六七八九十百千万两〇]+\s*[章节回卷部篇话話集節編](?:$|[\s:：、.．\-—–·（(【\[]|[^\p{L}\p{N}])""",
    )
    private val CJK_SPECIAL_REGEX = Regex(
        """^(?:序章|序幕|序言|前言|楔子|引子|尾声|尾聲|终章|終章|结语|結語|后记|後記|後書き|あとがき|プロローグ|エピローグ|番外篇?|特別編|外伝|幕間)(?:$|[\s:：、.．\-—–·（(【\[0-9０-９一二三四五六七八九十百千万两〇])""",
    )

    private val KOREAN_CHAPTER_REGEX = Regex(
        """^(?:[\[(]\s*)?(?:제\s*[0-9０-９]+\s*권\s*)?(?:제\s*[0-9０-９]+\s*[장화회편부권절]|[0-9０-９]+\s*[화회])(?:\s*[\])])?(?:$|[\s:：.\-—–(\[])""",
    )
    private val KOREAN_SPECIAL_REGEX = Regex(
        """^(?:프롤로그|에필로그|외전|후기|작가의\s*말)(?:$|[\s:：.\-—–(\[0-9０-９])""",
    )

    private val ENGLISH_HEADING_REGEX = Regex(
        """^(?:Chapter|Ch\.?|Prologue|Epilogue|Interlude|Prelude|Afterword|Volume|Vol\.?|Part|Book|Side\s+Story|Bonus\s+Chapter)(?:\s+(?:\d+|[IVXLCDM]+)\b.*|[\s:.\-–—]+.*|$)""",
        RegexOption.IGNORE_CASE,
    )

    private val MARKDOWN_HEADING_REGEX = Regex("""^#{1,2}\s+(.+?)\s*#*$""")

    private val LOOSE_NUMERIC_REGEX = Regex(
        """^(?:[0-9０-９]{1,4}\s*[、.．:：\-—–]|(?:0[0-9]{1,3}|[1-9][0-9]{0,3})\s+|（\s*[0-9０-９一二三四五六七八九十百千]+\s*）|\(\s*[0-9０-９]+\s*\)|[〇零一二三四五六七八九十百千]{1,5}\s*[、.．:：])\s*(.*)$""",
    )

    private val NAROU_RUBY_PIPED = Regex("""[|｜]([^《\n]+)《[^》\n]+》""")
    private val AOZORA_INLINE_NOTE = Regex("""［＃[^］]*］""")

    private val OPEN_QUOTE_REGEX = Regex("""^[“"'「『]""")
    private val PROSE_TRAILING_PUNCT_REGEX = Regex("""[,，、；;]$""")

    private val RULES: List<ChapterRule> = listOf(
        ChapterRule(
            name = "aozora",
            matcher = { line ->
                AOZORA_MIDASHI_REGEX.matchEntire(line)?.groupValues?.getOrNull(1)
                    ?.replace(NAROU_RUBY_PIPED, "$1")
                    ?.replace(AOZORA_INLINE_NOTE, "")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            },
            minMatchesToWin = 1,
            allowSingleMatch = true,
            applyProseGuards = false,
            maxLength = 120,
        ),
        ChapterRule(
            name = "cjk",
            matcher = { line ->
                val cleaned = stripDecorators(line)
                if (cleaned.length !in 1..60) return@ChapterRule null
                if (CJK_NUMBERED_REGEX.containsMatchIn(cleaned) || CJK_SPECIAL_REGEX.containsMatchIn(cleaned)) {
                    cleaned
                } else {
                    null
                }
            },
            minMatchesToWin = 2,
            allowSingleMatch = true,
            maxLength = 64,
        ),
        ChapterRule(
            name = "korean",
            matcher = { line ->
                val cleaned = line.trim()
                if (cleaned.length !in 1..64) return@ChapterRule null
                if (KOREAN_CHAPTER_REGEX.containsMatchIn(cleaned) || KOREAN_SPECIAL_REGEX.containsMatchIn(cleaned)) {
                    cleaned
                } else {
                    null
                }
            },
            minMatchesToWin = 2,
            allowSingleMatch = true,
            maxLength = 68,
        ),
        ChapterRule(
            name = "english",
            matcher = { line ->
                val cleaned = line.trim()
                if (cleaned.length !in 1..80) return@ChapterRule null
                if (cleaned.endsWith(".") && !cleaned.matches(Regex("""(?i)^Ch\.\s*\d+$"""))) {
                    return@ChapterRule null
                }
                if (ENGLISH_HEADING_REGEX.matches(cleaned)) cleaned else null
            },
            minMatchesToWin = 2,
            allowSingleMatch = true,
            maxLength = 80,
        ),
        ChapterRule(
            name = "markdown",
            matcher = { line ->
                MARKDOWN_HEADING_REGEX.matchEntire(line.trim())?.groupValues?.getOrNull(1)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            },
            minMatchesToWin = 1,
            allowSingleMatch = true,
            applyProseGuards = false,
            maxLength = 100,
        ),
        ChapterRule(
            name = "numeric",
            matcher = { line ->
                val cleaned = line.trim()
                if (cleaned.length !in 2..40) return@ChapterRule null
                val match = LOOSE_NUMERIC_REGEX.matchEntire(cleaned) ?: return@ChapterRule null
                val tail = match.groupValues.getOrNull(1)?.trim().orEmpty()
                if (tail.contains('。') || tail.endsWith('.')) return@ChapterRule null
                cleaned
            },
            minMatchesToWin = 3,
            allowSingleMatch = false,
            maxLength = 44,
        ),
    )

    private val GUILLEMET_META_REGEX = Regex("""《([^》]{1,80})》\s*(?:作者[：:]\s*(.+))?""")
    private val TITLE_LABEL_REGEX = Regex("""^(?:书名|書名|标题|標題|作品名?|Title)[：:]\s*(.+)$""", RegexOption.IGNORE_CASE)
    private val AUTHOR_LABEL_REGEX = Regex("""^(?:作者|著者|Author)[：:]\s*(.+)$""", RegexOption.IGNORE_CASE)

    fun looksLikeZip(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        return bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            ((bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
                (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()) ||
                (bytes[2] == 0x07.toByte() && bytes[3] == 0x08.toByte()))
    }

    fun isLikelyText(displayName: String?, mimeType: String?): Boolean {
        val ext = displayName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (ext == "txt" || ext == "text") return true
        val mime = mimeType?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        return mime == "text/plain"
    }

    fun decodeText(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 4 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() &&
            bytes[2] == 0x00.toByte() && bytes[3] == 0x00.toByte()
        ) {
            return String(bytes, 4, bytes.size - 4, Charset.forName("UTF-32LE"))
        }
        if (bytes.size >= 4 &&
            bytes[0] == 0x00.toByte() && bytes[1] == 0x00.toByte() &&
            bytes[2] == 0xFE.toByte() && bytes[3] == 0xFF.toByte()
        ) {
            return String(bytes, 4, bytes.size - 4, Charset.forName("UTF-32BE"))
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }

        decodeStrict(bytes, Charsets.UTF_8)?.let { return it }

        val sampleLen = minOf(bytes.size, 64 * 1024)
        val candidates = listOf("Shift_JIS", "GB18030", "EUC-JP", "EUC-KR")
            .mapNotNull { name -> runCatching { Charset.forName(name) }.getOrNull() }
        var bestCharset: Charset? = null
        var bestScore = Int.MIN_VALUE
        for (cs in candidates) {
            val decoded = decodeStrictSample(bytes, sampleLen, cs) ?: continue
            val score = scoreDecodedText(decoded)
            if (score > bestScore) {
                bestScore = score
                bestCharset = cs
            }
        }
        if (bestCharset != null && bestScore > 0) {
            return String(bytes, bestCharset)
        }

        val cp1252 = runCatching { Charset.forName("windows-1252") }.getOrNull()
        val hasHighControl = bytes.take(sampleLen).any { (it.toInt() and 0xFF) in 0x80..0x9F }
        return if (cp1252 != null && !hasHighControl) {
            String(bytes, cp1252)
        } else {
            String(bytes, Charsets.UTF_8)
        }
    }

    fun parse(rawText: String, fallbackTitle: String): ParsedTxtBook {
        val normalized = rawText
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .let(::stripIllegalXmlChars)
        val lines = normalized.split('\n')
        val cleanFallback = fallbackTitle.trim().ifBlank { "Untitled" }
        val language = detectLanguage(normalized)

        val matched = selectBestRule(lines)
        val ruleName = matched?.first?.name ?: "single"
        val hits = matched?.second.orEmpty()

        val preambleLines = if (hits.isNotEmpty()) {
            lines.subList(0, hits.first().lineIndex)
        } else {
            lines.take(20)
        }
        val (metaTitle, metaAuthor) = extractMetadata(preambleLines, cleanFallback)

        val chapters = mutableListOf<DetectedChapter>()
        if (hits.isEmpty()) {
            val trimmedBody = trimBlankEdges(lines)
            chapters += DetectedChapter(
                title = metaTitle,
                lines = trimmedBody.ifEmpty { listOf("") },
            )
        } else {
            val preambleBody = trimBlankEdges(lines.subList(0, hits.first().lineIndex))
            val hasNonMetaPreamble = preambleBody.any { raw ->
                val t = raw.trim()
                t.isNotEmpty() && !isMetadataOnlyLine(t)
            }
            if (hasNonMetaPreamble) {
                val synopsisTitle = when (language) {
                    "zh" -> "简介"
                    "ja" -> "あらすじ"
                    "ko" -> "소개"
                    else -> "Synopsis"
                }
                chapters += DetectedChapter(title = synopsisTitle, lines = preambleBody)
            }
            for (i in hits.indices) {
                val start = hits[i].lineIndex + 1
                val end = if (i + 1 < hits.size) hits[i + 1].lineIndex else lines.size
                val body = trimBlankEdges(if (start < end) lines.subList(start, end) else emptyList())
                chapters += DetectedChapter(title = hits[i].title, lines = body)
            }
        }

        return ParsedTxtBook(
            title = metaTitle,
            author = metaAuthor,
            language = language,
            ruleName = ruleName,
            chapters = chapters,
        )
    }

    fun convertToEpub(bytes: ByteArray, fallbackTitle: String, outputFile: File): ParsedTxtBook {
        val text = decodeText(bytes)
        val book = parse(text, fallbackTitle)
        writeEpub(book, outputFile)
        return book
    }

    fun writeEpub(book: ParsedTxtBook, outputFile: File) {
        outputFile.parentFile?.mkdirs()
        val bookUuid = "urn:uuid:${UUID.randomUUID()}"
        val modified = DateTimeFormatter.ISO_INSTANT.format(
            Instant.now().atOffset(ZoneOffset.UTC).toInstant().let {
                Instant.ofEpochSecond(it.epochSecond)
            },
        )
        val langAttr = book.language?.takeIf { it.isNotBlank() }

        ZipOutputStream(FileOutputStream(outputFile)).use { zip ->
            val mimeBytes = "application/epub+zip".toByteArray(Charsets.US_ASCII)
            val mimeEntry = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mimeBytes.size.toLong()
                compressedSize = mimeBytes.size.toLong()
                crc = CRC32().apply { update(mimeBytes) }.value
            }
            zip.putNextEntry(mimeEntry)
            zip.write(mimeBytes)
            zip.closeEntry()

            writeZipText(
                zip,
                "META-INF/container.xml",
                """<?xml version="1.0" encoding="utf-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>
""",
            )

            book.chapters.forEachIndexed { index, chapter ->
                val fileName = chapterFileName(index)
                writeZipText(zip, "OEBPS/$fileName", buildChapterXhtml(chapter, langAttr))
            }

            writeZipText(zip, "OEBPS/nav.xhtml", buildNavXhtml(book, langAttr))
            writeZipText(zip, "OEBPS/toc.ncx", buildTocNcx(book, bookUuid))
            writeZipText(zip, "OEBPS/content.opf", buildContentOpf(book, bookUuid, modified))
        }
    }

    private data class ChapterHit(
        val lineIndex: Int,
        val title: String,
    )

    private fun selectBestRule(lines: List<String>): Pair<ChapterRule, List<ChapterHit>>? {
        var singleFallback: Pair<ChapterRule, List<ChapterHit>>? = null
        for (rule in RULES) {
            val hits = findHits(lines, rule)
            if (hits.size >= rule.minMatchesToWin) {
                return rule to hits
            }
            if (rule.allowSingleMatch && hits.size == 1 && singleFallback == null) {
                singleFallback = rule to hits
            }
        }
        return singleFallback
    }

    private fun findHits(lines: List<String>, rule: ChapterRule): List<ChapterHit> {
        val hits = mutableListOf<ChapterHit>()
        for (i in lines.indices) {
            val raw = lines[i]
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.length > rule.maxLength) continue
            if (rule.applyProseGuards) {
                if (trimmed.contains('。')) continue
                if (OPEN_QUOTE_REGEX.containsMatchIn(trimmed) && !trimmed.startsWith("「第")) continue
                if (PROSE_TRAILING_PUNCT_REGEX.containsMatchIn(trimmed)) continue
            }
            val matchedTitle = rule.matcher(trimmed) ?: continue
            if (hits.isNotEmpty() && i - hits.last().lineIndex <= 1 && hits.last().title == matchedTitle) {
                continue
            }
            hits += ChapterHit(lineIndex = i, title = matchedTitle)
        }
        return hits
    }

    private fun stripDecorators(line: String): String {
        var s = line.trim()
        s = s.replace(NAROU_RUBY_PIPED, "$1")
        s = s.replace(CJK_DECORATOR_PREFIX, "")
        s = s.replace(CJK_DECORATOR_SUFFIX, "")
        return s.trim()
    }

    private fun extractMetadata(preambleLines: List<String>, fallbackTitle: String): Pair<String, String> {
        var title: String? = null
        var author: String? = null
        for (raw in preambleLines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (title == null) {
                val guillemet = GUILLEMET_META_REGEX.find(line)
                if (guillemet != null && line.length <= 120) {
                    title = guillemet.groupValues[1].trim().takeIf { it.isNotEmpty() }
                    val inlineAuthor = guillemet.groupValues.getOrNull(2)?.trim().orEmpty()
                    if (inlineAuthor.isNotEmpty()) {
                        author = inlineAuthor
                    }
                    continue
                }
                val labeledTitle = TITLE_LABEL_REGEX.matchEntire(line)?.groupValues?.getOrNull(1)?.trim()
                if (!labeledTitle.isNullOrEmpty()) {
                    title = labeledTitle
                    continue
                }
            }
            if (author == null) {
                val labeledAuthor = AUTHOR_LABEL_REGEX.matchEntire(line)?.groupValues?.getOrNull(1)?.trim()
                if (!labeledAuthor.isNullOrEmpty()) {
                    author = labeledAuthor
                }
            }
            if (title != null && author != null) break
        }
        return (title ?: fallbackTitle) to author.orEmpty()
    }

    private fun isMetadataOnlyLine(line: String): Boolean {
        if (TITLE_LABEL_REGEX.matches(line) || AUTHOR_LABEL_REGEX.matches(line)) return true
        val guillemet = GUILLEMET_META_REGEX.matchEntire(line)
        return guillemet != null && line.length <= 120
    }

    internal fun detectLanguage(text: String): String? {
        var kana = 0
        var han = 0
        var hangul = 0
        var latin = 0
        val limit = minOf(text.length, 20_000)
        for (i in 0 until limit) {
            val c = text[i]
            when {
                c in '\u3040'..'\u30FF' -> kana++
                c in '\uAC00'..'\uD7AF' || c in '\u1100'..'\u11FF' || c in '\u3130'..'\u318F' -> hangul++
                c in '\u4E00'..'\u9FFF' -> han++
                c in 'A'..'Z' || c in 'a'..'z' -> latin++
            }
        }
        val total = kana + han + hangul + latin
        if (total == 0) return null
        return when {
            kana >= 10 && kana * 20 >= (kana + han) -> "ja"
            hangul >= 20 && hangul >= han -> "ko"
            han >= 20 -> "zh"
            latin * 2 >= total -> "en"
            else -> null
        }
    }

    private fun trimBlankEdges(lines: List<String>): List<String> {
        var start = 0
        var end = lines.size
        while (start < end && lines[start].isBlank()) start++
        while (end > start && lines[end - 1].isBlank()) end--
        return if (start < end) lines.subList(start, end) else emptyList()
    }

    private fun chapterFileName(index: Int): String = "chapter_${index.toString().padStart(4, '0')}.xhtml"

    private fun buildChapterXhtml(chapter: DetectedChapter, lang: String?): String {
        val langAttr = if (lang != null) """ xml:lang="$lang" lang="$lang"""" else ""
        val escapedTitle = chapter.title.escapeXml()
        val bodyHtml = buildString {
            append("  <h1>").append(escapedTitle).append("</h1>\n")
            for (rawLine in chapter.lines) {
                val line = rawLine.trimEnd()
                if (line.isBlank()) continue
                append("  <p>").append(line.escapeXml()).append("</p>\n")
            }
        }
        return """<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml"$langAttr>
<head>
  <meta charset="utf-8"/>
  <title>$escapedTitle</title>
</head>
<body>
$bodyHtml</body>
</html>
"""
    }

    private fun buildNavXhtml(book: ParsedTxtBook, lang: String?): String {
        val langAttr = if (lang != null) """ xml:lang="$lang" lang="$lang"""" else ""
        val items = book.chapters.mapIndexed { index, chapter ->
            """      <li><a href="${chapterFileName(index)}">${chapter.title.escapeXml()}</a></li>"""
        }.joinToString("\n")
        return """<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"$langAttr>
<head>
  <meta charset="utf-8"/>
  <title>${book.title.escapeXml()}</title>
</head>
<body>
  <nav epub:type="toc" id="toc">
    <h1>${book.title.escapeXml()}</h1>
    <ol>
$items
    </ol>
  </nav>
</body>
</html>
"""
    }

    private fun buildTocNcx(book: ParsedTxtBook, bookUuid: String): String {
        val navPoints = book.chapters.mapIndexed { index, chapter ->
            val order = index + 1
            """    <navPoint id="navPoint-$order" playOrder="$order">
      <navLabel><text>${chapter.title.escapeXml()}</text></navLabel>
      <content src="${chapterFileName(index)}"/>
    </navPoint>"""
        }.joinToString("\n")
        return """<?xml version="1.0" encoding="utf-8"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
  <head>
    <meta name="dtb:uid" content="${bookUuid.escapeXml()}"/>
    <meta name="dtb:depth" content="1"/>
    <meta name="dtb:totalPageCount" content="0"/>
    <meta name="dtb:maxPageNumber" content="0"/>
  </head>
  <docTitle><text>${book.title.escapeXml()}</text></docTitle>
  <navMap>
$navPoints
  </navMap>
</ncx>
"""
    }

    private fun buildContentOpf(book: ParsedTxtBook, bookUuid: String, modified: String): String {
        val creatorXml = if (book.author.isNotBlank()) {
            "\n    <dc:creator>${book.author.escapeXml()}</dc:creator>"
        } else {
            ""
        }
        val langXml = if (!book.language.isNullOrBlank()) {
            "\n    <dc:language>${book.language.escapeXml()}</dc:language>"
        } else {
            ""
        }
        val manifestChapters = book.chapters.indices.joinToString("\n") { index ->
            """    <item id="ch$index" href="${chapterFileName(index)}" media-type="application/xhtml+xml"/>"""
        }
        val spineChapters = book.chapters.indices.joinToString("\n") { index ->
            """    <itemref idref="ch$index"/>"""
        }
        return """<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="uid">${bookUuid.escapeXml()}</dc:identifier>
    <dc:title>${book.title.escapeXml()}</dc:title>$creatorXml$langXml
    <meta property="dcterms:modified">$modified</meta>
  </metadata>
  <manifest>
    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
$manifestChapters
  </manifest>
  <spine toc="ncx">
$spineChapters
  </spine>
</package>
"""
    }

    private fun writeZipText(zip: ZipOutputStream, entryName: String, content: String) {
        val entry = ZipEntry(entryName)
        zip.putNextEntry(entry)
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? {
        return try {
            val decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeStrictSample(bytes: ByteArray, sampleLen: Int, charset: Charset): String? {
        val maxTrim = minOf(4, sampleLen)
        for (trim in 0..maxTrim) {
            val len = sampleLen - trim
            if (len <= 0) break
            try {
                val decoder = charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                return decoder.decode(ByteBuffer.wrap(bytes, 0, len)).toString()
            } catch (_: Exception) {
                if (sampleLen == bytes.size) return null
            }
        }
        return null
    }

    private fun scoreDecodedText(text: String): Int {
        var score = 0
        for (c in text) {
            when {
                c in '\u3040'..'\u30FF' -> score += 4 // Hiragana / Katakana
                c in '\uAC00'..'\uD7AF' -> score += 4 // Hangul syllables
                c in '\u4E00'..'\u9FFF' -> score += 2 // CJK Unified Ideographs
                c == '。' || c == '、' || c == '，' || c == '「' || c == '」' || c == '“' || c == '”' -> score += 3
                c in '\uFF61'..'\uFF9F' -> score -= 2 // Halfwidth katakana (classic mojibake signal)
                c == '\uFFFD' || c in '\uE000'..'\uF8FF' -> score -= 10
            }
        }
        return score
    }

    private fun stripIllegalXmlChars(s: String): String {
        var needsClean = false
        for (c in s) {
            val code = c.code
            if (code < 0x20 && code != 0x09 && code != 0x0A && code != 0x0D) {
                needsClean = true
                break
            }
        }
        if (!needsClean) return s
        return buildString(s.length) {
            for (c in s) {
                val code = c.code
                if (code >= 0x20 || code == 0x09 || code == 0x0A || code == 0x0D) {
                    append(c)
                }
            }
        }
    }

    private fun String.escapeXml(): String = buildString(length) {
        for (c in this@escapeXml) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(c)
            }
        }
    }
}
