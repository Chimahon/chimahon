package eu.kanade.tachiyomi.data.sync

import android.content.Context
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.data.backup.BackupNotifier
import eu.kanade.tachiyomi.data.backup.create.BackupCreator
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.restore.BackupRestorer
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.restoreMutex
import eu.kanade.tachiyomi.data.backup.restore.restorers.MangaRestorer
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.data.sync.service.GoogleDriveSyncService
import eu.kanade.tachiyomi.data.sync.service.SyncData
import eu.kanade.tachiyomi.data.sync.service.SyncYomiSyncService
import eu.kanade.tachiyomi.data.sync.service.WebDavSyncService
import eu.kanade.tachiyomi.util.system.cancelNotification
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import logcat.LogPriority
import logcat.logcat
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.DatabaseHandler
import tachiyomi.data.manga.MangaMapper.mapManga
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Date

/**
 * A manager to handle synchronization tasks in the app, such as updating
 * sync preferences and performing synchronization with a remote server.
 *
 * @property context The application context.
 */
class SyncManager(
    private val context: Context,
    private val handler: DatabaseHandler = Injekt.get(),
    private val syncPreferences: SyncPreferences = Injekt.get(),
    private var json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    },
) {
    private val backupCreator: BackupCreator = BackupCreator(context, false)
    private val notifier: SyncNotifier = SyncNotifier(context)
    private val mangaRestorer: MangaRestorer = MangaRestorer()

    enum class SyncService(val value: Int) {
        NONE(0),
        SYNCYOMI(1),
        GOOGLE_DRIVE(2),
        // KMK -->
        WEB_DAV(3),
        // KMK <--
        ;

        companion object {
            fun fromInt(value: Int) = entries.firstOrNull { it.value == value } ?: NONE
        }
    }

    /**
     * Syncs data with a sync service.
     *
     * This function retrieves local data (favorites, manga, extensions, and categories)
     * from the database using the BackupManager, then synchronizes the data with a sync service.
     */
    suspend fun syncData() = restoreMutex.withLock {
        syncLocked()
    }

    private suspend fun syncLocked() {
        // Reset isSyncing in case it was left over or failed syncing during restore.
        handler.await(inTransaction = true) {
            mangasQueries.resetIsSyncing()
            chaptersQueries.resetIsSyncing()
        }

        val syncOptions = syncPreferences.getSyncSettings()
        val databaseManga = getAllMangaThatNeedsSync()

        val backupOptions = BackupOptions(
            libraryEntries = syncOptions.libraryEntries,
            categories = syncOptions.categories,
            chapters = syncOptions.chapters,
            tracking = syncOptions.tracking,
            history = syncOptions.history,
            extensionStores = syncOptions.extensionStores,
            appSettings = syncOptions.appSettings,
            sourceSettings = syncOptions.sourceSettings,
            privateSettings = syncOptions.privateSettings,

            // SY -->
            customInfo = syncOptions.customInfo,
            readEntries = syncOptions.readEntries,
            savedSearchesFeeds = syncOptions.savedSearchesFeeds,
            // SY <--
            // Chimahon -->
            novels = syncOptions.novels,
            sourceNovelLibrary = syncOptions.sourceNovelLibrary,
            // Chimahon <--
            animeEntries = syncOptions.animeEntries,
        )

        logcat(LogPriority.DEBUG) { "Begin create backup" }
        val backupManga = backupCreator.backupMangas(databaseManga, backupOptions)
        val backupAnime = backupCreator.backupAnimes(backupOptions)
        // Chimahon -->
        val backupSourceNovels = backupCreator.backupSourceNovels(backupOptions)
        // Chimahon <--
        val backup = Backup(
            backupManga = backupManga,
            backupCategories = backupCreator.backupCategories(backupOptions),
            backupSources = backupCreator.backupSources(backupManga, backupSourceNovels),
            backupAnime = backupAnime,
            backupAnimeCategories = backupCreator.backupAnimeCategories(backupOptions),
            backupAnimeSources = backupCreator.backupAnimeSources(backupAnime),
            backupPreferences = backupCreator.backupAppPreferences(backupOptions),
            backupAnimeExtensionRepo = backupCreator.backupAnimeExtensionRepos(backupOptions),
            backupSourcePreferences = backupCreator.backupSourcePreferences(backupOptions),
            backupExtensionStores = backupCreator.backupExtensionStores(backupOptions),

            // SY -->
            backupSavedSearches = backupCreator.backupSavedSearches(backupOptions),
            // SY <--

            // KMK -->
            backupFeeds = backupCreator.backupFeeds(backupOptions),
            // KMK <--
            // Chimahon -->
            backupNovels = backupCreator.backupNovels(backupOptions),
            backupNovelCategories = backupCreator.backupNovelCategories(backupOptions),
            backupSourceNovels = backupSourceNovels,
            backupNovelExtensionRepo = backupCreator.backupNovelExtensionRepos(backupOptions),
            // Chimahon <--
        )
        logcat(LogPriority.DEBUG) { "End create backup" }

        // Create the SyncData object
        val outgoing = backup.forSync(syncOptions)
        val syncData = SyncData(
            deviceId = syncPreferences.uniqueDeviceID(),
            backup = outgoing,
            scope = syncOptions,
        )

        // Handle sync based on the selected service
        val syncService = when (val syncService = SyncService.fromInt(syncPreferences.syncService().get())) {
            SyncService.SYNCYOMI -> {
                SyncYomiSyncService(
                    context,
                    json,
                    syncPreferences,
                    notifier,
                )
            }

            SyncService.GOOGLE_DRIVE -> {
                GoogleDriveSyncService(context, json, syncPreferences)
            }

            // KMK -->
            SyncService.WEB_DAV -> {
                WebDavSyncService(context, json, syncPreferences, notifier)
            }
            // KMK <--

            else -> {
                logcat(LogPriority.ERROR) { "Invalid sync service type: $syncService" }
                null
            }
        }

        val remote = checkNotNull(syncService?.doSync(syncData)) { "Sync failed before restore" }
        val incoming = remote.forSync(syncOptions)
        if (incoming != outgoing) {
            // The outgoing snapshot is immutable during the merge. Comparing complete rows
            // also catches changes to history, tracking or chapter state at equal versions.
            val local = outgoing.backupManga.associateBy { it.source to it.url }
            val (favorites, nonFavorites) = incoming.backupManga
                .filter { it != local[it.source to it.url] }
                .partition { it.favorite }
            if (nonFavorites.isNotEmpty()) updateNonFavorites(nonFavorites)
            val scope = RestoreOptions(
                libraryEntries = syncOptions.libraryEntries,
                categories = syncOptions.categories,
                appSettings = syncOptions.appSettings,
                sourceSettings = syncOptions.sourceSettings,
                extensionStores = syncOptions.extensionStores,
                savedSearchesFeeds = syncOptions.savedSearchesFeeds,
                novels = syncOptions.novels,
                sourceNovelLibrary = syncOptions.sourceNovelLibrary,
                history = syncOptions.history,
                animeEntries = syncOptions.animeEntries,
            )
            // Keep this exact snapshot in the current worker. A second run must
            // wait for the restore before it can read the local database.
            try {
                BackupRestorer(context, BackupNotifier(context), isSync = true)
                    .restoreSnapshot(incoming.copy(backupManga = favorites), scope)
            } finally {
                context.cancelNotification(Notifications.ID_RESTORE_PROGRESS)
            }
        }
        syncPreferences.lastSyncTimestamp().set(Date().time)
        notifier.showSyncSuccess("Sync completed successfully")
    }

    /**
     * Retrieves all manga from the local database.
     *
     * @return a list of all manga stored in the database
     */
    private suspend fun getAllMangaFromDB(): List<Manga> {
        return handler.awaitList { mangasQueries.getAllManga(::mapManga) }
    }

    private suspend fun getAllMangaThatNeedsSync(): List<Manga> {
        return handler.awaitList { mangasQueries.getMangasWithFavoriteTimestamp(::mapManga) }
    }

    /**
     * Updates the non-favorite manga in the local database with their favorite status from the backup.
     * @param nonFavorites the list of non-favorite BackupManga objects from the backup.
     */
    private suspend fun updateNonFavorites(nonFavorites: List<BackupManga>) {
        val localMangaList = getAllMangaFromDB()

        val localMangaMap = localMangaList.associateBy { it.source to it.url }

        nonFavorites.forEach { nonFavorite ->
            val key = nonFavorite.source to nonFavorite.url
            localMangaMap[key]?.let { localManga ->
                if (localManga.favorite != nonFavorite.favorite) {
                    val updatedManga = localManga.copy(favorite = nonFavorite.favorite)
                    mangaRestorer.updateManga(updatedManga)
                }
            }
        }
    }
}
