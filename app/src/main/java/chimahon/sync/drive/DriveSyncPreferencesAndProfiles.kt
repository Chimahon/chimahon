package chimahon.sync.drive

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.library.service.LibraryPreferences

/**
 * Pure, JVM-testable delta engine for Anki/Dictionary profiles, cross-device profile overrides,
 * and App/Source preferences.
 *
 * Uses baseline snapshots stored in `drive_sync_kv` so idle syncs emit 0 ops while any edit
 * or deletion emits only the exact changed entries.
 */
object DriveSyncPreferencesAndProfiles {
    const val PREF_ANKI_PROFILES = "pref_anki_profiles"
    const val PREF_ACTIVE_PROFILE_ID = "pref_active_profile_id"
    const val MANGA_OVERRIDE_PREFIX = "pref_dict_profile_manga_"
    const val ANIME_OVERRIDE_PREFIX = "pref_dict_profile_anime_"
    const val SOURCE_OVERRIDE_PREFIX = "pref_dict_profile_source_"
    const val NOVEL_OVERRIDE_PREFIX = "pref_dict_profile_novel_"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * Device-local or sync-engine-internal keys that must NEVER be synced across devices.
     */
    private val EXCLUDED_EXACT_KEYS: Set<String> = setOf(
        // Handled by dedicated first-class DriveAnkiProfilesOp
        PREF_ANKI_PROFILES,
        PREF_ACTIVE_PROFILE_ID,
        // Device-local file paths / SAF URIs / update-check caches
        "pref_word_audio_local_path",
        "pref_word_audio_local_uri",
        "pref_word_audio_local_enabled",
        "pref_last_dict_update_check",
        "pref_dict_update_check_state",
        "pref_display_names_migrated",
        // Sync engine internal state & credentials
        "unique_device_id",
        "last_sync_timestamp",
        "sync_service",
        "google_drive_access_token",
        "google_drive_refresh_token",
        // Local-ID category preferences (would point to wrong category _id on another device)
        LibraryPreferences.DEFAULT_CATEGORY_PREF_KEY,
        LibraryPreferences.DEFAULT_ANIME_CATEGORY_PREF_KEY,
    ) + LibraryPreferences.categoryPreferenceKeys + DownloadPreferences.categoryPreferenceKeys

    private val EXCLUDED_PREFIXES: List<String> = listOf(
        MANGA_OVERRIDE_PREFIX,
        ANIME_OVERRIDE_PREFIX,
        SOURCE_OVERRIDE_PREFIX,
        NOVEL_OVERRIDE_PREFIX,
        "drive_v2_",
    )

    fun isSyncableAppPref(key: String, includePrivate: Boolean): Boolean {
        if (Preference.isAppState(key)) return false
        if (!includePrivate && Preference.isPrivate(key)) return false
        if (key in EXCLUDED_EXACT_KEYS) return false
        if (EXCLUDED_PREFIXES.any { key.startsWith(it) }) return false
        return true
    }

    fun isSyncableSourcePref(key: String, includePrivate: Boolean): Boolean {
        if (Preference.isAppState(key)) return false
        if (!includePrivate && Preference.isPrivate(key)) return false
        return true
    }

    // -------------------------------------------------------------------------
    // Anki / Dictionary Profiles (atomic whole-set LWW)
    // -------------------------------------------------------------------------

    @Serializable
    data class ProfilesBaseline(
        val profilesJson: String = "[]",
        val activeProfileId: String = "",
        val updatedAt: Long = 0L,
    )

    fun exportAnkiProfiles(
        preferenceStore: PreferenceStore,
        baselineRaw: String?,
        nowMs: Long,
        fullSnapshot: Boolean,
    ): Pair<DriveAnkiProfilesOp?, String> {
        val profilesJson = preferenceStore.getString(PREF_ANKI_PROFILES, "[]").get()
        val activeId = preferenceStore.getString(PREF_ACTIVE_PROFILE_ID, "").get()
        val baseline = baselineRaw?.let { runCatching { json.decodeFromString<ProfilesBaseline>(it) }.getOrNull() }
        val changed = baseline == null ||
            baseline.profilesJson != profilesJson ||
            baseline.activeProfileId != activeId
        val nextUpdatedAt = if (changed) nowMs else (baseline?.updatedAt ?: nowMs)
        val nextBaseline = json.encodeToString(ProfilesBaseline(profilesJson, activeId, nextUpdatedAt))
        val shouldEmit = fullSnapshot || changed
        val op = if (shouldEmit && (profilesJson != "[]" || activeId.isNotBlank() || baseline != null)) {
            DriveAnkiProfilesOp(
                profilesJson = profilesJson,
                activeProfileId = activeId,
                updatedAt = nextUpdatedAt,
            )
        } else {
            null
        }
        return op to nextBaseline
    }

    fun applyAnkiProfiles(
        op: DriveAnkiProfilesOp,
        preferenceStore: PreferenceStore,
        baselineRaw: String?,
    ): String {
        val baseline = baselineRaw?.let { runCatching { json.decodeFromString<ProfilesBaseline>(it) }.getOrNull() }
        val localUpdatedAt = baseline?.updatedAt ?: 0L
        if (op.updatedAt >= localUpdatedAt) {
            preferenceStore.getString(PREF_ANKI_PROFILES, "[]").set(op.profilesJson)
            preferenceStore.getString(PREF_ACTIVE_PROFILE_ID, "").set(op.activeProfileId)
            return json.encodeToString(ProfilesBaseline(op.profilesJson, op.activeProfileId, op.updatedAt))
        }
        return baselineRaw ?: json.encodeToString(
            ProfilesBaseline(
                preferenceStore.getString(PREF_ANKI_PROFILES, "[]").get(),
                preferenceStore.getString(PREF_ACTIVE_PROFILE_ID, "").get(),
                localUpdatedAt,
            ),
        )
    }

    // -------------------------------------------------------------------------
    // Cross-device-safe per-title / per-source profile overrides
    // -------------------------------------------------------------------------

    @Serializable
    data class OverrideRecord(
        val kind: String,
        val source: Long,
        val url: String,
        val profileId: String,
        val updatedAt: Long,
    )

    private fun overrideMapKey(kind: String, source: Long, url: String): String = "$kind|$source|$url"

    fun exportProfileOverrides(
        preferenceStore: PreferenceStore,
        baselineRaw: String?,
        nowMs: Long,
        fullSnapshot: Boolean,
        resolveMangaKey: (Long) -> Pair<Long, String>?,
        resolveAnimeKey: (Long) -> Pair<Long, String>?,
    ): Pair<List<DriveProfileOverrideOp>, String> {
        val baselineMap = decodeOverrideBaseline(baselineRaw)
        val currentMap = mutableMapOf<String, OverrideRecord>()

        for ((key, rawVal) in preferenceStore.getAll()) {
            val profileId = rawVal as? String ?: continue
            if (profileId.isBlank()) continue
            when {
                key.startsWith(MANGA_OVERRIDE_PREFIX) -> {
                    val localId = key.removePrefix(MANGA_OVERRIDE_PREFIX).toLongOrNull() ?: continue
                    val (source, url) = resolveMangaKey(localId) ?: continue
                    val k = overrideMapKey("manga", source, url)
                    val prev = baselineMap[k]
                    val ts = if (prev != null && prev.profileId == profileId) prev.updatedAt else nowMs
                    currentMap[k] = OverrideRecord("manga", source, url, profileId, ts)
                }
                key.startsWith(ANIME_OVERRIDE_PREFIX) -> {
                    val localId = key.removePrefix(ANIME_OVERRIDE_PREFIX).toLongOrNull() ?: continue
                    val (source, url) = resolveAnimeKey(localId) ?: continue
                    val k = overrideMapKey("anime", source, url)
                    val prev = baselineMap[k]
                    val ts = if (prev != null && prev.profileId == profileId) prev.updatedAt else nowMs
                    currentMap[k] = OverrideRecord("anime", source, url, profileId, ts)
                }
                key.startsWith(SOURCE_OVERRIDE_PREFIX) -> {
                    val sourceId = key.removePrefix(SOURCE_OVERRIDE_PREFIX).toLongOrNull() ?: continue
                    val k = overrideMapKey("source", sourceId, "")
                    val prev = baselineMap[k]
                    val ts = if (prev != null && prev.profileId == profileId) prev.updatedAt else nowMs
                    currentMap[k] = OverrideRecord("source", sourceId, "", profileId, ts)
                }
                key.startsWith(NOVEL_OVERRIDE_PREFIX) -> {
                    val novelKey = key.removePrefix(NOVEL_OVERRIDE_PREFIX)
                    if (novelKey.isBlank()) continue
                    val k = overrideMapKey("novel", 0L, novelKey)
                    val prev = baselineMap[k]
                    val ts = if (prev != null && prev.profileId == profileId) prev.updatedAt else nowMs
                    currentMap[k] = OverrideRecord("novel", 0L, novelKey, profileId, ts)
                }
            }
        }

        val ops = mutableListOf<DriveProfileOverrideOp>()
        // Added or modified overrides
        for ((k, rec) in currentMap) {
            val prev = baselineMap[k]
            if (fullSnapshot || prev == null || prev.profileId != rec.profileId) {
                ops.add(
                    DriveProfileOverrideOp(
                        kind = rec.kind,
                        source = rec.source,
                        url = rec.url,
                        profileId = rec.profileId,
                        updatedAt = rec.updatedAt,
                    ),
                )
            }
        }
        // Removed overrides (tombstones)
        for ((k, prev) in baselineMap) {
            if (k !in currentMap && prev.profileId.isNotBlank()) {
                ops.add(
                    DriveProfileOverrideOp(
                        kind = prev.kind,
                        source = prev.source,
                        url = prev.url,
                        profileId = "",
                        updatedAt = nowMs,
                    ),
                )
            }
        }

        return ops to json.encodeToString(currentMap)
    }

    fun applyProfileOverrides(
        ops: List<DriveProfileOverrideOp>,
        preferenceStore: PreferenceStore,
        baselineRaw: String?,
        resolveMangaLocalId: (Long, String) -> Long?,
        resolveAnimeLocalId: (Long, String) -> Long?,
    ): String {
        val baselineMap = decodeOverrideBaseline(baselineRaw).toMutableMap()
        for (op in ops) {
            val k = overrideMapKey(op.kind, op.source, op.url)
            val prev = baselineMap[k]
            if (prev != null && op.updatedAt < prev.updatedAt) continue

            val prefKey = when (op.kind) {
                "manga" -> resolveMangaLocalId(op.source, op.url)?.let { "$MANGA_OVERRIDE_PREFIX$it" }
                "anime" -> resolveAnimeLocalId(op.source, op.url)?.let { "$ANIME_OVERRIDE_PREFIX$it" }
                "source" -> "$SOURCE_OVERRIDE_PREFIX${op.source}"
                "novel" -> if (op.url.isNotBlank()) "$NOVEL_OVERRIDE_PREFIX${op.url}" else null
                else -> null
            } ?: continue

            if (op.profileId.isBlank()) {
                preferenceStore.getString(prefKey, "").delete()
                baselineMap.remove(k)
            } else {
                preferenceStore.getString(prefKey, "").set(op.profileId)
                baselineMap[k] = OverrideRecord(op.kind, op.source, op.url, op.profileId, op.updatedAt)
            }
        }
        return json.encodeToString(baselineMap)
    }

    private fun decodeOverrideBaseline(raw: String?): Map<String, OverrideRecord> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { json.decodeFromString<Map<String, OverrideRecord>>(raw) }.getOrDefault(emptyMap())
    }

    // -------------------------------------------------------------------------
    // App & Source Preferences (delta-only via baseline diff)
    // -------------------------------------------------------------------------

    @Serializable
    data class PrefRecord(
        val type: String,
        val value: String = "",
        val stringSet: List<String> = emptyList(),
        val updatedAt: Long = 0L,
    )

    @Suppress("UNCHECKED_CAST")
    fun snapshotPrefsMap(
        allPrefs: Map<String, *>,
        predicate: (String) -> Boolean,
    ): Map<String, PrefRecord> {
        val result = mutableMapOf<String, PrefRecord>()
        for ((key, value) in allPrefs) {
            if (!predicate(key)) continue
            val rec = when (value) {
                is Int -> PrefRecord("int", value.toString())
                is Long -> PrefRecord("long", value.toString())
                is Float -> PrefRecord("float", value.toString())
                is Boolean -> PrefRecord("bool", value.toString())
                is String -> PrefRecord("string", value)
                is Set<*> -> {
                    val strings = (value as? Set<String>)?.sorted() ?: continue
                    PrefRecord("string_set", "", strings)
                }
                else -> null
            } ?: continue
            result[key] = rec
        }
        return result
    }

    fun exportPreferencesDelta(
        currentMap: Map<String, PrefRecord>,
        baselineRaw: String?,
        nowMs: Long,
        fullSnapshot: Boolean,
    ): Pair<List<DrivePreferenceOp>, String> {
        val baseline = decodePrefBaseline(baselineRaw)
        val nextBaseline = mutableMapOf<String, PrefRecord>()
        val ops = mutableListOf<DrivePreferenceOp>()

        for ((key, cur) in currentMap) {
            val prev = baseline[key]
            val unchanged = prev != null &&
                prev.type == cur.type &&
                prev.value == cur.value &&
                prev.stringSet == cur.stringSet
            val ts = if (unchanged) prev!!.updatedAt else nowMs
            nextBaseline[key] = cur.copy(updatedAt = ts)
            if (fullSnapshot || !unchanged) {
                ops.add(
                    DrivePreferenceOp(
                        key = key,
                        type = cur.type,
                        value = cur.value,
                        stringSet = cur.stringSet,
                        deleted = false,
                        updatedAt = ts,
                    ),
                )
            }
        }
        for ((key, prev) in baseline) {
            if (key !in currentMap) {
                ops.add(
                    DrivePreferenceOp(
                        key = key,
                        type = prev.type,
                        deleted = true,
                        updatedAt = nowMs,
                    ),
                )
            }
        }
        return ops to json.encodeToString(nextBaseline)
    }

    fun applyPreferences(
        ops: List<DrivePreferenceOp>,
        preferenceStore: PreferenceStore,
        baselineRaw: String?,
        allowKey: (String) -> Boolean,
    ): String {
        val baseline = decodePrefBaseline(baselineRaw).toMutableMap()
        val existingAll = preferenceStore.getAll()

        for (op in ops) {
            if (!allowKey(op.key)) continue
            val prev = baseline[op.key]
            if (prev != null && op.updatedAt < prev.updatedAt) continue

            if (op.deleted) {
                when (op.type) {
                    "int" -> preferenceStore.getInt(op.key, 0).delete()
                    "long" -> preferenceStore.getLong(op.key, 0L).delete()
                    "float" -> preferenceStore.getFloat(op.key, 0f).delete()
                    "bool" -> preferenceStore.getBoolean(op.key, false).delete()
                    "string" -> preferenceStore.getString(op.key, "").delete()
                    "string_set" -> preferenceStore.getStringSet(op.key, emptySet()).delete()
                }
                baseline.remove(op.key)
                continue
            }

            runCatching {
                when (op.type) {
                    "int" -> {
                        if (existingAll[op.key] is Int?) {
                            preferenceStore.getInt(op.key, 0).set(op.value.toInt())
                            baseline[op.key] = PrefRecord("int", op.value, emptyList(), op.updatedAt)
                        }
                    }
                    "long" -> {
                        if (existingAll[op.key] is Long?) {
                            preferenceStore.getLong(op.key, 0L).set(op.value.toLong())
                            baseline[op.key] = PrefRecord("long", op.value, emptyList(), op.updatedAt)
                        }
                    }
                    "float" -> {
                        if (existingAll[op.key] is Float?) {
                            preferenceStore.getFloat(op.key, 0f).set(op.value.toFloat())
                            baseline[op.key] = PrefRecord("float", op.value, emptyList(), op.updatedAt)
                        }
                    }
                    "bool" -> {
                        if (existingAll[op.key] is Boolean?) {
                            preferenceStore.getBoolean(op.key, false).set(op.value.toBoolean())
                            baseline[op.key] = PrefRecord("bool", op.value, emptyList(), op.updatedAt)
                        }
                    }
                    "string" -> {
                        if (existingAll[op.key] is String?) {
                            preferenceStore.getString(op.key, "").set(op.value)
                            baseline[op.key] = PrefRecord("string", op.value, emptyList(), op.updatedAt)
                        }
                    }
                    "string_set" -> {
                        if (existingAll[op.key] is Set<*>?) {
                            val sorted = op.stringSet.sorted()
                            preferenceStore.getStringSet(op.key, emptySet()).set(sorted.toSet())
                            baseline[op.key] = PrefRecord("string_set", "", sorted, op.updatedAt)
                        }
                    }
                }
            }
        }
        return json.encodeToString(baseline)
    }

    private fun decodePrefBaseline(raw: String?): Map<String, PrefRecord> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { json.decodeFromString<Map<String, PrefRecord>>(raw) }.getOrDefault(emptyMap())
    }
}
