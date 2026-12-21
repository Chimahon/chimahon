package eu.kanade.tachiyomi.data.backup.restore.restorers

import android.content.Context
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.backup.create.BackupCreateJob
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.BooleanPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.CategoryLibrary
import eu.kanade.tachiyomi.data.backup.models.FloatPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.IntPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.LongPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringSetPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.categoryLibrary
import eu.kanade.tachiyomi.data.backup.models.remapCategoryIds
import eu.kanade.tachiyomi.data.library.LibraryUpdateJob
import eu.kanade.tachiyomi.data.library.anime.AnimeLibraryUpdateJob
import eu.kanade.tachiyomi.data.updater.AppUpdateJob
import eu.kanade.tachiyomi.source.sourcePreferences
import exh.EXHMigrations
import exh.log.xLogE
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.plusAssign
import tachiyomi.domain.category.interactor.GetAnimeCategories
import tachiyomi.domain.category.interactor.GetCategories
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class PreferenceRestorer(
    private val context: Context,
    private val getCategories: GetCategories = Injekt.get(),
    private val getAnimeCategories: GetAnimeCategories = Injekt.get(),
    private val preferenceStore: PreferenceStore = Injekt.get(),
) {
    suspend fun restoreApp(
        preferences: List<BackupPreference>,
        backupCategories: List<BackupCategory>?,
        backupAnimeCategories: List<BackupCategory>? = null,
        novelCategoryIds: Map<String, String> = emptyMap(),
    ) {
        fun mapIds(backup: List<BackupCategory>, local: Map<String, Long>) =
            backup.mapNotNull { category ->
                local[category.name]?.let { category.id.toString() to it.toString() }
            }.toMap()

        val mangaIds = backupCategories?.let { mapIds(it, getCategories.await().associate { it.name to it.id }) }
        val animeIds = backupAnimeCategories?.let { mapIds(it, getAnimeCategories.await().associate { it.name to it.id }) }
        val mapped = preferences.mapNotNull { preference ->
            if (backupCategories == null && preference.key.categoryLibrary() != null) return@mapNotNull null
            preference.remapCategoryIds { library, id ->
                when (library) {
                    CategoryLibrary.MANGA -> mangaIds?.get(id)
                    CategoryLibrary.ANIME -> animeIds?.get(id)
                    CategoryLibrary.NOVEL -> novelCategoryIds[id]
                }
            }
        }
        restorePreferences(mapped, preferenceStore, appSettings = true)

        LibraryUpdateJob.setupTask(context)
        AnimeLibraryUpdateJob.setupTask(context)
        BackupCreateJob.setupTask(context)
        // KMK -->
        AppUpdateJob.setupTask(context)
        // KMK <--
    }

    suspend fun restoreSource(preferences: List<BackupSourcePreferences>) {
        preferences.forEach {
            val sourcePrefs = AndroidPreferenceStore(context, sourcePreferences(it.sourceKey))
            restorePreferences(it.prefs, sourcePrefs)
        }
    }

    private fun restorePreferences(
        toRestore: List<BackupPreference>,
        preferenceStore: PreferenceStore,
        appSettings: Boolean = false,
    ) {
        val prefs = preferenceStore.getAll()
        toRestore.forEach { (key, value) ->
            try {
                when (value) {
                    is IntPreferenceValue -> {
                        if (prefs[key] is Int?) {
                            preferenceStore.getInt(key).set(value.value)
                        }
                    }
                    is LongPreferenceValue -> {
                        if (prefs[key] is Long?) {
                            preferenceStore.getLong(key).set(value.value)
                        }
                    }
                    is FloatPreferenceValue -> {
                        if (prefs[key] is Float?) {
                            preferenceStore.getFloat(key).set(value.value)
                        }
                    }
                    is StringPreferenceValue -> {
                        // Older backups stored this key publicly; restore either form into the private key.
                        if (key == JIMAKU_API_KEY || key == privateJimakuApiKey) {
                            preferenceStore.getString(privateJimakuApiKey).set(value.value)
                        } else if (prefs[key] is String?) {
                            preferenceStore.getString(key).set(value.value)
                        }
                    }
                    is BooleanPreferenceValue -> {
                        if (prefs[key] is Boolean?) {
                            preferenceStore.getBoolean(key).set(value.value)
                        }
                    }
                    is StringSetPreferenceValue -> {
                        if (prefs[key] is Set<*>?) {
                            when {
                                appSettings && key.categoryLibrary() != null ->
                                    preferenceStore.getStringSet(key) += value.value
                                key == SourcePreferences.PINNED_SOURCES_PREF_KEY ->
                                    restorePinnedSourcesPreference(key, value.value, preferenceStore)
                                else -> preferenceStore.getStringSet(key).set(value.value)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                // KMK -->
                xLogE("Failed to restore preference <$key>", e)
                // KMK <--
            }
        }
    }

    private fun restorePinnedSourcesPreference(
        key: String,
        value: Set<String>,
        preferenceStore: PreferenceStore,
    ) {
        if (value.isEmpty()) return

        val valueToSet = EXHMigrations.migrateSourceIds(value)
        preferenceStore.getStringSet(key).set(valueToSet)
    }

    private companion object {
        const val JIMAKU_API_KEY = "pref_jimaku_api_key"
        val privateJimakuApiKey = Preference.privateKey(JIMAKU_API_KEY)
    }
}
