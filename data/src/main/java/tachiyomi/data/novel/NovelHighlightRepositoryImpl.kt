package tachiyomi.data.novel

import kotlinx.coroutines.flow.Flow
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.novel.model.NovelHighlight
import tachiyomi.domain.novel.repository.NovelHighlightRepository

fun mapNovelHighlight(
    _id: Long,
    novel_id: Long,
    chapter_url: String,
    spine: Long,
    begin: Long,
    end: Long,
    text: String,
    color: Long,
    created_at: Long,
    updated_at: Long,
    version: Long,
    deleted: Long,
): NovelHighlight = NovelHighlight(
    id = _id,
    novelId = novel_id,
    chapterUrl = chapter_url,
    spine = spine.toInt(),
    begin = begin.toInt(),
    end = end.toInt(),
    text = text,
    color = color.toInt(),
    createdAt = created_at,
    updatedAt = updated_at,
    version = version,
    deleted = deleted != 0L,
)

class NovelHighlightRepositoryImpl(
    private val handler: DatabaseHandler,
) : NovelHighlightRepository {

    override suspend fun insert(highlight: NovelHighlight): Long {
        return handler.await(inTransaction = true) {
            novel_highlightsQueries.insert(
                novelId = highlight.novelId,
                chapterUrl = highlight.chapterUrl,
                spine = highlight.spine.toLong(),
                begin = highlight.begin.toLong(),
                end = highlight.end.toLong(),
                text = highlight.text,
                color = highlight.color.toLong(),
                createdAt = highlight.createdAt,
                updatedAt = highlight.updatedAt,
                version = highlight.version,
                deleted = if (highlight.deleted) 1L else 0L,
            )
            novel_highlightsQueries.selectLastInsertedRowId().executeAsOne()
        }
    }

    override suspend fun update(highlight: NovelHighlight) {
        handler.await {
            novel_highlightsQueries.update(
                id = highlight.id,
                chapterUrl = highlight.chapterUrl,
                spine = highlight.spine.toLong(),
                begin = highlight.begin.toLong(),
                end = highlight.end.toLong(),
                text = highlight.text,
                color = highlight.color.toLong(),
                updatedAt = highlight.updatedAt,
                version = highlight.version,
                deleted = if (highlight.deleted) 1L else 0L,
            )
        }
    }

    override suspend fun softDelete(id: Long) {
        handler.await {
            novel_highlightsQueries.softDelete(
                updatedAt = System.currentTimeMillis(),
                id = id,
            )
        }
    }

    override suspend fun getByNovelId(novelId: Long): List<NovelHighlight> {
        return handler.awaitList {
            novel_highlightsQueries.getHighlightsByNovelId(novelId, ::mapNovelHighlight)
        }
    }

    override suspend fun getByNovelIdIncludingDeleted(novelId: Long): List<NovelHighlight> {
        return handler.awaitList {
            novel_highlightsQueries.getHighlightsByNovelIdIncludingDeleted(novelId, ::mapNovelHighlight)
        }
    }

    override suspend fun getByChapter(novelId: Long, chapterUrl: String): List<NovelHighlight> {
        return handler.awaitList {
            novel_highlightsQueries.getHighlightsByChapter(novelId, chapterUrl, ::mapNovelHighlight)
        }
    }

    override fun subscribeByNovelId(novelId: Long): Flow<List<NovelHighlight>> {
        return handler.subscribeToList {
            novel_highlightsQueries.getHighlightsByNovelId(novelId, ::mapNovelHighlight)
        }
    }
}
