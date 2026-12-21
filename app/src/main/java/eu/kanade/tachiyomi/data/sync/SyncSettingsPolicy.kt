package eu.kanade.tachiyomi.data.sync

import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.CategoryLibrary
import eu.kanade.tachiyomi.data.backup.models.categoryLibrary
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.novel.model.Novel

private const val PROFILES = "pref_anki_profiles"
private const val ACTIVE_PROFILE = "pref_active_profile_id"
private const val DICTIONARIES = "enabledDictionaries"

// Keep the original preference keys so existing opt-outs survive an update.
// These keys can also be present in snapshots created by older clients.
private fun String.isDeviceLocal() =
    startsWith("sync_") || this == "anime_entries" || startsWith("connection_webdav_") ||
        startsWith("connection_sync_client_") || startsWith("connection_google_drive_") ||
        // Per-entry overrides refer to local library rows or book folders.
        startsWith("pref_dict_profile_manga_") || startsWith("pref_dict_profile_anime_") ||
        startsWith("pref_dict_profile_novel_") ||
        startsWith("novel_downloaded_book_folder_") || this == "novel_json_migrated" || this == "novel_sidecars_folded"

private fun BackupPreference.allowed(includePrivate: Boolean) =
    !Preference.isAppState(key) && (includePrivate || (!Preference.isPrivate(key) && key != "pref_jimaku_api_key"))

private fun String.parseProfiles() = runCatching {
    Json.parseToJsonElement(this).jsonArray.associate { item ->
        val profile = item.jsonObject
        val id = profile.getValue("id").jsonPrimitive
        require(id.isString && id.content.isNotBlank())
        id.content to profile
    }
}.getOrNull().orEmpty()

/**
 * Folder names identify dictionaries on this installation only. Strip them for transport,
 * then put back the receiver's own selection by profile UUID just before applying settings.
 * Preserve unknown JSON fields so a new profile format can round-trip through older clients.
 */
internal fun List<BackupPreference>.syncAppPreferences(
    includePrivate: Boolean,
    localProfiles: String? = null,
): List<BackupPreference> {
    val allowed = filter { !it.key.isDeviceLocal() && it.allowed(includePrivate) }
    val raw = allowed.firstOrNull { it.key == PROFILES }?.value as? StringPreferenceValue
    val profiles = raw?.value?.parseProfiles().orEmpty()
    val local = localProfiles?.parseProfiles().orEmpty()
    return allowed.mapNotNull { pref ->
        when {
            pref.key == PROFILES -> {
                if (profiles.isEmpty()) return@mapNotNull null
                val portable = profiles.map { (id, profile) ->
                    val selection = local[id]?.get(DICTIONARIES) as? JsonArray
                    val fields = profile - DICTIONARIES
                    JsonObject(if (selection == null) fields else fields + (DICTIONARIES to selection))
                }
                pref.copy(value = StringPreferenceValue(JsonArray(portable).toString()))
            }
            pref.key == ACTIVE_PROFILE || pref.key.startsWith("pref_dict_profile_source_") -> {
                pref.takeIf { (it.value as? StringPreferenceValue)?.value in profiles }
            }
            else -> pref
        }
    }
}

/** Intersect queued work with the current choices, so disabling a section also stops a pending restore. */
internal fun SyncSettings.restoreOptions(queued: RestoreOptions = RestoreOptions()) = RestoreOptions(
    libraryEntries = libraryEntries && queued.libraryEntries,
    animeEntries = animeEntries && queued.animeEntries,
    categories = categories && queued.categories,
    appSettings = appSettings && queued.appSettings,
    sourceSettings = sourceSettings && queued.sourceSettings,
    extensionStores = extensionStores && queued.extensionStores,
    savedSearchesFeeds = savedSearchesFeeds && queued.savedSearchesFeeds,
    novels = novels && queued.novels,
    sourceNovelLibrary = sourceNovelLibrary && queued.sourceNovelLibrary,
    history = history && queued.history,
)

/** Only apply this projection at the device boundary. Other clients still need their disabled sections. */
internal fun Backup.forSyncDevice(scope: SyncSettings, localProfiles: String? = null): Backup = with(scope) {
    this@forSyncDevice.copy(
        backupPreferences = backupPreferences.takeIf { appSettings }.orEmpty()
            .syncAppPreferences(privateSettings, localProfiles)
            .filter { pref ->
                when (pref.key.categoryLibrary()) {
                    CategoryLibrary.NOVEL -> categories && (novels || sourceNovelLibrary)
                    CategoryLibrary.MANGA -> categories && libraryEntries
                    CategoryLibrary.ANIME -> categories && animeEntries
                    null -> true
                }
            },
        backupSourcePreferences = backupSourcePreferences.takeIf { sourceSettings }.orEmpty().mapNotNull { source ->
            val allowed = source.prefs.filter { it.allowed(privateSettings) }
            if (allowed.isEmpty()) null else source.copy(prefs = allowed)
        },
        backupManga = backupManga.takeIf { libraryEntries }.orEmpty(),
        backupAnime = backupAnime.takeIf { animeEntries }.orEmpty(),
        backupCategories = backupCategories.takeIf { categories && libraryEntries }.orEmpty(),
        backupAnimeCategories = backupAnimeCategories.takeIf { categories && animeEntries }.orEmpty(),
        backupNovelCategories = backupNovelCategories.takeIf { categories && (novels || sourceNovelLibrary) }.orEmpty(),
        backupNovels = backupNovels.takeIf { novels }.orEmpty().let { books ->
            if (categories) books else books.map { it.copy(categoryIds = emptyList()) }
        },
        backupSourceNovels = backupSourceNovels.takeIf { sourceNovelLibrary }.orEmpty()
            .filterNot { it.source == Novel.LOCAL_SOURCE_ID }
            .map { if (categories) it else it.copy(categoryNames = emptyList()) },
        backupExtensionStores = backupExtensionStores.takeIf { extensionStores }.orEmpty(),
        backupAnimeExtensionRepo = backupAnimeExtensionRepo.takeIf { extensionStores }.orEmpty(),
        backupNovelExtensionRepo = backupNovelExtensionRepo.takeIf { extensionStores }.orEmpty(),
        backupSavedSearches = backupSavedSearches.takeIf { savedSearchesFeeds }.orEmpty(),
        backupFeeds = backupFeeds.takeIf { savedSearchesFeeds }.orEmpty(),
    )
}
