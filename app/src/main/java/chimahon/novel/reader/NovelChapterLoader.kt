package chimahon.novel.reader

import android.content.Context
import chimahon.novel.cache.NovelChapterCache
import chimahon.novel.download.NovelDownloadProvider
import chimahon.novel.manager.NovelSourceManager
import chimahon.novel.plugin.SimpleLNReaderSource
import chimahon.novel.ui.detail.SourceChapterBookBuilder
import chimahon.novel.data.BookStorage
import eu.kanade.tachiyomi.sourcenovel.HttpNovelSource
import eu.kanade.tachiyomi.sourcenovel.NovelSource
import eu.kanade.tachiyomi.sourcenovel.model.ChapterContent
import eu.kanade.tachiyomi.sourcenovel.model.SNChapter
import eu.kanade.tachiyomi.sourcenovel.model.SNNovel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import tachiyomi.domain.novel.model.toSNNovel
import tachiyomi.domain.novel.repository.NovelChapterRepository
import tachiyomi.domain.novel.repository.NovelRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

/**
 * Source-agnostic chapter loading: one call resolves downloads (sacred
 * files) → bounded cache → network, and either returns HTML or throws. No
 * readiness polling — callers map success to content and failure to their
 * loading/error states.
 */
class NovelChapterLoader(
    private val app: Context = Injekt.get(),
    private val novelRepository: NovelRepository = Injekt.get(),
    private val novelChapterRepository: NovelChapterRepository = Injekt.get(),
    private val sourceManager: NovelSourceManager = Injekt.get(),
    private val downloadProvider: NovelDownloadProvider = Injekt.get(),
    private val htmlCache: NovelChapterCache = Injekt.get(),
) {

    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<String>>()

    suspend fun loadChapterHtml(bookId: String, spineIndex: Int, novelId: Long? = null): String {
        val flightKey = "$bookId:$spineIndex:${novelId ?: -1L}"
        val mine = CompletableDeferred<String>()
        val existing = inFlight.putIfAbsent(flightKey, mine)
        if (existing != null) return existing.await()
        try {
            val html = loadChapterHtmlInternal(bookId, spineIndex, novelId)
            mine.complete(html)
            return html
        } catch (t: Throwable) {
            mine.completeExceptionally(t)
            throw t
        } finally {
            inFlight.remove(flightKey, mine)
        }
    }

    private suspend fun loadChapterHtmlInternal(bookId: String, spineIndex: Int, novelId: Long?): String =
        withContext(Dispatchers.IO) {
            val resolved = resolve(bookId, spineIndex, novelId) ?: throw IllegalStateException("Unknown chapter")
            val (source, novel, chapter) = resolved
            val chapterUrl = (source as? HttpNovelSource)?.getChapterUrl(chapter)
            val siteOrigin = (source as? SimpleLNReaderSource)?.baseUrl?.trim()?.trimEnd('/')
                ?.takeIf { it.isNotBlank() }?.let { "$it/" }
            val baseUrl = chapterUrl ?: siteOrigin.orEmpty()
            val headers = (source as? SimpleLNReaderSource)?.downloadHeaders(chapter.url)
            val referer = chapterUrl ?: headers?.get("Referer") ?: siteOrigin
            val userAgent = headers?.get("User-Agent")

            findDownloadedContent(source, novel.title, chapter)?.let { (raw, isHtml) ->
                val xhtml = if (isHtml) buildHtml(raw, baseUrl) else buildText(raw)
                return@withContext mirror(bookId, xhtml, referer, userAgent)
            }
            val key = NovelChapterCache.cacheKey(source.id, novel.url, chapter.url)
            htmlCache.getHtml(key)?.let { cached ->
                val normalized = SourceChapterBookBuilder.normalizeChapterImages(cached, baseUrl)
                return@withContext mirror(bookId, normalized, referer, userAgent)
            }

            val built = toXhtml(source.getChapterContent(chapter), baseUrl)
            htmlCache.putHtml(key, built)
            mirror(bookId, built, referer, userAgent)
        }

    private fun findDownloadedContent(
        source: NovelSource,
        novelTitle: String,
        chapter: SNChapter,
    ): Pair<String, Boolean>? {
        if (novelTitle.isBlank()) return null
        return try {
            downloadProvider.readDownloadedContent(chapter.name, novelTitle, source)
                ?.let { it.content to it.isHtml }
        } catch (_: Exception) {
            null
        }
    }

    private fun toXhtml(content: ChapterContent, baseUrl: String = ""): String {
        if (content.isBlankContent()) throw IllegalStateException("Empty chapter")
        return SourceChapterBookBuilder.chapterContentToXhtml(content, baseUrl)
    }

    private fun ChapterContent.isBlankContent(): Boolean = when (this) {
        is ChapterContent.Text -> text.isBlank()
        is ChapterContent.Html -> html.isBlank()
        is ChapterContent.Images -> urls.isEmpty()
        is ChapterContent.Mixed -> items.isEmpty()
    }

    private fun buildHtml(raw: String, baseUrl: String = ""): String =
        SourceChapterBookBuilder.buildHtmlChapterXhtml(raw, baseUrl)

    private fun buildText(raw: String): String =
        SourceChapterBookBuilder.buildChapterXhtml(raw)

    private suspend fun mirror(
        bookId: String,
        xhtml: String,
        referer: String? = null,
        userAgent: String? = null,
    ): String {
        val dir = File(BookStorage.getBookDirectory(app, bookId), SourceChapterBookBuilder.CONTENT_DIR)
            .apply { mkdirs() }
        return SourceChapterBookBuilder.mirrorChapterImages(xhtml, dir, referer, userAgent)
    }

    private data class Resolved(
        val source: NovelSource,
        val novel: SNNovel,
        val chapter: SNChapter,
    )

    private suspend fun resolve(bookId: String, spineIndex: Int, novelId: Long?): Resolved? {
        if (spineIndex < 0) return null
        // Row identity + number-ordered chapters.
        if (novelId != null) {
            val dbNovel = runCatching { novelRepository.getNovelById(novelId) }.getOrNull() ?: return null
            // Local books and downloaded EPUB volumes read their EPUB files directly.
            if (dbNovel.isLocal) return null
            val source = sourceManager.getNovelSource(dbNovel.source) ?: return null
            val row = novelChapterRepository.getChaptersByNovelId(dbNovel.id)
                .sortedBy { it.chapterNumber }
                .getOrNull(spineIndex) ?: return null
            if (chimahon.novel.source.NovelLocalSource.isVolumeChapterUrl(row.url)) return null
            val chapter = SNChapter(
                url = row.url,
                name = row.name,
                chapter_number = row.chapterNumber,
                date_upload = row.dateUpload,
                scanlator = row.scanlator,
            )
            return Resolved(source, dbNovel.toSNNovel(), chapter)
        }
        val bookDir = BookStorage.getBookDirectory(app, bookId)
        val metadata = BookStorage.loadMetadata(bookDir) ?: return null
        val sourceId = metadata.novelSourceId ?: return null
        val source = sourceManager.getNovelSource(sourceId) ?: return null

        // Sidecar first: works for any novel, no library needed.
        val stored = SourceChapterBookBuilder.readChapterList(bookDir)?.getOrNull(spineIndex)
        if (stored != null) {
            val novelUrl = metadata.novelUrl ?: return null
            val novel = SNNovel(url = novelUrl, title = metadata.title.orEmpty())
            val chapter = SNChapter(
                url = stored.url,
                name = stored.name,
                chapter_number = stored.number,
            )
            return Resolved(source, novel, chapter)
        }

        // Fallback: library novels resolve through the DB in reading order.
        val novelUrl = metadata.novelUrl ?: return null
        val dbNovel = novelRepository.getNovelByUrlAndSourceId(novelUrl, sourceId) ?: return null
        if (dbNovel.isLocal) return null
        val row = novelChapterRepository.getChaptersByNovelId(dbNovel.id)
            .sortedBy { it.chapterNumber }
            .getOrNull(spineIndex) ?: return null
        if (chimahon.novel.source.NovelLocalSource.isVolumeChapterUrl(row.url)) return null
        val chapter = SNChapter(
            url = row.url,
            name = row.name,
            chapter_number = row.chapterNumber,
            date_upload = row.dateUpload,
            scanlator = row.scanlator,
        )
        return Resolved(source, dbNovel.toSNNovel(), chapter)
    }
}
