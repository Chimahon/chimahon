package eu.kanade.tachiyomi.data.backup.models

import chimahon.novel.data.NovelCategory
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.library.service.LibraryPreferences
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

internal enum class CategoryLibrary { MANGA, ANIME, NOVEL }

internal fun String.categoryLibrary(): CategoryLibrary? = when (this) {
    NovelLibraryPreferences.NOVEL_DEFAULT_CATEGORY_PREF_KEY,
    "novel_update_categories", "novel_update_categories_exclude" -> CategoryLibrary.NOVEL
    LibraryPreferences.DEFAULT_ANIME_CATEGORY_PREF_KEY,
    "animelib_update_categories", "animelib_update_categories_exclude", "remove_exclude_anime_categories" ->
        CategoryLibrary.ANIME
    in LibraryPreferences.categoryPreferenceKeys, in DownloadPreferences.categoryPreferenceKeys -> CategoryLibrary.MANGA
    else -> null
}

// Defaults and include/exclude filters use row ids. Translate them through the
// same table as book memberships, leaving "ask" (-1) and Default (0) intact.
internal fun BackupPreference.remapCategoryIds(
    resolve: (CategoryLibrary, String) -> String?,
): BackupPreference? {
    val library = key.categoryLibrary() ?: return this
    fun translate(id: String) = if (id == "-1" || id == "0") id else resolve(library, id)
    return when (value) {
        is IntPreferenceValue -> {
            val mapped = translate(value.value.toString())?.toIntOrNull() ?: return null
            copy(value = IntPreferenceValue(mapped))
        }
        is StringSetPreferenceValue -> {
            val mapped = value.value.mapNotNull(::translate).toSet()
            if (value.value.isNotEmpty() && mapped.isEmpty()) return null
            copy(value = StringSetPreferenceValue(mapped))
        }
        else -> null
    }
}

internal fun List<BackupCategory>.mapIdTo(id: String, target: List<BackupCategory>): String? {
    val original = find { it.id.toString() == id && it.order >= 0 } ?: return null
    return target.find { it.name == original.name }?.id?.toString()
}
