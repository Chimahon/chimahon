package tachiyomi.domain.novel.model

import kotlinx.serialization.Serializable

@Serializable
data class NovelHighlight(
    val id: Long,
    val novelId: Long,
    val chapterUrl: String,
    val spine: Int,
    val begin: Int,
    val end: Int,
    val text: String,
    val color: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val version: Long,
    val deleted: Boolean,
)
