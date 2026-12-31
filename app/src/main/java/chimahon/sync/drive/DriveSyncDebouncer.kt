package chimahon.sync.drive

import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.data.sync.SyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.DatabaseHandler
import tachiyomi.data.handlers.anime.AnimeDatabaseHandler

/**
 * Lightweight debounced foreground trigger for Google Drive sync.
 *
 * Avoids WorkManager foreground-service startup latency on frequent in-app events
 * (page turns, chapter read, episode seen, library/metadata edits, app resume),
 * coalescing bursts into a single ~300ms HTTP sync after [debounceMs].
 */
class DriveSyncDebouncer(
    private val engine: DriveSyncEngine,
    private val syncPreferences: SyncPreferences,
    private val debounceMs: Long = 4_000L,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val lock = Any()
    private var pendingTimerJob: Job? = null
    private var inFlightCount = 0
    private var observerStarted = false

    fun scheduleSync(immediate: Boolean = false, delayMs: Long = debounceMs) {
        if (SyncManager.SyncService.fromInt(syncPreferences.syncService().get()) != SyncManager.SyncService.GOOGLE_DRIVE) {
            return
        }
        synchronized(lock) {
            // Only cancel a waiting timer; never cancel an in-flight engine.sync() upload.
            pendingTimerJob?.cancel()
            pendingTimerJob = scope.launch {
                if (!immediate && delayMs > 0L) delay(delayMs)
                val selfJob = kotlin.coroutines.coroutineContext[Job]
                synchronized(lock) {
                    if (pendingTimerJob === selfJob) pendingTimerJob = null
                    inFlightCount++
                }
                withContext(NonCancellable) {
                    try {
                        engine.sync()
                    } catch (e: Exception) {
                        logcat(LogPriority.ERROR, e) { "Debounced Google Drive sync failed: ${e.message}" }
                    } finally {
                        synchronized(lock) { inFlightCount = (inFlightCount - 1).coerceAtLeast(0) }
                    }
                }
            }
        }
    }

    /**
     * Immediately hands off any pending or in-flight debounced sync to WorkManager when the
     * app moves to background so Android guarantees completion even if the process is frozen.
     */
    fun flushPendingToBackground(context: android.content.Context) {
        val shouldHandOff = synchronized(lock) {
            val active = pendingTimerJob?.isActive == true
            if (active) {
                pendingTimerJob?.cancel()
                pendingTimerJob = null
            }
            active || inFlightCount > 0
        }
        if (shouldHandOff) {
            eu.kanade.tachiyomi.data.sync.SyncDataJob.startNow(context, manual = false)
        }
    }

    /**
     * Observes SQLite sync outboxes so adding/removing media or updating metadata/categories
     * across Manga, Anime, and Novels triggers a debounced sync automatically when
     * `syncOnLibraryChange` is enabled.
     */
    fun startLibraryChangeObserver(
        mainHandler: DatabaseHandler,
        animeHandler: AnimeDatabaseHandler,
    ) {
        if (observerStarted) return
        observerStarted = true

        mainHandler.subscribeToList { drive_syncQueries.getAllOutboxEntries() }
            .distinctUntilChanged()
            .drop(1)
            .onEach { entries ->
                if (entries.any { it.entity_type in MAIN_LIBRARY_ENTITY_TYPES } &&
                    syncPreferences.getSyncTriggerOptions().syncOnLibraryChange
                ) {
                    scheduleSync(delayMs = LIBRARY_CHANGE_DEBOUNCE_MS)
                }
            }
            .launchIn(scope)

        animeHandler.subscribeToList { anime_drive_syncQueries.getAllAnimeOutboxEntries() }
            .distinctUntilChanged()
            .drop(1)
            .onEach { entries ->
                if (entries.any { it.entity_type in ANIME_LIBRARY_ENTITY_TYPES } &&
                    syncPreferences.getSyncTriggerOptions().syncOnLibraryChange
                ) {
                    scheduleSync(delayMs = LIBRARY_CHANGE_DEBOUNCE_MS)
                }
            }
            .launchIn(scope)
    }

    companion object {
        const val PAGE_TURN_DEBOUNCE_MS = 10_000L
        const val LIBRARY_CHANGE_DEBOUNCE_MS = 4_000L

        private val MAIN_LIBRARY_ENTITY_TYPES = setOf(
            "manga",
            "manga_category",
            "manga_categories_link",
            "manga_category_order",
            "novel",
            "novel_category",
            "novel_categories_link",
            "novel_category_order",
            "novel_highlight",
            "manga_track",
            "merged_manga",
            "manga_excluded_scanlators",
            "flat_metadata",
        )

        private val ANIME_LIBRARY_ENTITY_TYPES = setOf(
            "anime",
            "anime_category",
            "anime_categories_link",
            "anime_category_order",
            "anime_track",
            "merged_anime",
            "anime_excluded_scanlators",
        )
    }
}
