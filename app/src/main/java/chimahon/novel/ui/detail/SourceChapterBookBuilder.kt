package chimahon.novel.ui.detail

import android.content.Context
import chimahon.novel.data.BookStorage
import eu.kanade.tachiyomi.sourcenovel.NovelSource
import org.jsoup.Jsoup
import org.jsoup.safety.Safelist
import eu.kanade.tachiyomi.sourcenovel.model.ChapterContent
import eu.kanade.tachiyomi.sourcenovel.model.ContentItem
import eu.kanade.tachiyomi.sourcenovel.model.SNNovel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

object SourceChapterBookBuilder {

    /**
     * Ensures the cache dir for a book exists and hands it back. Chapter
     * content, images and resume state all resolve on demand (DB + loader);
     * nothing is pre-written here anymore.
     */
    fun ensureBookDir(context: Context, bookId: String): File {
        return BookStorage.getBookDirectory(context, bookId).apply { mkdirs() }
    }

    private val SAFELIST = Safelist.relaxed()
        .addTags("ruby", "rt", "rp", "sup", "sub")
        .addAttributes("img", "src", "alt", "width", "height", "style")
        .addAttributes("a", "href", "title", "rel")
        .addAttributes(":all", "style", "class", "id", "lang", "dir", "title")
        .addProtocols("img", "src", "http", "https", "data")
        .addProtocols("a", "href", "http", "https", "mailto")

    private fun String.escapeXml(): String = this
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun String.escapeUrl(): String = this
        .replace("\\", "\\\\")
        .replace("&", "&amp;")
        .replace("<", "%3C")
        .replace(">", "%3E")
        .replace("\"", "%22")

    fun bookId(source: NovelSource, novel: SNNovel) = bookId(source.id, novel.url.ifBlank { novel.title })

    internal fun bookId(sourceId: Long, urlOrTitle: String): String {
        val key = "$sourceId:$urlOrTitle"
        return "src_${sourceId}_${key.sha256().take(16)}"
    }

    internal fun chapterContentToXhtml(content: ChapterContent, baseUrl: String = ""): String = when (content) {
        is ChapterContent.Text -> buildChapterXhtml(content.text)
        is ChapterContent.Html -> buildHtmlChapterXhtml(content.html, baseUrl)
        is ChapterContent.Images -> buildImageChapterXhtml(content.urls, baseUrl)
        is ChapterContent.Mixed -> buildMixedChapterXhtml(content.items, baseUrl)
    }

    internal fun resolveChapterImageUrl(raw: String, baseUrl: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("data:", ignoreCase = true)
        ) {
            return trimmed
        }
        if (trimmed.startsWith("//")) {
            val scheme = if (baseUrl.startsWith("http://", ignoreCase = true)) "http:" else "https:"
            return "$scheme$trimmed"
        }
        if (baseUrl.isNotBlank()) {
            runCatching { java.net.URI(baseUrl).resolve(trimmed).toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
        }
        return trimmed
    }

    internal fun normalizeChapterImages(html: String, baseUrl: String = ""): String {
        if (!html.contains("<img", ignoreCase = true)) return html
        return try {
            val doc = Jsoup.parseBodyFragment(html, baseUrl)
            for (img in doc.select("img")) {
                var src = img.attr("src").trim()
                val isPlaceholder = src.isBlank() ||
                    src.startsWith("data:image/svg", ignoreCase = true) ||
                    src.startsWith("data:image/gif", ignoreCase = true)
                if (isPlaceholder) {
                    val lazyAttr = listOf("data-src", "data-lazy-src", "data-original", "data-url", "data-actualsrc")
                        .firstNotNullOfOrNull { attr -> img.attr(attr).trim().takeIf { it.isNotBlank() } }
                        ?: listOf("srcset", "data-srcset")
                            .firstNotNullOfOrNull { attr ->
                                img.attr(attr)
                                    .substringBefore(",")
                                    .trim()
                                    .substringBefore(" ")
                                    .trim()
                                    .takeIf { it.isNotBlank() }
                            }
                    if (!lazyAttr.isNullOrBlank()) {
                        src = lazyAttr
                    }
                }
                if (src.isNotBlank()) {
                    img.attr("src", src)
                    val resolved = img.absUrl("src").ifBlank { resolveChapterImageUrl(src, baseUrl) }
                    if (resolved.isNotBlank()) {
                        img.attr("src", resolved)
                    }
                }
            }
            doc.body().html()
        } catch (_: Exception) {
            html
        }
    }

    internal fun buildChapterXhtml(text: String): String = """<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml">
<head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1.0"/></head>
<body>
${text.escapeXml().replace("\n\n", "</p><p>").let { "<p>$it</p>" }}
</body>
</html>"""

    internal fun buildHtmlChapterXhtml(html: String, baseUrl: String = ""): String {
        val normalized = normalizeChapterImages(html, baseUrl)
        val sanitized = if (baseUrl.isNotBlank()) {
            Jsoup.clean(normalized, baseUrl, SAFELIST)
        } else {
            Jsoup.clean(normalized, SAFELIST)
        }
        return """<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml">
<head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1.0"/></head>
<body>
$sanitized
</body>
</html>"""
    }

    private fun buildImageChapterXhtml(imageUrls: List<String>, baseUrl: String = ""): String {
        val images = imageUrls.joinToString("\n") { url ->
            val resolved = resolveChapterImageUrl(url, baseUrl)
            """<div style="text-align:center;margin:0;page-break-after:always;"><img src="${resolved.escapeUrl()}" style="max-width:100%;height:auto;object-fit:contain;"/></div>"""
        }
        return """<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml">
<head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1.0"/></head>
<body>
$images
</body>
</html>"""
    }

    private fun buildMixedChapterXhtml(items: List<ContentItem>, baseUrl: String = ""): String {
        val body = items.joinToString("\n") { item ->
            when (item) {
                is ContentItem.Text -> item.text.escapeXml()
                is ContentItem.Image -> {
                    val resolved = resolveChapterImageUrl(item.url, baseUrl)
                    """<div style="text-align:center;"><img src="${resolved.escapeUrl()}" style="max-width:100%;height:auto;"/></div>"""
                }
                is ContentItem.Html -> {
                    val normalized = normalizeChapterImages(item.html, baseUrl)
                    if (baseUrl.isNotBlank()) Jsoup.clean(normalized, baseUrl, SAFELIST) else Jsoup.clean(normalized, SAFELIST)
                }
                is ContentItem.Images -> item.urls.joinToString("") { url ->
                    val resolved = resolveChapterImageUrl(url, baseUrl)
                    """<div style="text-align:center;"><img src="${resolved.escapeUrl()}" style="max-width:100%;height:auto;"/></div>"""
                }
                is ContentItem.Mixed -> buildMixedChapterXhtml(item.items, baseUrl)
            }
        }
        return """<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml">
<head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1.0"/></head>
<body>
$body
</body>
</html>"""
    }

    private fun String.sha256(): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    internal const val CONTENT_DIR = "OEBPS"
    private const val MIRRORED_IMAGE_PREFIX = "img_"

    private const val CHAPTER_LIST_FILE = "source_chapters.json"

    @Serializable
    data class StoredChapter(
        val url: String,
        val name: String,
        val number: Float,
    )

    fun readChapterList(bookDir: File): List<StoredChapter>? {
        return try {
            BookStorage.load<List<StoredChapter>>(bookDir, CHAPTER_LIST_FILE)
        } catch (_: Exception) {
            null
        }
    }

    private const val MAX_MIRRORED_IMAGE_BYTES = 8 * 1024 * 1024

    private const val DEFAULT_IMAGE_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    /**
     * Mirrors remote chapter images into [contentDir] for offline reading,
     * rewriting their srcs to local filenames. Anything that fails keeps its
     * remote URL. Operates on full xhtml documents; returns the (possibly
     * re-serialized) document.
     */
    internal suspend fun mirrorChapterImages(
        xhtml: String,
        contentDir: java.io.File,
        referer: String? = null,
        userAgent: String? = null,
    ): String {
        if (!xhtml.contains("<img", ignoreCase = true)) return xhtml
        return try {
            val client = Injekt.get<eu.kanade.tachiyomi.network.NetworkHelper>().client
            val effectiveUserAgent = userAgent?.takeIf { it.isNotBlank() }
                ?: runCatching { Injekt.get<eu.kanade.tachiyomi.network.NetworkPreferences>().defaultUserAgent().get() }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                ?: DEFAULT_IMAGE_UA
            val doc = Jsoup.parse(xhtml)
            val targets = mutableListOf<Triple<org.jsoup.nodes.Element, String, File>>()
            val missing = linkedMapOf<String, Pair<String, File>>()
            for (img in doc.select("img[src]")) {
                var src = img.attr("src").trim()
                if (src.startsWith("//")) src = "https:$src"
                if (src.isBlank() || !(src.startsWith("http://") || src.startsWith("https://"))) continue
                val fileName = "img_" + src.sha256().take(16) + src.guessImageExtension()
                val target = File(contentDir, fileName)
                targets += Triple(img, fileName, target)
                if ((!target.isFile || target.length() <= 0L || target.hasUnsupportedImageHeader()) && fileName !in missing) {
                    missing[fileName] = src to target
                }
            }
            if (missing.isNotEmpty()) {
                coroutineScope {
                    missing.values.map { (src, target) ->
                        async(Dispatchers.IO) {
                            runCatching {
                                val requestBuilder = okhttp3.Request.Builder()
                                    .url(src)
                                    .header("User-Agent", effectiveUserAgent)
                                    .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                                if (!referer.isNullOrBlank()) {
                                    requestBuilder.header("Referer", referer)
                                }
                                client.newCall(requestBuilder.build()).execute().use { response ->
                                    if (!response.isSuccessful) return@use
                                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                                    if (contentType.startsWith("text/html")) return@use
                                    val bytes = response.body.bytes()
                                    if (bytes.isEmpty() || bytes.size > MAX_MIRRORED_IMAGE_BYTES) return@use
                                    target.writeBytes(transcodeForEngine(bytes))
                                }
                            }
                        }
                    }.awaitAll()
                }
            }
            var changed = false
            for ((img, fileName, target) in targets) {
                if (target.isFile && target.length() > 0L) {
                    img.attr("src", fileName)
                    changed = true
                }
            }
            if (!changed) xhtml else doc.html()
        } catch (_: Exception) {
            xhtml
        }
    }

    /**
     * The native engine decodes JPEG/PNG/GIF only (stb_image). Sources
     * routinely serve WebP at .jpg URLs (and AVIF/HEIC elsewhere); mirrored
     * verbatim they were silently skipped by the renderer. Transcode those
     * to JPEG via BitmapFactory; anything already engine-readable (or
     * undecodable here) passes through untouched.
     */
    private fun transcodeForEngine(bytes: ByteArray): ByteArray {
        if (!isEngineUnsupportedHeader(bytes)) return bytes
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outWidth.toLong() * bounds.outHeight.toLong() > 24_000_000L
        ) {
            return bytes
        }
        val bitmap = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return bytes
        val stream = ByteArrayOutputStream()
        val ok = runCatching { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, stream) }.getOrDefault(false)
        bitmap.recycle()
        return if (ok && stream.size() > 0) stream.toByteArray() else bytes
    }

    private fun isEngineUnsupportedHeader(header: ByteArray): Boolean {
        if (header.size < 12) return false
        val riff = header.decodeToString(0, 4).equals("RIFF", ignoreCase = true)
        val webp = header.decodeToString(8, 12).equals("WEBP", ignoreCase = true)
        if (riff && webp) return true
        val ftyp = header.decodeToString(4, 8).equals("ftyp", ignoreCase = true)
        if (ftyp) {
            val brand = header.decodeToString(8, 12).lowercase()
            if (brand in setOf("avif", "avis", "mif1", "mif2", "heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs", "msf1")) return true
        }
        return false
    }

    private fun File.hasUnsupportedImageHeader(): Boolean {
        if (!isFile) return false
        val header = ByteArray(16)
        val read = runCatching {
            java.io.FileInputStream(this).use { it.read(header) }
        }.getOrDefault(0)
        return read >= 12 && isEngineUnsupportedHeader(header.copyOf(read))
    }

    private fun String.guessImageExtension(): String {
        val ext = substringBefore("?").substringAfterLast(".", "").lowercase()
        return if (ext.length in 3..4 && ext.all { it.isLetterOrDigit() }) ".$ext" else ".jpg"
    }
}
