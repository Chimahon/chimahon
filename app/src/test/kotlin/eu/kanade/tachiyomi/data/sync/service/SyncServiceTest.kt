package eu.kanade.tachiyomi.data.sync.service

import android.content.Context
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupAnimeSource
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionRepos
import eu.kanade.tachiyomi.data.backup.models.BackupFeed
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupNovel
import eu.kanade.tachiyomi.data.backup.models.BackupNovelCategory
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.IntPreferenceValue
import eu.kanade.tachiyomi.data.sync.forSync
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test

class SyncServiceTest {

    @Test
    fun `merge preserves anime sync data`() {
        val service = TestSyncService()

        val localAnime = BackupAnime(
            source = 1L,
            url = "/anime/local",
            title = "Local Anime",
            author = "Studio",
            categories = listOf(0L),
            version = 1L,
            episodes = listOf(BackupEpisode(url = "/ep/1", name = "Episode 1", version = 1L)),
        )
        val remoteAnime = BackupAnime(
            source = 2L,
            url = "/anime/remote",
            title = "Remote Anime",
            author = "Studio",
            categories = listOf(1L),
            version = 1L,
            episodes = listOf(BackupEpisode(url = "/ep/2", name = "Episode 2", version = 1L)),
        )

        val merged = service.merge(
            local = SyncData(
                backup = Backup(
                    backupAnime = listOf(localAnime),
                    backupAnimeCategories = listOf(BackupCategory(name = "Watching", order = 0L)),
                    backupAnimeSources = listOf(BackupAnimeSource("Local source", 1L)),
                    backupAnimeExtensionRepo = listOf(extensionRepo("https://local.example")),
                ),
            ),
            remote = SyncData(
                backup = Backup(
                    backupAnime = listOf(remoteAnime),
                    backupAnimeCategories = listOf(BackupCategory(name = "Completed", order = 1L)),
                    backupAnimeSources = listOf(BackupAnimeSource("Remote source", 2L)),
                    backupAnimeExtensionRepo = listOf(extensionRepo("https://remote.example")),
                ),
            ),
        ).backup!!

        merged.backupAnime.map { it.title }.shouldContainExactlyInAnyOrder("Local Anime", "Remote Anime")
        merged.backupAnimeCategories.map { it.name }.shouldContainExactlyInAnyOrder("Watching", "Completed")
        merged.backupAnimeSources.map { it.sourceId }.shouldContainExactlyInAnyOrder(1L, 2L)
        merged.backupAnimeExtensionRepo.map { it.baseUrl }
            .shouldContainExactlyInAnyOrder("https://local.example", "https://remote.example")
        merged.backupAnime.flatMap { it.episodes }.map { it.name }
            .shouldContainExactlyInAnyOrder("Episode 1", "Episode 2")
    }

    @Test
    fun `merge keeps newer anime version and merged episodes`() {
        val service = TestSyncService()

        val merged = service.merge(
            local = SyncData(
                backup = Backup(
                    backupAnime = listOf(
                        BackupAnime(
                            source = 1L,
                            url = "/anime/same",
                            title = "Same Anime",
                            author = "Studio",
                            version = 2L,
                            episodes = listOf(BackupEpisode(url = "/ep/1", name = "Episode 1", version = 1L)),
                        ),
                    ),
                ),
            ),
            remote = SyncData(
                backup = Backup(
                    backupAnime = listOf(
                        BackupAnime(
                            source = 1L,
                            url = "/anime/same",
                            title = "Same Anime",
                            author = "Studio",
                            version = 1L,
                            episodes = listOf(BackupEpisode(url = "/ep/2", name = "Episode 2", version = 1L)),
                        ),
                    ),
                ),
            ),
        ).backup!!

        merged.backupAnime.single().version shouldBe 2L
        merged.backupAnime.single().episodes.map { it.name }
            .shouldContainExactlyInAnyOrder("Episode 1", "Episode 2")
    }

    @Test
    fun `chapter-only changes merge by URL without mutating the local snapshot`() {
        val old = BackupChapter("/1", "Old", read = true, bookmark = true, lastPageRead = 9, version = 1)
        val reset = BackupChapter("/1", "Renamed", version = 2)
        val book = BackupManga(1, "/a", chapters = listOf(old))
        val local = Backup(backupManga = listOf(book))
        val remote = Backup(backupManga = listOf(book.copy(chapters = listOf(reset))))
        val merged = SyncBackupMerger.merge(local, remote, SyncSettings())

        merged.backupManga.single().chapters.single() shouldBe reset
        local.backupManga.single().chapters.single() shouldBe old
        (merged == local) shouldBe false
    }

    @Test
    fun `colliding category orders and parent IDs stay scoped to the originating snapshot`() {
        fun snapshot(name: String) = Backup(
            backupCategories = listOf(BackupCategory(name, order = 1)),
            backupManga = listOf(BackupManga(1, name, categories = listOf(1L))),
            backupAnime = listOf(
                BackupAnime(2, name, id = 10),
                BackupAnime(2, "$name/season", id = 11, parentId = 10),
            ),
            backupNovelCategories = listOf(BackupNovelCategory("1", name)),
            backupNovels = listOf(BackupNovel(name, name, categoryIds = listOf("1"))),
        )
        val merged = SyncBackupMerger.merge(snapshot("A"), snapshot("B"), SyncSettings())
        for (name in listOf("A", "B")) {
            val order = merged.backupManga.single { it.url == name }.categories.single()
            merged.backupCategories.single { it.order == order }.name shouldBe name
            val parent = merged.backupAnime.single { it.url == "$name/season" }.parentId
            merged.backupAnime.single { it.id == parent }.url shouldBe name
            val category = merged.backupNovels.single { it.title == name }.categoryIds.single()
            merged.backupNovelCategories.single { it.id == category }.name shouldBe name
        }
    }

    @Test
    fun `incoming snapshot excludes disabled sections without erasing them on server`() {
        val options = SyncSettings(chapters = false, animeEntries = false, sourceSettings = false)
        val remote = Backup(
            backupPreferences = listOf(
                BackupPreference("shared", IntPreferenceValue(1)),
                BackupPreference("__PRIVATE_secret", IntPreferenceValue(2)),
                BackupPreference("__APP_STATE_local", IntPreferenceValue(3)),
                BackupPreference("connection_webdav_password", IntPreferenceValue(4)),
                BackupPreference("sync_privateSettings", IntPreferenceValue(5)),
                BackupPreference("pref_jimaku_api_key", IntPreferenceValue(6)),
            ),
            backupManga = listOf(BackupManga(1, "/a", chapters = listOf(BackupChapter("/1", "One")))),
            backupAnime = listOf(BackupAnime(2, "/b")),
            backupSources = listOf(BackupSource("Remote", 2)),
        )
        val local = Backup(
            backupPreferences = listOf(BackupPreference("other", IntPreferenceValue(4))),
            backupManga = listOf(BackupManga(1, "/a", version = 3)),
            backupSources = listOf(BackupSource("Local", 1)),
        )
        val merged = SyncBackupMerger.merge(local.forSync(options), remote, options)
        merged.backupManga.single().chapters.size shouldBe 1
        merged.backupAnime.size shouldBe 1
        merged.backupPreferences.none { it.key == "connection_webdav_password" } shouldBe true
        merged.backupSources.map { it.sourceId }.shouldContainExactlyInAnyOrder(1L, 2L)
        val incoming = merged.forSync(options)
        incoming.backupAnime.size shouldBe 0
        incoming.backupManga.single().chapters.size shouldBe 0
        incoming.backupPreferences.map { it.key }.shouldContainExactlyInAnyOrder("shared", "other")
    }

    @Test
    fun `a settings-only merge preserves shared searches feeds and novel repositories`() {
        val search = BackupSavedSearch("Latest", source = 7)
        val shared = BackupPreference("shared", IntPreferenceValue(1))
        val local = Backup(
            backupSavedSearches = listOf(search),
            backupPreferences = listOf(shared),
            backupSources = listOf(BackupSource("Shared", 7)),
        )
        val remote = local.copy(
            backupFeeds = listOf(BackupFeed(source = 7, savedSearch = search)),
            backupNovelExtensionRepo = listOf(extensionRepo("https://example.org/novels")),
            backupPreferences = listOf(shared, BackupPreference("remote", IntPreferenceValue(2))),
        )

        val merged = SyncBackupMerger.merge(local, remote, SyncSettings())

        merged.backupPreferences.map { it.key }.shouldContainExactlyInAnyOrder("shared", "remote")
        merged.backupSavedSearches.single() shouldBe search
        merged.backupFeeds.single().savedSearch shouldBe search
        merged.backupSources.single().sourceId shouldBe 7L
        merged.backupNovelExtensionRepo.single().baseUrl shouldBe "https://example.org/novels"
        (local == merged) shouldBe false
    }

    @Test
    fun `renamed episode keeps the newer reset even when the local show is newer`() {
        val old = BackupEpisode("/1", "One", seen = true, bookmark = true, lastSecondSeen = 20, version = 2)
        val reset = BackupEpisode("/1", "Renamed", version = 3)
        val show = BackupAnime(2, "/show", version = 5, episodes = listOf(old))
        val local = Backup(backupAnime = listOf(show))
        val remote = Backup(backupAnime = listOf(show.copy(version = 4, episodes = listOf(reset))))

        val merged = SyncBackupMerger.merge(local, remote, SyncSettings())

        merged.backupAnime.single().episodes.single() shouldBe reset
        local.backupAnime.single().episodes.single() shouldBe old
    }

    private fun extensionRepo(baseUrl: String) = BackupExtensionRepos(
        baseUrl = baseUrl,
        name = baseUrl,
        shortName = null,
        website = baseUrl,
        signingKeyFingerprint = "fingerprint",
    )

    private class TestSyncService : SyncService(
        context = mockk<Context>(relaxed = true),
        json = Json { ignoreUnknownKeys = true },
        syncPreferences = mockk<SyncPreferences>().also {
            every { it.uniqueDeviceID() } returns "device"
        },
    ) {
        override suspend fun doSync(syncData: SyncData): Backup? = syncData.backup

        fun merge(local: SyncData, remote: SyncData): SyncData {
            return mergeSyncData(local, remote)
        }
    }
}
