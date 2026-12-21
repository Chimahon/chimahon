package eu.kanade.tachiyomi.data.sync.service

import android.content.Context
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupAnimeSource
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionRepos
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupNovel
import eu.kanade.tachiyomi.data.backup.models.BackupNovelCategory
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.IntPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.sync.forSyncDevice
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
    fun `two e-reader uploads leave phone settings available without applying them to the reader`() {
        fun pref(key: String, value: String) = BackupPreference(key, StringPreferenceValue(value))
        val shared = listOf(
            pref("pref_theme_mode_key", "DARK"),
            pref("pref_active_profile_id", "phone"),
            pref("pref_dict_profile_source_42", "phone"),
            pref("pref_anki_profiles", """[{"id":"phone","enabledDictionaries":["Japanese"]}]"""),
        )
        val phone = Backup(
            backupPreferences = shared + listOf(
                pref("pref_dict_profile_manga_7", "phone"),
                pref("pref_dict_profile_anime_7", "phone"),
                pref("pref_dict_profile_novel_7", "phone"),
                pref("pref_dict_profile_source_10", "missing"),
                pref("sync_appSettings", "true"),
            ),
        )
        val book = BackupNovel("book", "Shared novel")
        val settings = SyncSettings(appSettings = false)
        val reader = Backup(
            backupPreferences = listOf(pref("pref_theme_mode_key", "LIGHT")),
            backupNovels = listOf(book),
        ).forSyncDevice(settings)
        val service = TestSyncService()
        var cloud = SyncData(backup = phone)
        repeat(2) {
            cloud = service.merge(SyncData(backup = reader), cloud)
            val incoming = cloud.backup!!.forSyncDevice(settings)
            incoming.backupPreferences shouldBe emptyList()
            incoming.backupNovels.single().title shouldBe book.title
        }
        val returned = cloud.backup!!.forSyncDevice(
            SyncSettings(),
            localProfiles = """[{"id":"phone","enabledDictionaries":["Japanese"]}]""",
        )
        returned.backupPreferences shouldBe shared
    }

    @Test
    fun `merge retains conflicting preferences once and preserves remote-only values on a partial upload`() {
        val theme = BackupPreference("pref_theme_mode_key", StringPreferenceValue("LIGHT"))
        val remoteTheme = theme.copy(value = StringPreferenceValue("DARK"))
        val other = theme.copy(key = "other")
        val local = Backup(
            backupPreferences = listOf(theme),
            backupSourcePreferences = listOf(BackupSourcePreferences("reader", listOf(theme))),
        )
        val remote = Backup(
            backupPreferences = listOf(remoteTheme, other, other.copy(key = "sync_appSettings")),
            backupSourcePreferences = listOf(BackupSourcePreferences("reader", listOf(remoteTheme, other))),
        )
        val service = TestSyncService()
        val result = service.merge(SyncData(backup = local), SyncData(backup = remote)).backup!!
        result.backupPreferences shouldBe listOf(theme, other)
        result.backupSourcePreferences.single().prefs shouldBe listOf(theme, other)
        val partial = service.merge(SyncData(backup = Backup()), SyncData(backup = remote)).backup!!
        partial.backupPreferences shouldBe listOf(remoteTheme, other)
    }

    @Test
    fun `repeated cross-language sync keeps Default implicit and remaps colliding category ids`() {
        fun book(name: String, vararg ids: String) = BackupNovel(name, name, categoryIds = ids.toList())
        val local = Backup(
            backupNovelCategories = listOf(BackupNovelCategory("0", "Default"), BackupNovelCategory("1", "Local")),
            backupNovels = listOf(book("First", "1"), book("Uncategorized", "0")),
        )
        val remote = Backup(
            backupPreferences = listOf(BackupPreference("novel_default_category", IntPreferenceValue(1))),
            backupNovelCategories = listOf(
                BackupNovelCategory("default", "По умолчанию", -1),
                BackupNovelCategory("1", "Remote"),
                BackupNovelCategory("4", " local "),
                BackupNovelCategory("5", "Default", 2),
            ),
            backupNovels = listOf(book("Second", "default", "1"), book("Third", "4"), book("Uncategorized", "default")),
        )
        val service = TestSyncService()
        val merged = service.merge(SyncData(backup = local), SyncData(backup = remote))
        val repeated = service.merge(SyncData(backup = local), merged).backup!!
        val names = repeated.backupNovelCategories.associate { it.id to it.name }
        names.values.toList() shouldBe listOf("Local", "Remote", "Default")
        val defaultId = (repeated.backupPreferences.single().value as IntPreferenceValue).value
        names[defaultId.toString()] shouldBe "Remote"
        repeated.backupNovels.associate { it.title to it.categoryIds.map(names::getValue) } shouldBe mapOf(
            "First" to listOf("Local"), "Uncategorized" to emptyList(), "Second" to listOf("Remote"),
            "Third" to listOf("Local"),
        )
    }

    @Test
    fun `manga order collisions and disabled category sync preserve the remote assignment`() {
        val service = TestSyncService()
        fun manga(name: String, version: Long) =
            BackupManga(1, name, name, categories = listOf(0L), version = version)
        val local = Backup(
            backupManga = listOf(manga("A", 2)),
            backupCategories = listOf(BackupCategory("Local", 0, id = 1)),
        )
        fun remote() = SyncData(
            backup = Backup(
                backupManga = listOf(manga("B", 1)),
                backupCategories = listOf(BackupCategory("Default", -1), BackupCategory("Remote", 0, id = 1)),
                backupPreferences = listOf(BackupPreference("default_category", IntPreferenceValue(1))),
            ),
        )
        val merged = service.merge(SyncData(backup = local), remote()).backup!!
        merged.backupCategories.map { it.name } shouldBe listOf("Local", "Remote")
        merged.backupCategories.map { it.id } shouldBe listOf(1L, 2L)
        merged.backupPreferences.single().value shouldBe IntPreferenceValue(2)
        merged.backupManga.associate { it.title to it.categories } shouldBe mapOf("A" to listOf(0L), "B" to listOf(1L))
        val partial = Backup(backupManga = listOf(manga("B", 2).apply { categories = emptyList() }))
        val result = service.merge(SyncData(backup = partial, syncCategories = false), remote()).backup!!
        result.backupManga.single().categories shouldBe listOf(0L)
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
