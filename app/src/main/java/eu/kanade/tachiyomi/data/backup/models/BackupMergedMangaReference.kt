package eu.kanade.tachiyomi.data.backup.models

import exh.source.MERGED_SOURCE_ID
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import tachiyomi.domain.manga.model.MergedMangaReference

/*
* SY merged manga backup class
 */
@Serializable
data class BackupMergedMangaReference(
    @EncodeDefault
    @ProtoNumber(1) var isInfoManga: Boolean = false,
    @EncodeDefault
    @ProtoNumber(2) var getChapterUpdates: Boolean = false,
    @EncodeDefault
    @ProtoNumber(3) var chapterSortMode: Int = 0,
    @EncodeDefault
    @ProtoNumber(4) var chapterPriority: Int = 0,
    @EncodeDefault
    @ProtoNumber(5) var downloadChapters: Boolean = false,
    @EncodeDefault
    @ProtoNumber(6) var mergeUrl: String = "",
    @ProtoNumber(7) var mangaUrl: String,
    @EncodeDefault
    @ProtoNumber(8) var mangaSourceId: Long = 0,
) {
    fun getMergedMangaReference(): MergedMangaReference {
        return MergedMangaReference(
            isInfoManga = isInfoManga,
            getChapterUpdates = getChapterUpdates,
            chapterSortMode = chapterSortMode,
            chapterPriority = chapterPriority,
            downloadChapters = downloadChapters,
            mergeUrl = mergeUrl,
            mangaUrl = mangaUrl,
            mangaSourceId = mangaSourceId,
            mergeId = null,
            mangaId = null,
            id = -1,
        )
    }
}

// Recent TachiyomiSY backups store the parent URL on the manga and merge-wide
// settings separately (field 604). Older backups include a self-reference instead.
@Serializable
data class BackupMergeSettings(
    @ProtoNumber(1) val chapterSortMode: Int = 0,
    @ProtoNumber(2) val infoMangaUrl: String = "",
    @ProtoNumber(3) val infoMangaSourceId: Long = 0,
)

internal fun BackupManga.referencesForRestore(): List<BackupMergedMangaReference> {
    if (source != MERGED_SOURCE_ID || mergedMangaReferences.isEmpty()) return mergedMangaReferences

    val settings = mergeSettings
    val references = mergedMangaReferences.map { entry ->
        val isInfo = if (settings == null || settings.infoMangaUrl.isEmpty()) {
            entry.isInfoManga
        } else {
            entry.mangaSourceId == settings.infoMangaSourceId && entry.mangaUrl == settings.infoMangaUrl
        }
        entry.copy(mergeUrl = entry.mergeUrl.ifEmpty { url }, isInfoManga = isInfo)
    }
    if (references.any { it.mangaSourceId == MERGED_SOURCE_ID }) return references

    return references + BackupMergedMangaReference(
        mangaSourceId = source,
        mangaUrl = url,
        mergeUrl = url,
        chapterSortMode = settings?.chapterSortMode ?: 0,
        chapterPriority = -1,
    )
}

val backupMergedMangaReferenceMapper =
    {
            _: Long,
            isInfoManga: Boolean,
            getChapterUpdates: Boolean,
            chapterSortMode: Long,
            chapterPriority: Long,
            downloadChapters: Boolean,
            _: Long,
            mergeUrl: String,
            _: Long?,
            mangaUrl: String,
            mangaSourceId: Long,
        ->
        BackupMergedMangaReference(
            isInfoManga = isInfoManga,
            getChapterUpdates = getChapterUpdates,
            chapterSortMode = chapterSortMode.toInt(),
            chapterPriority = chapterPriority.toInt(),
            downloadChapters = downloadChapters,
            mergeUrl = mergeUrl,
            mangaUrl = mangaUrl,
            mangaSourceId = mangaSourceId,
        )
    }
