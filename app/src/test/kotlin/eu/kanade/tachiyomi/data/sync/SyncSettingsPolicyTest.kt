package eu.kanade.tachiyomi.data.sync

import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.presentation.more.settings.screen.asDictionarySelection
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupNovel
import eu.kanade.tachiyomi.data.backup.models.BackupNovelCategory
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSourceNovel
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.CategoryLibrary
import eu.kanade.tachiyomi.data.backup.models.IntPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringSetPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.remapCategoryIds
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.restorers.restoreNamedNovelCategories
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.novel.model.Novel
import tachiyomi.domain.novel.model.NovelCategory
import tachiyomi.domain.novel.repository.NovelCategoryRepository

class SyncSettingsPolicyTest {
    private fun pref(key: String, value: String = "value") = BackupPreference(key, StringPreferenceValue(value))
    private val theme = pref("pref_theme_mode_key", "DARK")
    private val phone = pref("pref_anki_profiles", """[{"id":"a","enabledDictionaries":["Phone"],"future":7}]""")
    private val active = pref("pref_active_profile_id", "a")
    private val source = BackupSourcePreferences("reader", listOf(pref("language", "ja")))

    @Test
    fun `app and source opt-outs are independent on upload and restore`() {
        val backup = Backup(backupPreferences = listOf(theme, phone, active), backupSourcePreferences = listOf(source))
        val reader = SyncSettings(appSettings = false)
        val filtered = backup.forSyncDevice(reader)
        filtered.backupPreferences shouldBe emptyList()
        filtered.backupSourcePreferences shouldBe listOf(source)
        val queued = RestoreOptions.fromBooleanArray(reader.restoreOptions().asBooleanArray())
        queued.appSettings shouldBe false
        queued.sourceSettings shouldBe true
        val changed = SyncSettings(sourceSettings = false)
        changed.restoreOptions(queued).appSettings shouldBe false
        changed.restoreOptions(queued).sourceSettings shouldBe false
        backup.forSyncDevice(changed).backupSourcePreferences shouldBe emptyList()
        backup.forSyncDevice(changed).backupPreferences.first() shouldBe theme
    }

    @Test
    fun `old snapshots cannot overwrite sync configuration or bypass private settings`() {
        val secret = pref(Preference.privateKey("secret"))
        val jimaku = pref("pref_jimaku_api_key")
        val backup = Backup(
            backupPreferences = listOf(
                pref("sync_appSettings"), pref("sync_service"), pref("sync_etag"), pref("anime_entries"),
                pref("connection_webdav_url"), pref("connection_sync_client_api_key"),
                pref(Preference.appStateKey("unique_device_id")), secret, jimaku, theme,
            ),
            backupSourcePreferences = listOf(source.copy(prefs = source.prefs + secret)),
        )
        val filtered = backup.forSyncDevice(SyncSettings())
        filtered.backupPreferences shouldBe listOf(theme)
        filtered.backupSourcePreferences shouldBe listOf(source)
        backup.forSyncDevice(SyncSettings(privateSettings = true)).backupPreferences shouldBe listOf(secret, jimaku, theme)
    }

    @Test
    fun `only local dictionary selections survive a profile round trip`() {
        val backup = Backup(backupPreferences = listOf(phone, active))
        val shared = backup.forSyncDevice(SyncSettings())
        shared.backupPreferences shouldBe listOf(pref("pref_anki_profiles", """[{"id":"a","future":7}]"""), active)
        val local = """[{"id":"other","enabledDictionaries":["Wrong"]},{"id":"a","enabledDictionaries":["Reader"]}]"""
        val restored = shared.forSyncDevice(SyncSettings(), local)
        val json = (restored.backupPreferences.first().value as StringPreferenceValue).value
        Json.parseToJsonElement(json) shouldBe
            Json.parseToJsonElement("""[{"id":"a","future":7,"enabledDictionaries":["Reader"]}]""")
        restored.backupPreferences.last() shouldBe active
        listOf(phone, pref("pref_active_profile_id", "other")).syncAppPreferences(true).size shouldBe 1
        listOf(pref("pref_anki_profiles", "broken"), active).syncAppPreferences(true) shouldBe emptyList()
    }

    @Test
    fun `re-enabling all dictionaries leaves future imports enabled`() {
        val installed = listOf("A", "B")
        setOf("A").asDictionarySelection(installed) shouldBe setOf("A")
        setOf("A", "B").asDictionarySelection(installed) shouldBe emptySet()
        setOf("A").asDictionarySelection(listOf("A")) shouldBe emptySet()
    }

    @Test
    fun `disabled categories do not assign a coincidentally matching local id`() {
        val book = BackupNovel("book", "Book", categoryIds = listOf("1"))
        val backup = Backup(
            backupNovelCategories = listOf(BackupNovelCategory("1", "Phone")),
            backupNovels = listOf(book),
        )
        val reader = SyncSettings(categories = false)
        val incoming = backup.forSyncDevice(reader)
        incoming.backupNovels.single().categoryIds shouldBe emptyList()
        incoming.backupNovelCategories shouldBe emptyList()
        reader.restoreOptions().categories shouldBe false
        book.categoryIds shouldBe listOf("1")
    }

    @Test
    fun `source novel names round trip without duplicating local books or leaking disabled categories`() {
        val categories = listOf(BackupNovelCategory("42", "Books"))
        val source = BackupSourceNovel(23L, "/book", categoryNames = listOf("Books"))
        val local = source.copy(source = Novel.LOCAL_SOURCE_ID)
        val snapshot = Backup(backupSourceNovels = listOf(source, local), backupNovelCategories = categories)
        val onlySource = SyncSettings(novels = false, sourceNovelLibrary = true)
        val payload = snapshot.forSyncDevice(onlySource)
        val bytes = ProtoBuf.encodeToByteArray(Backup.serializer(), payload)
        val restored = ProtoBuf.decodeFromByteArray(Backup.serializer(), bytes)
        restored.backupSourceNovels shouldBe listOf(source)
        restored.backupNovelCategories shouldBe categories
        val disabled = restored.forSyncDevice(onlySource.copy(categories = false))
        disabled.backupSourceNovels.single().categoryNames shouldBe emptyList()
        disabled.backupNovelCategories shouldBe emptyList()
    }

    @Test
    fun `default assignment maps to the receiving row while preserving ask and system Default`() {
        val setting = BackupPreference("novel_default_category", IntPreferenceValue(7))
        setting.remapCategoryIds { _, id -> if (id == "7") "15" else null }?.value shouldBe IntPreferenceValue(15)
        setting.remapCategoryIds { _, _ -> null } shouldBe null
        for (id in listOf(-1, 0)) {
            val sentinel = setting.copy(value = IntPreferenceValue(id))
            sentinel.remapCategoryIds { _, _ -> null } shouldBe sentinel
        }
        val backup = Backup(backupPreferences = listOf(setting))
        backup.forSyncDevice(SyncSettings(categories = false)).backupPreferences shouldBe emptyList()
    }

    @Test
    fun `category settings use the correct library and respect category opt-out`() {
        val categories = listOf(
            BackupPreference("default_category", IntPreferenceValue(7)),
            BackupPreference("default_anime_category", IntPreferenceValue(7)),
            BackupPreference("novel_update_categories", StringSetPreferenceValue(setOf("7", "0"))),
        )
        val target = mapOf(CategoryLibrary.MANGA to "1", CategoryLibrary.ANIME to "2", CategoryLibrary.NOVEL to "3")
        categories.map { pref ->
            pref.remapCategoryIds { library, _ -> target[library] }?.value
        } shouldBe listOf(IntPreferenceValue(1), IntPreferenceValue(2), StringSetPreferenceValue(setOf("3", "0")))
        val backup = Backup(backupPreferences = categories + theme)
        backup.forSyncDevice(SyncSettings(categories = false)).backupPreferences shouldBe listOf(theme)
    }

    @Test
    fun `novel restore never renames Default or matches a device-local row by number`() = runBlocking {
        val repository = mockk<NovelCategoryRepository>()
        coEvery { repository.getAll() } returns listOf(
            NovelCategory(0, "", -1, 0, false),
            NovelCategory(1, "Local", 0, 0, false),
        )
        coEvery { repository.create("Remote", 1, false) } returns 4L
        val result = restoreNamedNovelCategories(
            listOf(
                BackupNovelCategory("0", "По умолчанию"),
                BackupNovelCategory("default", "Default"),
                BackupNovelCategory("legacy", "デフォルト", -1),
                BackupNovelCategory("1", "Remote"),
                BackupNovelCategory("2", " Remote "),
                BackupNovelCategory("3", "local"),
            ),
            repository,
            sourceNames = listOf("Remote", " LOCAL "),
        )
        result.byName shouldBe mapOf("local" to 1L, "remote" to 4L)
        result.byId shouldBe mapOf("1" to "4", "2" to "4", "3" to "1")
        coVerify(exactly = 1) { repository.create(any(), any(), any()) }
        coVerify(exactly = 0) { repository.update(any()) }
    }
}
