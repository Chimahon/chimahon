package eu.kanade.tachiyomi.data.backup.models

import chimahon.novel.data.NovelCategory
import tachiyomi.domain.library.service.NovelLibraryPreferences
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

// The default assignment preference also stores a row id. Translate it through
// the same table as book memberships, leaving "ask" (-1) and Default (0) intact.
internal fun BackupPreference.remapNovelDefault(resolve: (String) -> String?): BackupPreference? {
    if (key != NovelLibraryPreferences.NOVEL_DEFAULT_CATEGORY_PREF_KEY) return this
    val current = (value as? IntPreferenceValue)?.value ?: return null
    if (current <= 0) return this
    val target = resolve(current.toString())?.toIntOrNull() ?: return null
    return copy(value = IntPreferenceValue(target))
}
