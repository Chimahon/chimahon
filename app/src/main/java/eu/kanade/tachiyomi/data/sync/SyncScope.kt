package eu.kanade.tachiyomi.data.sync

import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import tachiyomi.core.common.preference.Preference

// These preferences select the account, destination and sections for this device.
// Older backups can contain them because the keys predate the app-state prefix.
internal fun BackupPreference.isSyncConfiguration() = key.startsWith("connection_webdav_") ||
    key.startsWith("connection_sync_client_") || key.startsWith("sync_") || key == "anime_entries"

/** Project both outbound and incoming snapshots onto this device's enabled sections. */
internal fun Backup.forSync(scope: SyncSettings): Backup = with(scope) {
    fun List<BackupPreference>.allowed() = filterNot {
        Preference.isAppState(it.key) ||
            (!privateSettings && (Preference.isPrivate(it.key) || it.key == "pref_jimaku_api_key"))
    }
    val manga = backupManga.filter { libraryEntries && (readEntries || it.favorite || it.favoriteModifiedAt != null) }
    val favoriteParents = backupAnime.filter { it.favorite }.mapNotNullTo(mutableSetOf()) { it.id }
    val anime = backupAnime.filter { animeEntries && (readEntries || it.favorite || it.parentId in favoriteParents) }
    this@forSync.copy(
        backupManga = manga.map { item ->
            item.copy(
                chapters = item.chapters.takeIf { chapters }.orEmpty(),
                history = item.history.takeIf { history }.orEmpty(),
                categories = item.categories.takeIf { categories }.orEmpty(),
                tracking = item.tracking.takeIf { tracking }.orEmpty(),
                customTitle = item.customTitle.takeIf { customInfo },
                customArtist = item.customArtist.takeIf { customInfo },
                customAuthor = item.customAuthor.takeIf { customInfo },
                customDescription = item.customDescription.takeIf { customInfo },
                customGenre = item.customGenre.takeIf { customInfo },
                customStatus = if (customInfo) item.customStatus else 0,
                customThumbnailUrl = item.customThumbnailUrl.takeIf { customInfo },
            )
        },
        backupAnime = anime.map { item ->
            item.copy(
                episodes = item.episodes.takeIf { chapters }.orEmpty(),
                history = item.history.takeIf { history }.orEmpty(),
                categories = item.categories.takeIf { categories }.orEmpty(),
                tracking = item.tracking.takeIf { tracking }.orEmpty(),
            )
        },
        backupSources = backupSources.takeIf { libraryEntries || sourceNovelLibrary }.orEmpty(),
        backupAnimeSources = backupAnimeSources.takeIf { animeEntries }.orEmpty(),
        backupCategories = backupCategories.takeIf { categories && libraryEntries }.orEmpty(),
        backupAnimeCategories = backupAnimeCategories.takeIf { categories && animeEntries }.orEmpty(),
        backupPreferences = backupPreferences.takeIf { appSettings }.orEmpty().allowed().filterNot { it.isSyncConfiguration() },
        backupSourcePreferences = backupSourcePreferences.takeIf { sourceSettings }.orEmpty()
            .map { it.copy(prefs = it.prefs.allowed()) },
        backupExtensionStores = backupExtensionStores.takeIf { extensionStores }.orEmpty(),
        backupAnimeExtensionRepo = backupAnimeExtensionRepo.takeIf { extensionStores }.orEmpty(),
        backupNovelExtensionRepo = backupNovelExtensionRepo.takeIf { extensionStores }.orEmpty(),
        backupSavedSearches = backupSavedSearches.takeIf { savedSearchesFeeds }.orEmpty(),
        backupFeeds = backupFeeds.takeIf { savedSearchesFeeds }.orEmpty(),
        backupNovelCategories = backupNovelCategories.takeIf { novels && categories }.orEmpty(),
        backupNovels = backupNovels.takeIf { novels }.orEmpty().map { book ->
            book.copy(
                chapters = book.chapters.takeIf { chapters }.orEmpty(),
                history = book.history.takeIf { history }.orEmpty(),
                categoryIds = book.categoryIds.takeIf { categories }.orEmpty(),
                // Do not apply a legacy bookmark when chapter sync is disabled.
                lastModified = if (history && chapters) book.lastModified else 0,
                chapterIndex = if (chapters) book.chapterIndex else 0,
                progress = if (chapters) book.progress else 0.0,
                characterCount = if (chapters) book.characterCount else 0,
            )
        },
        backupSourceNovels = backupSourceNovels.takeIf { sourceNovelLibrary }.orEmpty().map { book ->
            book.copy(
                chapters = book.chapters.takeIf { chapters }.orEmpty(),
                history = book.history.takeIf { history }.orEmpty(),
                categoryNames = book.categoryNames.takeIf { categories }.orEmpty(),
            )
        },
        // These manual-backup sections are not part of the sync protocol.
        backupSearchHistory = emptyList(),
        backupMangaStats = emptyList(),
        backupAnkiStats = emptyList(),
    )
}
