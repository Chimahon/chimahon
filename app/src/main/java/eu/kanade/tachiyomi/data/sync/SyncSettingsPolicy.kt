package eu.kanade.tachiyomi.data.sync

import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import tachiyomi.core.common.preference.Preference

private const val PROFILES = "pref_anki_profiles"
private const val ACTIVE_PROFILE = "pref_active_profile_id"
private const val DICTIONARIES = "enabledDictionaries"

// Keep the original preference keys so existing opt-outs survive an update.
// These keys can also be present in snapshots created by older clients.
private fun String.isSyncConfiguration() =
    startsWith("sync_") || this == "anime_entries" || startsWith("connection_webdav_") ||
        startsWith("connection_sync_client_") || startsWith("connection_google_drive_")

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
    val allowed = filter { !it.key.isSyncConfiguration() && it.allowed(includePrivate) }
    val raw = allowed.firstOrNull { it.key == PROFILES }?.value as? StringPreferenceValue
    val profiles = raw?.value?.parseProfiles().orEmpty()
    val local = localProfiles?.parseProfiles().orEmpty()
    return allowed.mapNotNull { pref ->
        when (pref.key) {
            PROFILES -> {
                if (profiles.isEmpty()) return@mapNotNull null
                val portable = profiles.map { (id, profile) ->
                    val selection = local[id]?.get(DICTIONARIES) as? JsonArray
                    val fields = profile - DICTIONARIES
                    JsonObject(if (selection == null) fields else fields + (DICTIONARIES to selection))
                }
                pref.copy(value = StringPreferenceValue(JsonArray(portable).toString()))
            }
            ACTIVE_PROFILE -> pref.takeIf { (it.value as? StringPreferenceValue)?.value in profiles }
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
        backupPreferences = if (appSettings) backupPreferences.syncAppPreferences(privateSettings, localProfiles) else emptyList(),
        backupSourcePreferences = backupSourcePreferences.takeIf { sourceSettings }.orEmpty().mapNotNull { source ->
            val allowed = source.prefs.filter { it.allowed(privateSettings) }
            if (allowed.isEmpty()) null else source.copy(prefs = allowed)
        },
        backupManga = backupManga.takeIf { libraryEntries }.orEmpty(),
        backupAnime = backupAnime.takeIf { animeEntries }.orEmpty(),
        backupCategories = backupCategories.takeIf { categories && libraryEntries }.orEmpty(),
        backupAnimeCategories = backupAnimeCategories.takeIf { categories && animeEntries }.orEmpty(),
        backupNovelCategories = backupNovelCategories.takeIf { categories && novels }.orEmpty(),
        backupNovels = backupNovels.takeIf { novels }.orEmpty().let { books ->
            if (categories) books else books.map { it.copy(categoryIds = emptyList()) }
        },
        backupSourceNovels = backupSourceNovels.takeIf { sourceNovelLibrary }.orEmpty(),
        backupExtensionStores = backupExtensionStores.takeIf { extensionStores }.orEmpty(),
        backupAnimeExtensionRepo = backupAnimeExtensionRepo.takeIf { extensionStores }.orEmpty(),
        backupNovelExtensionRepo = backupNovelExtensionRepo.takeIf { extensionStores }.orEmpty(),
        backupSavedSearches = backupSavedSearches.takeIf { savedSearchesFeeds }.orEmpty(),
        backupFeeds = backupFeeds.takeIf { savedSearchesFeeds }.orEmpty(),
    )
}
