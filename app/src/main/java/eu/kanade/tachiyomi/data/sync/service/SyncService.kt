package eu.kanade.tachiyomi.data.sync.service

import android.content.Context
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.data.backup.models.Backup
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json

@Serializable
data class SyncData(
    val deviceId: String = "",
    val backup: Backup? = null,
    @Transient val scope: SyncSettings = SyncSettings(),
)

abstract class SyncService(
    val context: Context,
    val json: Json,
    val syncPreferences: SyncPreferences,
) {
    abstract suspend fun doSync(syncData: SyncData): Backup?

    protected fun mergeSyncData(localSyncData: SyncData, remoteSyncData: SyncData): SyncData {
        val local = checkNotNull(localSyncData.backup)
        val remote = checkNotNull(remoteSyncData.backup)
        return localSyncData.copy(backup = SyncBackupMerger.merge(local, remote, localSyncData.scope))
    }
}
