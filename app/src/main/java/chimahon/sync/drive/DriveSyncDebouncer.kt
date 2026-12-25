package chimahon.sync.drive

import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.data.sync.SyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

/**
 * Lightweight debounced foreground trigger for Google Drive sync.
 *
 * Avoids WorkManager foreground-service startup latency on frequent in-app events
 * (chapter read, episode seen, category edit, app resume), coalescing bursts into
 * a single ~300ms HTTP sync after [debounceMs].
 */
class DriveSyncDebouncer(
    private val engine: DriveSyncEngine,
    private val syncPreferences: SyncPreferences,
    private val debounceMs: Long = 4_000L,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private var pendingJob: Job? = null

    fun scheduleSync(immediate: Boolean = false) {
        if (SyncManager.SyncService.fromInt(syncPreferences.syncService().get()) != SyncManager.SyncService.GOOGLE_DRIVE) {
            return
        }
        pendingJob?.cancel()
        pendingJob = scope.launch {
            if (!immediate) delay(debounceMs)
            try {
                engine.sync()
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Debounced Google Drive sync failed: ${e.message}" }
            }
        }
    }
}
