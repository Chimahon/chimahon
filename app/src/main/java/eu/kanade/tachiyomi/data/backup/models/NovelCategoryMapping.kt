package eu.kanade.tachiyomi.data.backup.models

import chimahon.novel.data.NovelCategory
import tachiyomi.domain.novel.model.NovelCategory.Companion.SYSTEM_CATEGORY_ID

// "default" is the old sidecar id. SQLite represents the same slot as row zero.
// Its label is localized and user-defined categories can legitimately share that label.
internal fun String.isDefaultNovelCategoryId() =
    this == NovelCategory.UNCATEGORIZED_ID || this == SYSTEM_CATEGORY_ID.toString()

internal fun BackupNovelCategory.isNamedCategory() =
    !id.isDefaultNovelCategoryId() && id.isNotBlank() && order >= 0 && name.isNotBlank()

internal fun normalizeNovelCategoryIds(ids: List<String>) =
    ids.filterNot { it.isBlank() || it.isDefaultNovelCategoryId() }.distinct()

internal fun categoryKey(name: String) = name.trim().lowercase()
