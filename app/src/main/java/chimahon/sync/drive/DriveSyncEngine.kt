package chimahon.sync.drive

import eu.kanade.domain.sync.SyncPreferences
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.security.MessageDigest

/**
 * Standalone, no-`.bk` Google Drive v3 delta sync engine.
 *
 * Sync cycle:
 * 1. Pull: list `appDataFolder` files modified since `lastPullTime`, filter out own
 *    `deviceId` and already-applied `(deviceId, seq)` via `appProperties`, download
 *    new files in parallel over HTTP/2, and apply in topological order inside loop-safe
 *    SQLite transactions (`is_applying_remote = 1`).
 * 2. Bootstrap / Push: if no `v2_` files exist yet on Drive, push an initial snapshot;
 *    otherwise push only locally dirty rows from `drive_sync_outbox` as a ~1-5 KB delta.
 * 3. Compact: once delta count exceeds [COMPACTION_THRESHOLD], upload a fresh snapshot,
 *    batch-delete superseded deltas in 1 HTTP request, and prune >90-day tombstones.
 */
class DriveSyncEngine(
    private val transport: DriveTransport,
    private val localStore: DriveSyncStore,
    private val syncPreferences: SyncPreferences,
    private val protoBuf: ProtoBuf = ProtoBuf,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val compactionThreshold: Int = COMPACTION_THRESHOLD,
    private val compactionCheckInterval: Long = 10L,
    private val legacyBackupImporter: (suspend (ByteArray, eu.kanade.domain.sync.models.SyncSettings) -> Unit)? = null,
) {
    private val syncMutex = Mutex()

    data class SyncResult(
        val pulledFiles: Int = 0,
        val pushedDelta: Boolean = false,
        val pushedSnapshot: Boolean = false,
        val compactedFiles: Int = 0,
        val importedLegacyBackup: Boolean = false,
    )

    suspend fun resetLocalSyncState() = syncMutex.withLock {
        resetLocalSyncStateUnlocked()
    }

    suspend fun signOutGoogleDrive() = syncMutex.withLock {
        syncPreferences.googleDriveAccessToken().set("")
        syncPreferences.googleDriveRefreshToken().set("")
        resetLocalSyncStateUnlocked()
    }

    suspend fun purgeRemoteAndResetLocal(): Int = syncMutex.withLock {
        val remoteFiles = transport.listAppDataFiles(modifiedAfterIso = null)
            .filter { it.name.startsWith(V2_PREFIX) }
        if (remoteFiles.isNotEmpty()) {
            transport.batchDelete(remoteFiles.map { it.id })
        }
        resetLocalSyncStateUnlocked()
        remoteFiles.size
    }

    private suspend fun resetLocalSyncStateUnlocked() {
        localStore.resetLocalSyncState()
        syncPreferences.driveV2LastPullTime().set("")
        syncPreferences.driveV2NextSeq().set(0L)
        syncPreferences.googleDriveAccessTokenExpiresAt().set(0L)
        syncPreferences.driveV2AccountFingerprint().set("")
    }

    private fun accountFingerprint(): String {
        val refreshToken = syncPreferences.googleDriveRefreshToken().get()
        if (refreshToken.isBlank()) return ""
        val digest = MessageDigest.getInstance("SHA-256").digest(refreshToken.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    suspend fun sync(): SyncResult = syncMutex.withLock {
        val currentFingerprint = accountFingerprint()
        val storedFingerprint = syncPreferences.driveV2AccountFingerprint().get()
        if (storedFingerprint.isNotBlank() && storedFingerprint != currentFingerprint) {
            logcat(LogPriority.INFO) { "Google Drive account changed; resetting local sync state" }
            resetLocalSyncStateUnlocked()
        }
        if (currentFingerprint.isNotBlank() && syncPreferences.driveV2AccountFingerprint().get() != currentFingerprint) {
            syncPreferences.driveV2AccountFingerprint().set(currentFingerprint)
        }

        val nowMs = clock()
        val deviceId = syncPreferences.uniqueDeviceID()
        val settings = syncPreferences.getSyncSettings()
        val lastPullIso = syncPreferences.driveV2LastPullTime().get().ifBlank { null }

        // 1. List changed files in appDataFolder (1 tiny metadata call)
        val allListedFiles = transport.listAppDataFiles(modifiedAfterIso = lastPullIso)
        val remoteFiles = allListedFiles.filter { it.name.startsWith(V2_PREFIX) }

        val appliedSeqs = localStore.getAppliedDeltaSeqs()

        // Filter via appProperties alone — zero downloads when nothing new exists
        val filesToDownload = remoteFiles.filter { file ->
            val fileDeviceId = file.appProperties[PROP_DEVICE_ID].orEmpty()
            val fileSeq = file.appProperties[PROP_SEQ]?.toLongOrNull() ?: 0L
            val isOwnFile = fileDeviceId == deviceId
            val alreadyApplied = fileDeviceId.isNotBlank() && fileSeq > 0L && (appliedSeqs[fileDeviceId] ?: 0L) >= fileSeq
            !isOwnFile && !alreadyApplied
        }

        // 2. Parallel HTTP/2 downloads of only new remote deltas/snapshots
        val packets = if (filesToDownload.isNotEmpty()) {
            coroutineScope {
                filesToDownload.map { file ->
                    async {
                        val bytes = transport.downloadMedia(file.id)
                        DriveSyncCodec.decode(bytes, protoBuf)
                    }
                }.awaitAll()
            }.sortedWith(
                compareByDescending<DriveDeltaPacket> { it.isSnapshot }
                    .thenBy { it.createdAt }
                    .thenBy { it.seq },
            )
        } else {
            emptyList()
        }

        // Track whether this device already had local library data before its first-ever sync
        // (e.g. a second device upgrading from legacy sync with offline edits).
        val hadLocalDataBeforePull = if (lastPullIso == null) localStore.hasLocalData() else false

        // 3. Apply remote packets directly to SQLite (loop-safe)
        if (packets.isNotEmpty()) {
            localStore.applyRemotePackets(packets, settings, nowMs)
        }

        // Advance pull cursor using the newest remote modifiedTime observed
        var newestModifiedIso = remoteFiles.maxOfOrNull { it.modifiedTime } ?: lastPullIso

        // 4. First-time bootstrap check (when no delta files exist remotely, or a joining device
        // had pre-upgrade local data that wasn't recorded in the outbox yet).
        val nextSeq = syncPreferences.driveV2NextSeq().get() + 1L
        var pushedDelta = false
        var pushedSnapshot = false
        var importedLegacyBackup = false

        if (lastPullIso == null && (remoteFiles.isEmpty() || hadLocalDataBeforePull)) {
            if (remoteFiles.isEmpty()) {
                // One-time read-only migration from legacy *_sync.proto.gz when no delta files exist yet.
                // Leaves the legacy file untouched on Drive as a safe rollback backup.
                val legacyFile = allListedFiles
                    .filter { it.name.endsWith(LEGACY_SYNC_SUFFIX, ignoreCase = true) }
                    .maxByOrNull { it.modifiedTime }
                if (legacyFile != null && legacyBackupImporter != null) {
                    logcat(LogPriority.INFO) {
                        "Found legacy Google Drive sync file ${legacyFile.name}; importing once before bootstrapping"
                    }
                    val legacyBytes = transport.downloadMedia(legacyFile.id)
                    legacyBackupImporter.invoke(legacyBytes, settings)
                    importedLegacyBackup = true
                }
            }

            val snapshotNowMs = maxOf(nowMs, clock())
            val snapshot = localStore.exportFullSnapshot(deviceId, nextSeq, snapshotNowMs, settings)
            if (!snapshot.isEmpty()) {
                val uploaded = uploadPacket(snapshot, isSnapshot = true)
                syncPreferences.driveV2NextSeq().set(nextSeq)
                localStore.clearOutboxUpTo(snapshotNowMs, snapshotNowMs)
                newestModifiedIso = maxIso(newestModifiedIso, uploaded.modifiedTime)
                pushedSnapshot = true
            }
        } else {
            // Normal incremental push from outbox
            val exported = localStore.exportDirtyDelta(deviceId, nextSeq, nowMs, settings)
            if (!exported.packet.isEmpty()) {
                val uploaded = uploadPacket(exported.packet, isSnapshot = false)
                syncPreferences.driveV2NextSeq().set(nextSeq)
                localStore.clearOutboxUpTo(exported.mainMaxOutboxTs, exported.animeMaxOutboxTs)
                newestModifiedIso = maxIso(newestModifiedIso, uploaded.modifiedTime)
                pushedDelta = true
            }
        }

        // 5. Periodic compaction when delta files accumulate
        var compactedCount = 0
        val shouldCheckCompact = (pushedDelta || packets.isNotEmpty()) && (
            compactionCheckInterval <= 1L ||
                nextSeq % compactionCheckInterval == 0L ||
                remoteFiles.size >= compactionThreshold
            )
        if (shouldCheckCompact) {
            val compactOutcome = maybeCompact(deviceId, settings, nowMs)
            compactedCount = compactOutcome.first
            newestModifiedIso = maxIso(newestModifiedIso, compactOutcome.second)
        }

        if (!newestModifiedIso.isNullOrBlank()) {
            syncPreferences.driveV2LastPullTime().set(newestModifiedIso)
        }
        syncPreferences.lastSyncTimestamp().set(nowMs)

        logcat(LogPriority.DEBUG) {
            "DriveSyncEngine completed: pulled=${packets.size}, pushedDelta=$pushedDelta, " +
                "pushedSnapshot=$pushedSnapshot, compacted=$compactedCount, importedLegacy=$importedLegacyBackup"
        }

        SyncResult(
            pulledFiles = packets.size,
            pushedDelta = pushedDelta,
            pushedSnapshot = pushedSnapshot,
            compactedFiles = compactedCount,
            importedLegacyBackup = importedLegacyBackup,
        )
    }

    private suspend fun maybeCompact(
        deviceId: String,
        settings: eu.kanade.domain.sync.models.SyncSettings,
        nowMs: Long,
    ): Pair<Int, String?> {
        val allV2Files = transport.listAppDataFiles(modifiedAfterIso = null)
            .filter { it.name.startsWith(V2_PREFIX) }
        val deltaFiles = allV2Files.filter { it.appProperties[PROP_KIND] == KIND_DELTA }
        if (deltaFiles.size < compactionThreshold) return 0 to null

        // Prune tombstones older than 90 days before snapshotting
        localStore.pruneOldTombstones(nowMs - TOMBSTONE_TTL_MS)

        val compactSeq = syncPreferences.driveV2NextSeq().get() + 1L
        val snapshot = localStore.exportFullSnapshot(deviceId, compactSeq, nowMs, settings)
        val uploadedSnap = uploadPacket(snapshot, isSnapshot = true)
        syncPreferences.driveV2NextSeq().set(compactSeq)

        // Only delete files that are our own or already applied locally — never drop an unapplied remote delta
        val appliedSeqs = localStore.getAppliedDeltaSeqs()
        val toDelete = allV2Files
            .filter { file ->
                if (file.id == uploadedSnap.id) return@filter false
                val fileDeviceId = file.appProperties[PROP_DEVICE_ID].orEmpty()
                val fileSeq = file.appProperties[PROP_SEQ]?.toLongOrNull() ?: 0L
                val isOwn = fileDeviceId == deviceId
                val isApplied = fileDeviceId.isNotBlank() && fileSeq > 0L && (appliedSeqs[fileDeviceId] ?: 0L) >= fileSeq
                isOwn || isApplied
            }
            .map { it.id }
        if (toDelete.isNotEmpty()) {
            transport.batchDelete(toDelete)
        }
        return toDelete.size to uploadedSnap.modifiedTime
    }

    private suspend fun uploadPacket(packet: DriveDeltaPacket, isSnapshot: Boolean): DriveFileMeta {
        val bytes = DriveSyncCodec.encode(packet, protoBuf)
        val kind = if (isSnapshot) KIND_SNAP else KIND_DELTA
        val fileName = "${V2_PREFIX}${kind}_${packet.deviceId}_${packet.seq}.pb.gz"
        val props = mapOf(
            PROP_SCHEMA to packet.schemaVersion.toString(),
            PROP_KIND to kind,
            PROP_DEVICE_ID to packet.deviceId,
            PROP_SEQ to packet.seq.toString(),
            PROP_MAX_TS to packet.createdAt.toString(),
        )
        return transport.uploadMultipart(name = fileName, content = bytes, appProperties = props)
    }

    private fun maxIso(a: String?, b: String?): String? {
        if (a.isNullOrBlank()) return b
        if (b.isNullOrBlank()) return a
        return if (a >= b) a else b
    }

    companion object {
        const val V2_PREFIX = "v2_"
        const val LEGACY_SYNC_SUFFIX = "_sync.proto.gz"
        const val PROP_SCHEMA = "sv"
        const val PROP_KIND = "kind"
        const val PROP_DEVICE_ID = "did"
        const val PROP_SEQ = "seq"
        const val PROP_MAX_TS = "ts"
        const val KIND_DELTA = "delta"
        const val KIND_SNAP = "snap"

        const val COMPACTION_THRESHOLD = 40
        private const val TOMBSTONE_TTL_MS = 90L * 24L * 60L * 60L * 1000L
    }
}
