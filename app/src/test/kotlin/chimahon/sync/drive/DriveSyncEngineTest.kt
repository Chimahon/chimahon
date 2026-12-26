package chimahon.sync.drive

import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.sync.models.SyncSettings
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import java.io.IOException
import java.time.Instant

class DriveSyncEngineTest {

    private class MapPreferenceStore : PreferenceStore {
        private val map = mutableMapOf<String, Any?>()

        private fun <T> pref(key: String, defaultValue: T): Preference<T> = object : Preference<T> {
            private val flow = MutableStateFlow(get())
            override fun key(): String = key
            @Suppress("UNCHECKED_CAST")
            override fun get(): T = if (map.containsKey(key)) map[key] as T else defaultValue
            override fun isSet(): Boolean = map.containsKey(key)
            override fun delete() { map.remove(key); flow.value = defaultValue }
            override fun defaultValue(): T = defaultValue
            override fun set(value: T) { map[key] = value; flow.value = value }
            override fun changes(): Flow<T> = flow.asStateFlow()
            override fun stateIn(scope: CoroutineScope): StateFlow<T> = flow.asStateFlow()
        }

        override fun getString(key: String, defaultValue: String) = pref(key, defaultValue)
        override fun getLong(key: String, defaultValue: Long) = pref(key, defaultValue)
        override fun getInt(key: String, defaultValue: Int) = pref(key, defaultValue)
        override fun getFloat(key: String, defaultValue: Float) = pref(key, defaultValue)
        override fun getBoolean(key: String, defaultValue: Boolean) = pref(key, defaultValue)
        override fun getStringSet(key: String, defaultValue: Set<String>) = pref(key, defaultValue)
        override fun <T> getObjectFromString(key: String, defaultValue: T, serializer: (T) -> String, deserializer: (String) -> T) = pref(key, defaultValue)
        override fun <T> getObjectFromInt(key: String, defaultValue: T, serializer: (T) -> Int, deserializer: (Int) -> T) = pref(key, defaultValue)
        override fun getAll(): Map<String, *> = map.toMap()
    }

    private class FakeDriveTransport(
        var accountId: String? = "perm-account-1",
    ) : DriveTransport {
        val files = mutableMapOf<String, Pair<DriveFileMeta, ByteArray>>()
        val deletedIds = mutableListOf<String>()
        var failNextUpload = false
        var uploadClockMs = 1_700_000_010_000L
        var onBeforeUpload: (() -> Unit)? = null

        override suspend fun getAccountId(): String? = accountId

        override suspend fun listAppDataFiles(modifiedAfterIso: String?): List<DriveFileMeta> {
            return files.values
                .map { it.first }
                .filter { meta ->
                    modifiedAfterIso.isNullOrBlank() || meta.modifiedTime > modifiedAfterIso
                }
                .sortedBy { it.modifiedTime }
        }

        override suspend fun uploadMultipart(
            name: String,
            content: ByteArray,
            appProperties: Map<String, String>,
            mimeType: String,
        ): DriveFileMeta {
            onBeforeUpload?.invoke()
            if (failNextUpload) {
                failNextUpload = false
                throw IOException("simulated upload drop")
            }
            val id = "file_${files.size + 1}"
            val meta = DriveFileMeta(
                id = id,
                name = name,
                modifiedTime = Instant.ofEpochMilli(uploadClockMs).toString(),
                appProperties = appProperties,
            )
            uploadClockMs += 1_000L
            files[id] = meta to content
            return meta
        }

        override suspend fun downloadMedia(fileId: String): ByteArray {
            return files[fileId]?.second ?: error("missing file $fileId")
        }

        override suspend fun batchDelete(fileIds: List<String>) {
            deletedIds.addAll(fileIds)
            fileIds.forEach { files.remove(it) }
        }

        fun seedRemotePacket(packet: DriveDeltaPacket, modifiedTimeMs: Long, isSnapshot: Boolean = packet.isSnapshot) {
            val bytes = DriveSyncCodec.encode(packet)
            val kind = if (isSnapshot) DriveSyncEngine.KIND_SNAP else DriveSyncEngine.KIND_DELTA
            val id = "remote_${files.size + 1}"
            val meta = DriveFileMeta(
                id = id,
                name = "${DriveSyncEngine.V2_PREFIX}${kind}_${packet.deviceId}_${packet.seq}.pb.gz",
                modifiedTime = Instant.ofEpochMilli(modifiedTimeMs).toString(),
                appProperties = mapOf(
                    DriveSyncEngine.PROP_SCHEMA to packet.schemaVersion.toString(),
                    DriveSyncEngine.PROP_KIND to kind,
                    DriveSyncEngine.PROP_DEVICE_ID to packet.deviceId,
                    DriveSyncEngine.PROP_SEQ to packet.seq.toString(),
                ),
            )
            files[id] = meta to bytes
        }
    }

    private class FakeDriveSyncStore : DriveSyncStore {
        val appliedSeqs = mutableMapOf<String, Long>()
        val appliedPackets = mutableListOf<DriveDeltaPacket>()
        val committedKv = mutableMapOf<String, String>()
        var clearedMainSeq = 0L
        var clearedAnimeSeq = 0L
        var resetCount = 0
        var nextExportedDelta: DriveSyncLocalStore.ExportedDelta? = null
        var nextExportedSnapshot: DriveSyncLocalStore.ExportedDelta? = null

        override suspend fun getAppliedDeltaSeqs(): Map<String, Long> = appliedSeqs.toMap()

        override suspend fun clearOutboxUpToSeq(mainMaxSeq: Long, animeMaxSeq: Long) {
            clearedMainSeq = maxOf(clearedMainSeq, mainMaxSeq)
            clearedAnimeSeq = maxOf(clearedAnimeSeq, animeMaxSeq)
        }

        override suspend fun commitSyncKv(updates: Map<String, String>, nowMs: Long) {
            committedKv.putAll(updates)
        }

        override suspend fun pruneOldTombstones(cutoffMs: Long) {}

        override suspend fun exportDirtyDelta(
            deviceId: String,
            seq: Long,
            nowMs: Long,
            settings: SyncSettings,
        ): DriveSyncLocalStore.ExportedDelta {
            return nextExportedDelta?.let {
                it.copy(packet = it.packet.copy(deviceId = deviceId, seq = seq, createdAt = nowMs))
            } ?: DriveSyncLocalStore.ExportedDelta(
                packet = DriveDeltaPacket(deviceId = deviceId, seq = seq, createdAt = nowMs),
            )
        }

        override suspend fun exportFullSnapshot(
            deviceId: String,
            seq: Long,
            nowMs: Long,
            settings: SyncSettings,
        ): DriveSyncLocalStore.ExportedDelta {
            return nextExportedSnapshot?.let {
                it.copy(packet = it.packet.copy(deviceId = deviceId, seq = seq, createdAt = nowMs, isSnapshot = true))
            } ?: DriveSyncLocalStore.ExportedDelta(
                packet = DriveDeltaPacket(deviceId = deviceId, seq = seq, createdAt = nowMs, isSnapshot = true),
            )
        }

        override suspend fun applyRemotePackets(
            packets: List<DriveDeltaPacket>,
            settings: SyncSettings,
            nowMs: Long,
        ) {
            appliedPackets.addAll(packets)
            packets.forEach { p ->
                if (p.deviceId.isNotBlank() && p.seq > 0L) {
                    appliedSeqs[p.deviceId] = maxOf(appliedSeqs[p.deviceId] ?: 0L, p.seq)
                }
            }
        }

        override suspend fun resetLocalSyncState() {
            resetCount++
            appliedSeqs.clear()
            committedKv.clear()
        }
    }

    @Test
    fun `own upload modifiedTime never skips concurrent remote delta`() = runTest {
        val prefs = SyncPreferences(MapPreferenceStore())
        val transport = FakeDriveTransport()
        val store = FakeDriveSyncStore()
        val engine = DriveSyncEngine(transport, store, prefs, clock = { 1_700_000_020_000L })

        // Seed initial remote delta at T=10s so Device A has a pull cursor
        transport.seedRemotePacket(
            DriveDeltaPacket(
                deviceId = "device-B",
                seq = 1L,
                createdAt = 1_700_000_010_000L,
                mangas = listOf(DriveMangaOp(source = 1L, url = "/m/1", title = "M1", favorite = true)),
            ),
            modifiedTimeMs = 1_700_000_010_000L,
        )
        engine.sync()
        store.appliedPackets.size shouldBe 1

        // Next sync: Device A has a dirty delta. While Device A is between list() and upload(),
        // Device B uploads seq=2 at T=15s, and Device A's own upload lands at T=20s.
        store.nextExportedDelta = DriveSyncLocalStore.ExportedDelta(
            packet = DriveDeltaPacket(
                mangas = listOf(DriveMangaOp(source = 1L, url = "/m/local", title = "Local", favorite = true)),
            ),
            mainMaxOutboxSeq = 5L,
        )
        transport.uploadClockMs = 1_700_000_020_000L
        transport.onBeforeUpload = {
            transport.onBeforeUpload = null
            transport.seedRemotePacket(
                DriveDeltaPacket(
                    deviceId = "device-B",
                    seq = 2L,
                    createdAt = 1_700_000_015_000L,
                    mangas = listOf(DriveMangaOp(source = 1L, url = "/m/2", title = "M2", favorite = true)),
                ),
                modifiedTimeMs = 1_700_000_015_000L,
            )
        }

        val pushResult = engine.sync()
        pushResult.pushedDelta shouldBe true

        // Subsequent sync MUST still see Device B's seq=2 (not skipped by Device A's T=20s upload)
        store.nextExportedDelta = null
        val pullResult = engine.sync()
        pullResult.pulledFiles shouldBe 1
        store.appliedSeqs["device-B"] shouldBe 2L
    }

    @Test
    fun `upload failure does not commit KV baselines or clear outbox`() = runTest {
        val prefs = SyncPreferences(MapPreferenceStore())
        prefs.driveV2LastPullTime().set(Instant.ofEpochMilli(1_700_000_000_000L).toString())
        val transport = FakeDriveTransport().apply { failNextUpload = true }
        val store = FakeDriveSyncStore().apply {
            nextExportedDelta = DriveSyncLocalStore.ExportedDelta(
                packet = DriveDeltaPacket(
                    mangas = listOf(DriveMangaOp(source = 1L, url = "/m/1", title = "M1", favorite = true)),
                ),
                mainMaxOutboxSeq = 7L,
                animeMaxOutboxSeq = 3L,
                pendingKvUpdates = mapOf("app_prefs" to "{\"k\":\"v\"}"),
            )
        }
        val engine = DriveSyncEngine(transport, store, prefs, clock = { 1_700_000_020_000L })

        assertThrows<IOException> { engine.sync() }
        store.committedKv.isEmpty() shouldBe true
        store.clearedMainSeq shouldBe 0L
        store.clearedAnimeSeq shouldBe 0L

        // Retry succeeds and commits both KV and exact outbox seq
        engine.sync().pushedDelta shouldBe true
        store.committedKv["app_prefs"] shouldBe "{\"k\":\"v\"}"
        store.clearedMainSeq shouldBe 7L
        store.clearedAnimeSeq shouldBe 3L
    }

    @Test
    fun `refresh token rotation keeps state while real account switch resets and rotates deviceId`() = runTest {
        val prefs = SyncPreferences(MapPreferenceStore())
        prefs.googleDriveRefreshToken().set("refresh-token-1")
        val initialDeviceId = prefs.uniqueDeviceID()
        val transport = FakeDriveTransport(accountId = "perm-user-A")
        val store = FakeDriveSyncStore()
        val engine = DriveSyncEngine(transport, store, prefs)

        engine.sync()
        store.resetCount shouldBe 0

        // Simulate OAuth refresh-token rotation on the SAME Google account
        prefs.googleDriveRefreshToken().set("refresh-token-2-rotated")
        engine.sync()
        store.resetCount shouldBe 0
        prefs.uniqueDeviceID() shouldBe initialDeviceId

        // Simulate switching to a DIFFERENT Google account (different permissionId)
        transport.accountId = "perm-user-B"
        engine.sync()
        store.resetCount shouldBe 1
        prefs.uniqueDeviceID() shouldNotBe initialDeviceId
    }

    @Test
    fun `compaction is skipped when any sync domain is disabled`() = runTest {
        val prefs = SyncPreferences(MapPreferenceStore())
        prefs.driveV2LastPullTime().set(Instant.ofEpochMilli(1_700_000_000_000L).toString())
        prefs.setSyncSettings(SyncSettings(animeEntries = false))
        val transport = FakeDriveTransport()
        val store = FakeDriveSyncStore()

        // Seed 3 deltas so threshold=2 is exceeded
        repeat(3) { i ->
            transport.seedRemotePacket(
                DriveDeltaPacket(
                    deviceId = "device-B",
                    seq = i + 1L,
                    createdAt = 1_700_000_001_000L + i * 1000L,
                    mangas = listOf(DriveMangaOp(source = 1L, url = "/m/$i", title = "M$i", favorite = true)),
                ),
                modifiedTimeMs = 1_700_000_001_000L + i * 1000L,
            )
        }

        val engine = DriveSyncEngine(
            transport = transport,
            localStore = store,
            syncPreferences = prefs,
            compactionThreshold = 2,
            compactionCheckInterval = 1L,
        )
        val result = engine.sync()
        result.compactedFiles shouldBe 0
        transport.deletedIds.isEmpty() shouldBe true
    }

    @Test
    fun `parseBatchDeleteFailures detects per-part 429 and 500 inside 200 OK batch response`() {
        val client = DriveRestClient(
            context = mockk(relaxed = true),
            okHttpClient = mockk(relaxed = true),
            syncPreferences = SyncPreferences(MapPreferenceStore()),
        )
        val batchResponse = """
            --batch_resp
            Content-Type: application/http
            Content-ID: <response-delete-0>

            HTTP/1.1 204 No Content

            --batch_resp
            Content-Type: application/http
            Content-ID: <response-delete-1>

            HTTP/1.1 429 Too Many Requests

            --batch_resp
            Content-Type: application/http
            Content-ID: <response-delete-2>

            HTTP/1.1 500 Internal Server Error

            --batch_resp--
        """.trimIndent()

        val failures = client.parseBatchDeleteFailures(batchResponse, listOf("id0", "id1", "id2"))
        failures shouldContainExactly listOf("id1" to 429, "id2" to 500)
    }

    @Test
    fun `bootstrap uses server modifiedTime so clock-skewed device never misses joining device`() = runTest {
        val transport = FakeDriveTransport().apply {
            uploadClockMs = 1_700_000_010_000L // server time = T=10s
        }

        // Device A has local clock 30 seconds AHEAD of Drive server time (T=40s)
        val prefsA = SyncPreferences(MapPreferenceStore())
        val storeA = FakeDriveSyncStore().apply {
            nextExportedSnapshot = DriveSyncLocalStore.ExportedDelta(
                packet = DriveDeltaPacket(
                    mangas = listOf(DriveMangaOp(source = 1L, url = "/a", title = "FromA", favorite = true)),
                ),
                mainMaxOutboxSeq = 1L,
            )
        }
        val engineA = DriveSyncEngine(transport, storeA, prefsA, clock = { 1_700_000_040_000L })
        engineA.sync().pushedSnapshot shouldBe true

        // Device B joins at server time T=11s with its own offline data
        val prefsB = SyncPreferences(MapPreferenceStore())
        val storeB = FakeDriveSyncStore().apply {
            nextExportedSnapshot = DriveSyncLocalStore.ExportedDelta(
                packet = DriveDeltaPacket(
                    mangas = listOf(DriveMangaOp(source = 2L, url = "/b", title = "FromB", favorite = true)),
                ),
            )
        }
        val engineB = DriveSyncEngine(transport, storeB, prefsB, clock = { 1_700_000_011_000L })
        // Simulate B having local data before pull by seeding B's delta after pulling A
        val resB = engineB.sync()
        resB.pulledFiles shouldBe 1
        storeB.appliedPackets.first().mangas.first().url shouldBe "/a"

        // B pushes a delta at server T=11s
        storeB.nextExportedDelta = DriveSyncLocalStore.ExportedDelta(
            packet = DriveDeltaPacket(
                mangas = listOf(DriveMangaOp(source = 2L, url = "/b", title = "FromB", favorite = true)),
            ),
            mainMaxOutboxSeq = 2L,
        )
        engineB.sync().pushedDelta shouldBe true

        // Device A syncs again: because A's cursor was seeded from Drive server T=10s (minus 5s = T=5s)
        // instead of A's skewed local clock T=40s, A MUST pull B's T=11s delta!
        storeA.nextExportedDelta = null
        val resA2 = engineA.sync()
        resA2.pulledFiles shouldBe 1
        storeA.appliedPackets.single().mangas.single().url shouldBe "/b"
    }

    @Test
    fun `compaction deletes applied deltas and preserves unapplied remote deltas`() = runTest {
        val prefs = SyncPreferences(MapPreferenceStore())
        prefs.driveV2LastPullTime().set(Instant.ofEpochMilli(1_700_000_000_000L).toString())
        val transport = FakeDriveTransport()
        val store = FakeDriveSyncStore().apply {
            nextExportedSnapshot = DriveSyncLocalStore.ExportedDelta(
                packet = DriveDeltaPacket(
                    mangas = listOf(DriveMangaOp(source = 1L, url = "/snap", title = "Snap", favorite = true)),
                ),
            )
        }

        // Seed 3 deltas from Device B so threshold=2 triggers compaction
        repeat(3) { i ->
            transport.seedRemotePacket(
                DriveDeltaPacket(
                    deviceId = "device-B",
                    seq = i + 1L,
                    createdAt = 1_700_000_001_000L + i * 1000L,
                    mangas = listOf(DriveMangaOp(source = 1L, url = "/m/$i", title = "M$i", favorite = true)),
                ),
                modifiedTimeMs = 1_700_000_001_000L + i * 1000L,
            )
        }
        // Seed an unapplied delta from Device C that arrives AFTER initial list (simulated before compact)
        transport.onBeforeUpload = {
            transport.onBeforeUpload = null
            transport.seedRemotePacket(
                DriveDeltaPacket(
                    deviceId = "device-C",
                    seq = 99L,
                    createdAt = 1_700_000_009_000L,
                    mangas = listOf(DriveMangaOp(source = 3L, url = "/c", title = "C", favorite = true)),
                ),
                modifiedTimeMs = 1_700_000_009_000L,
            )
        }

        val engine = DriveSyncEngine(
            transport = transport,
            localStore = store,
            syncPreferences = prefs,
            compactionThreshold = 2,
            compactionCheckInterval = 1L,
        )
        val result = engine.sync()
        result.compactedFiles shouldBe 3
        // Device C's unapplied delta MUST remain on Drive
        transport.files.values.any { it.first.appProperties[DriveSyncEngine.PROP_DEVICE_ID] == "device-C" } shouldBe true
        // Fresh snapshot MUST remain on Drive
        transport.files.values.any { it.first.appProperties[DriveSyncEngine.PROP_KIND] == DriveSyncEngine.KIND_SNAP } shouldBe true
    }

    @Test
    fun `legacy backup is imported once on empty Drive and left untouched`() = runTest {
        val prefs = SyncPreferences(MapPreferenceStore())
        val transport = FakeDriveTransport()
        val legacyPayload = "legacy-proto-bytes".toByteArray()
        transport.files["legacy_1"] = DriveFileMeta(
            id = "legacy_1",
            name = "chimahon_sync.proto.gz",
            modifiedTime = Instant.ofEpochMilli(1_700_000_000_000L).toString(),
        ) to legacyPayload

        var importedCount = 0
        val store = FakeDriveSyncStore().apply {
            nextExportedSnapshot = DriveSyncLocalStore.ExportedDelta(
                packet = DriveDeltaPacket(
                    mangas = listOf(DriveMangaOp(source = 1L, url = "/migrated", title = "Migrated", favorite = true)),
                ),
            )
        }
        val engine = DriveSyncEngine(
            transport = transport,
            localStore = store,
            syncPreferences = prefs,
            legacyBackupImporter = { bytes, _ ->
                bytes.decodeToString() shouldBe "legacy-proto-bytes"
                importedCount++
            },
        )

        val first = engine.sync()
        first.importedLegacyBackup shouldBe true
        first.pushedSnapshot shouldBe true
        importedCount shouldBe 1
        // Legacy file left untouched on Drive
        transport.files.containsKey("legacy_1") shouldBe true

        // Second sync does NOT re-import legacy backup
        val second = engine.sync()
        second.importedLegacyBackup shouldBe false
        importedCount shouldBe 1
    }

    @Test
    fun `anime and novel category set preferences remap through their own domain maps`() {
        val sourceMaps = DriveSyncPreferencesAndProfiles.CategorySyncMaps(
            mangaIdToSync = mapOf(10L to "manga-uuid-10"),
            animeIdToSync = mapOf(10L to "anime-uuid-10"),
            novelIdToSync = mapOf(10L to "novel-uuid-10"),
        )
        val rawPrefs = mapOf(
            "remove_exclude_anime_categories" to setOf("10"),
            "animelib_update_categories" to setOf("10", "0"),
            "novel_update_categories" to setOf("10"),
        )
        val snapped = DriveSyncPreferencesAndProfiles.snapshotPrefsMap(
            allPrefs = rawPrefs,
            predicate = { true },
            categoryMaps = sourceMaps,
        )
        val (ops, _) = DriveSyncPreferencesAndProfiles.exportPreferencesDelta(
            currentMap = snapped,
            baselineRaw = null,
            nowMs = 1_000L,
            fullSnapshot = true,
        )

        val targetStore = MapPreferenceStore()
        targetStore.getStringSet("remove_exclude_anime_categories", emptySet()).set(emptySet())
        targetStore.getStringSet("animelib_update_categories", emptySet()).set(emptySet())
        targetStore.getStringSet("novel_update_categories", emptySet()).set(emptySet())

        val targetMaps = DriveSyncPreferencesAndProfiles.CategorySyncMaps(
            mangaSyncToId = mapOf("manga-uuid-10" to 99L),
            animeSyncToId = mapOf("anime-uuid-10" to 22L),
            novelSyncToId = mapOf("novel-uuid-10" to 33L),
        )
        DriveSyncPreferencesAndProfiles.applyPreferences(
            preferenceStore = targetStore,
            ops = ops,
            baselineRaw = null,
            allowKey = { true },
            categoryMaps = targetMaps,
        )

        targetStore.getStringSet("remove_exclude_anime_categories", emptySet()).get() shouldBe setOf("22")
        targetStore.getStringSet("animelib_update_categories", emptySet()).get() shouldBe setOf("22", "0")
        targetStore.getStringSet("novel_update_categories", emptySet()).get() shouldBe setOf("33")
    }
}
