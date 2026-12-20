package tachiyomi.domain.novel.repository

import kotlinx.coroutines.flow.Flow
import tachiyomi.domain.novel.model.NovelHighlight

interface NovelHighlightRepository {

    suspend fun insert(highlight: NovelHighlight): Long

    suspend fun update(highlight: NovelHighlight)

    suspend fun softDelete(id: Long)

    suspend fun getByNovelId(novelId: Long): List<NovelHighlight>

    suspend fun getByNovelIdIncludingDeleted(novelId: Long): List<NovelHighlight>

    suspend fun getByChapter(novelId: Long, chapterUrl: String): List<NovelHighlight>

    fun subscribeByNovelId(novelId: Long): Flow<List<NovelHighlight>>
}
