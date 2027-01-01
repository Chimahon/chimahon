package chimahon.novel.data

import android.content.Context
import android.graphics.Color
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

val Context.novelReaderDataStore: DataStore<Preferences> by preferencesDataStore(name = "novel_reader_settings")

enum class Theme {
    SYSTEM,
    LIGHT,
    DARK,
    SEPIA,
    CUSTOM,
    PURE_BLACK,
}

data class CustomReaderTheme(
    val name: String = "",
    val backgroundColor: Int,
    val textColor: Int,
)

enum class StatisticsAutostartMode {
    OFF,
    ON,
    PAGETURN,
}

enum class NovelTapHudZone {
    EDGES,
    CENTER,
    BOTH,
}

enum class NovelProgressFormat {
    PAGES,
    CHARACTERS,
}

internal const val MAX_SAVED_WALLPAPERS = 24

private const val WALLPAPER_LIST_SEPARATOR = "|"

data class WallpaperListState(
    val names: List<String>,
    val active: String,
)

internal fun encodeWallpaperList(fileNames: List<String>): String =
    fileNames.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(MAX_SAVED_WALLPAPERS)
        .joinToString(WALLPAPER_LIST_SEPARATOR)

internal fun decodeWallpaperList(value: String?): List<String> {
    if (value.isNullOrBlank()) return emptyList()
    return value.split(WALLPAPER_LIST_SEPARATOR)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(MAX_SAVED_WALLPAPERS)
}

internal fun resolveSavedWallpaperList(storedList: String?, active: String?): List<String> {
    val decoded = decodeWallpaperList(storedList)
    if (decoded.isNotEmpty()) return decoded
    val legacy = active?.trim().orEmpty()
    if (legacy.isEmpty()) return emptyList()
    return listOf(legacy).take(MAX_SAVED_WALLPAPERS)
}

internal fun addSavedWallpaper(existing: List<String>, fileName: String): List<String> {
    val name = fileName.trim()
    if (name.isEmpty() || name in existing || existing.size >= MAX_SAVED_WALLPAPERS) return existing
    return existing + name
}

internal fun removeSavedWallpaper(existing: List<String>, fileName: String): List<String> =
    existing.filterNot { it == fileName }

internal fun applyWallpaperRemoval(storedList: String?, active: String?, fileName: String): WallpaperListState {
    val normalizedActive = active?.takeIf { it.isNotBlank() }?.trim().orEmpty()
    val next = removeSavedWallpaper(resolveSavedWallpaperList(storedList, active), fileName)
    val nextActive = if (normalizedActive == fileName) "" else normalizedActive
    return WallpaperListState(next, nextActive)
}

class NovelReaderSettings(private val context: Context, private val namespace: String? = null) {

    companion object {
        private const val MAX_CUSTOM_THEMES = 24

        fun default(): NovelReaderSettings {
            throw IllegalStateException("NovelReaderSettings requires a Context. Pass context from Activity.")
        }
    }

    private fun prefName(name: String): String {
        return if (namespace.isNullOrEmpty()) name else "${namespace}_$name"
    }

    private fun stringKey(name: String): androidx.datastore.preferences.core.Preferences.Key<String> {
        return stringPreferencesKey(prefName(name))
    }

    private fun booleanKey(name: String): androidx.datastore.preferences.core.Preferences.Key<Boolean> {
        return booleanPreferencesKey(prefName(name))
    }

    private fun intKey(name: String): androidx.datastore.preferences.core.Preferences.Key<Int> {
        return intPreferencesKey(prefName(name))
    }

    private fun doubleKey(name: String): androidx.datastore.preferences.core.Preferences.Key<Double> {
        return doublePreferencesKey(prefName(name))
    }

    private val dataStore = context.novelReaderDataStore

    private fun encodeCustomThemes(themes: List<CustomReaderTheme>): String {
        return themes.joinToString("|") { "${it.name}~${it.backgroundColor},${it.textColor}" }
    }

    private fun decodeCustomThemes(value: String?): List<CustomReaderTheme> {
        if (value.isNullOrBlank()) return emptyList()
        return value.split("|")
            .mapNotNull { encoded ->
                val parts = encoded.split("~", limit = 2)
                if (parts.size != 2) return@mapNotNull null
                val colorParts = parts[1].split(",")
                val backgroundColor = colorParts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
                val textColor = colorParts.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
                CustomReaderTheme(name = parts[0], backgroundColor = backgroundColor, textColor = textColor)
            }
            .distinct()
    }

    private fun androidx.datastore.preferences.core.Preferences.getSafeDouble(key: androidx.datastore.preferences.core.Preferences.Key<Double>, default: Double): Double {
        return try {
            this[key] ?: default
        } catch (e: ClassCastException) {
            val intKey = androidx.datastore.preferences.core.intPreferencesKey(key.name)
            this[intKey]?.toDouble() ?: default
        }
    }

    private fun androidx.datastore.preferences.core.Preferences.getSafeInt(key: androidx.datastore.preferences.core.Preferences.Key<Int>, default: Int): Int {
        return try {
            this[key] ?: default
        } catch (e: ClassCastException) {
            val doubleKey = androidx.datastore.preferences.core.doublePreferencesKey(key.name)
            this[doubleKey]?.toInt() ?: default
        }
    }

    val theme: Flow<Theme> = dataStore.data.map { prefs ->
        Theme.valueOf(prefs[keys.THEME] ?: Theme.SYSTEM.name)
    }

    val systemLightSepia: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.SYSTEM_LIGHT_SEPIA] ?: false
    }


    val wallpaper = dataStore.data.map { prefs ->
        ReaderWallpaperStore.uriFor(context, prefs[keys.WALLPAPER])
    }
    val wallpaperName: Flow<String> = dataStore.data.map { prefs ->
        prefs[keys.WALLPAPER].orEmpty()
    }
    val wallpapers: Flow<List<String>> = dataStore.data.map { prefs ->
        resolveSavedWallpaperList(prefs[keys.WALLPAPERS], prefs[keys.WALLPAPER])
    }
    val wallpaperOpacity = dataStore.data.map { prefs ->
        (prefs[keys.WALLPAPER_OPACITY] ?: 30).coerceIn(0, 100)
    }

    suspend fun importWallpaper(uri: Uri): WallpaperImportResult {
        val result = ReaderWallpaperStore.import(context, namespace, uri)
        if (result !is WallpaperImportResult.Success) return result
        var stored = false
        var limitReached = false
        var cancellation: CancellationException? = null
        try {
            dataStore.edit { prefs ->
                val existing = resolveSavedWallpaperList(prefs[keys.WALLPAPERS], prefs[keys.WALLPAPER])
                if (result.fileName !in existing && existing.size >= MAX_SAVED_WALLPAPERS) {
                    limitReached = true
                    return@edit
                }
                val next = addSavedWallpaper(existing, result.fileName)
                prefs[keys.WALLPAPERS] = encodeWallpaperList(next)
                prefs[keys.WALLPAPER] = result.fileName
            }
            stored = !limitReached
        } catch (e: CancellationException) {
            cancellation = e
        } catch (_: Exception) {
            // The edit itself may have committed before the failure surfaced;
            // reconcile against the stored values before deleting anything.
        }
        withContext(NonCancellable) {
            if (!stored) {
                if (limitReached) {
                    // The newly imported file was never persisted; drop just it.
                    ReaderWallpaperStore.delete(context, result.fileName)
                } else {
                    val current = runCatching { dataStore.data.first() }
                    if (current.isSuccess) {
                        val prefs = current.getOrThrow()
                        val persisted = resolveSavedWallpaperList(
                            prefs[keys.WALLPAPERS],
                            prefs[keys.WALLPAPER],
                        ).contains(result.fileName)
                        if (persisted) {
                            stored = true
                        } else {
                            ReaderWallpaperStore.delete(context, result.fileName)
                        }
                    }
                }
            }
        }
        cancellation?.let { throw it }
        if (limitReached) return WallpaperImportResult.LimitReached
        return if (stored) result else WallpaperImportResult.Failed
    }

    suspend fun importWallpapers(uris: List<Uri>): WallpaperBatchImportResult {
        if (uris.isEmpty()) return WallpaperBatchImportResult()

        var tooLarge = 0
        var invalid = 0
        var limitReached = 0
        var failed = 0
        val importedNames = mutableListOf<String>()

        val remainingSlots: Int? = try {
            val prefs = dataStore.data.first()
            val savedCount = resolveSavedWallpaperList(prefs[keys.WALLPAPERS], prefs[keys.WALLPAPER]).size
            (MAX_SAVED_WALLPAPERS - savedCount).coerceAtLeast(0)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Fall back safely and let the atomic edit enforce the limit.
            null
        }

        try {
            for (uri in uris) {
                if (remainingSlots != null && importedNames.size >= remainingSlots) {
                    limitReached++
                    continue
                }
                val result = try {
                    ReaderWallpaperStore.import(context, namespace, uri)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    WallpaperImportResult.Failed
                }
                when (result) {
                    is WallpaperImportResult.Success -> importedNames += result.fileName
                    WallpaperImportResult.TooLarge -> tooLarge++
                    WallpaperImportResult.InvalidImage -> invalid++
                    WallpaperImportResult.LimitReached -> limitReached++
                    WallpaperImportResult.Failed -> failed++
                }
            }
        } catch (e: CancellationException) {
            // Copies completed before cancellation have not been persisted yet.
            withContext(NonCancellable) {
                importedNames.forEach { ReaderWallpaperStore.delete(context, it) }
            }
            throw e
        }

        if (importedNames.isEmpty()) {
            return WallpaperBatchImportResult(
                tooLargeCount = tooLarge,
                invalidCount = invalid,
                limitReachedCount = limitReached,
                failureCount = failed,
            )
        }

        var acceptedNames: List<String> = emptyList()
        var rejectedCount = 0
        var persisted = false
        var cancellation: CancellationException? = null
        try {
            dataStore.edit { prefs ->
                val existing = resolveSavedWallpaperList(prefs[keys.WALLPAPERS], prefs[keys.WALLPAPER])
                var next = existing
                val accepted = mutableListOf<String>()
                var rejected = 0
                for (fileName in importedNames) {
                    val updated = addSavedWallpaper(next, fileName)
                    if (updated.size == next.size) {
                        rejected++
                    } else {
                        next = updated
                        accepted += fileName
                    }
                }
                prefs[keys.WALLPAPERS] = encodeWallpaperList(next)
                if (accepted.isNotEmpty()) {
                    prefs[keys.WALLPAPER] = accepted.last()
                }
                acceptedNames = accepted
                rejectedCount = rejected
            }
            persisted = true
        } catch (e: CancellationException) {
            cancellation = e
        } catch (_: Exception) {
            // The edit itself may have committed before the failure surfaced;
            // reconcile against storage below before deleting anything.
        }

        var importedCount = 0
        withContext(NonCancellable) {
            if (persisted) {
                importedCount = acceptedNames.size
                limitReached += rejectedCount
                val persistedNames = acceptedNames.toHashSet()
                importedNames.forEach { fileName ->
                    if (fileName !in persistedNames) {
                        ReaderWallpaperStore.delete(context, fileName)
                    }
                }
            } else {
                val current = runCatching { dataStore.data.first() }
                if (current.isSuccess) {
                    val prefs = current.getOrThrow()
                    val saved = resolveSavedWallpaperList(
                        prefs[keys.WALLPAPERS],
                        prefs[keys.WALLPAPER],
                    ).toHashSet()
                    val persistedNames = importedNames.filter { it in saved }.toHashSet()
                    if (persistedNames.isNotEmpty()) {
                        importedCount = persistedNames.size
                        val unpersistedNames = importedNames.filter { it !in persistedNames }
                        val acceptedSet = acceptedNames.toHashSet()
                        val rejectedUnpersisted = if (acceptedNames.isNotEmpty()) {
                            unpersistedNames.count { it !in acceptedSet }.coerceAtMost(rejectedCount)
                        } else {
                            0
                        }
                        limitReached += rejectedUnpersisted
                        failed += unpersistedNames.size - rejectedUnpersisted
                        unpersistedNames.forEach { fileName ->
                            ReaderWallpaperStore.delete(context, fileName)
                        }
                    } else if (acceptedNames.isEmpty() && rejectedCount == importedNames.size) {
                        // Every new copy hit the saved-wallpaper limit.
                        limitReached += rejectedCount
                        importedNames.forEach { ReaderWallpaperStore.delete(context, it) }
                    } else {
                        // The edit did not commit; none of the new copies are referenced.
                        failed += importedNames.size
                        importedNames.forEach { ReaderWallpaperStore.delete(context, it) }
                    }
                } else {
                    // Cannot tell whether the edit committed; leave files in place
                    // rather than risk deleting a saved wallpaper.
                    failed += importedNames.size
                }
            }
        }

        cancellation?.let { throw it }
        return WallpaperBatchImportResult(
            importedCount = importedCount,
            tooLargeCount = tooLarge,
            invalidCount = invalid,
            limitReachedCount = limitReached,
            failureCount = failed,
        )
    }

    suspend fun setActiveWallpaper(fileName: String) {
        val selected = fileName.trim()
        dataStore.edit { prefs ->
            val existing = resolveSavedWallpaperList(prefs[keys.WALLPAPERS], prefs[keys.WALLPAPER])
            if (selected.isNotEmpty() && selected !in existing) return@edit
            prefs[keys.WALLPAPERS] = encodeWallpaperList(existing)
            prefs[keys.WALLPAPER] = selected
        }
    }

    suspend fun removeWallpaper(fileName: String) {
        if (fileName.isBlank()) return
        var removed = false
        var failure: Exception? = null
        var cancellation: CancellationException? = null
        try {
            dataStore.edit { prefs ->
                val state = applyWallpaperRemoval(prefs[keys.WALLPAPERS], prefs[keys.WALLPAPER], fileName)
                prefs[keys.WALLPAPERS] = encodeWallpaperList(state.names)
                prefs[keys.WALLPAPER] = state.active
            }
            removed = true
        } catch (e: CancellationException) {
            cancellation = e
        } catch (e: Exception) {
            // Check whether the edit still committed before cleaning up.
            failure = e
        }
        withContext(NonCancellable) {
            if (!removed) {
                val current = runCatching { dataStore.data.first() }
                if (current.isSuccess) {
                    val prefs = current.getOrThrow()
                    val names = resolveSavedWallpaperList(prefs[keys.WALLPAPERS], prefs[keys.WALLPAPER])
                    removed = fileName !in names && prefs[keys.WALLPAPER] != fileName
                }
            }
            if (removed) {
                ReaderWallpaperStore.delete(context, fileName)
            }
        }
        cancellation?.let { throw it }
        if (!removed) throw failure ?: IllegalStateException("Failed to remove wallpaper")
    }

    suspend fun setWallpaperOpacity(percent: Int) {
        dataStore.edit { it[keys.WALLPAPER_OPACITY] = percent.coerceIn(0, 100) }
    }

    val customBackgroundColor: Flow<Int> = dataStore.data.map { prefs ->
        prefs[keys.CUSTOM_BACKGROUND_COLOR] ?: 0xFFF2E2C9.toInt()
    }

    val customTextColor: Flow<Int> = dataStore.data.map { prefs ->
        prefs[keys.CUSTOM_TEXT_COLOR] ?: Color.BLACK
    }

    val customThemes: Flow<List<CustomReaderTheme>> = dataStore.data.map { prefs ->
        decodeCustomThemes(prefs[keys.customThemes])
    }


    val verticalWriting: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.VERTICAL_WRITING] ?: true
    }

    /**
     * Per-novel writing direction. Key is namespace-free on purpose so
     * every settings profile resolves the same novel identically. Null =
     * never set (first open infers from language, then stores).
     */
    fun verticalWritingFor(novelKey: String): Flow<Boolean?> =
        dataStore.data.map { prefs ->
            prefs[booleanPreferencesKey("vertical_writing_novel_$novelKey")]
        }

    suspend fun setVerticalWritingFor(novelKey: String, value: Boolean) {
        dataStore.edit { prefs ->
            prefs[booleanPreferencesKey("vertical_writing_novel_$novelKey")] = value
        }
    }

    val rtlReading: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.RTL_READING] ?: false
    }

    fun rtlReadingFor(novelKey: String): Flow<Boolean?> =
        dataStore.data.map { prefs ->
            prefs[booleanPreferencesKey("rtl_reading_novel_$novelKey")]
        }

    suspend fun setRtlReadingFor(novelKey: String, value: Boolean) {
        dataStore.edit { prefs ->
            prefs[booleanPreferencesKey("rtl_reading_novel_$novelKey")] = value
        }
    }

    val selectedFont: Flow<String> = dataStore.data.map { prefs ->
        prefs[keys.SELECTED_FONT] ?: "System"
    }

    val fontSize: Flow<Double> = dataStore.data.map { prefs ->
        prefs.getSafeDouble(keys.FONT_SIZE, 18.0)
    }

    val readerHideFurigana: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.READER_HIDE_FURIGANA] ?: false
    }

    val continuousMode: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.CONTINUOUS_MODE] ?: false
    }

    /** Native EPUB engine instead of the WebView (text chapters only). */

    val chapterSwipeDistance: Flow<Int> = dataStore.data.map { prefs ->
        prefs.getSafeInt(keys.CHAPTER_SWIPE_DISTANCE, 96)
    }

    val chapterTapZones: Flow<Int> = dataStore.data.map { prefs ->
        prefs.getSafeInt(keys.CHAPTER_TAP_ZONES, 20)
    }

    val tapHudZone: Flow<NovelTapHudZone> = dataStore.data.map { prefs ->
        runCatching { NovelTapHudZone.valueOf(prefs[keys.TAP_HUD_ZONE] ?: NovelTapHudZone.EDGES.name) }
            .getOrDefault(NovelTapHudZone.EDGES)
    }

    val invertTapZones: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.INVERT_TAP_ZONES] ?: false
    }

    val showPageNumber: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.SHOW_PAGE_NUMBER] ?: true
    }

    val progressFormat: Flow<NovelProgressFormat> = dataStore.data.map { prefs ->
        runCatching { NovelProgressFormat.valueOf(prefs[keys.PROGRESS_FORMAT] ?: NovelProgressFormat.PAGES.name) }
            .getOrDefault(NovelProgressFormat.PAGES)
    }

    val showProgressPercentage: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.SHOW_PROGRESS_PERCENTAGE] ?: false
    }

    val showProgressSpeed: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.SHOW_PROGRESS_SPEED] ?: false
    }

    val showProgressTimeLeft: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.SHOW_PROGRESS_TIME_LEFT] ?: false
    }

    val chapterCacheSizeMb: Flow<Int> = dataStore.data.map { prefs ->
        prefs.getSafeInt(keys.CHAPTER_CACHE_SIZE_MB, 100)
    }

    val horizontalPadding: Flow<Double> = dataStore.data.map { prefs ->
        prefs.getSafeDouble(keys.HORIZONTAL_PADDING, 10.0)
    }

    val verticalPadding: Flow<Double> = dataStore.data.map { prefs ->
        prefs.getSafeDouble(keys.VERTICAL_PADDING, 10.0)
    }

    val avoidPageBreak: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.AVOID_PAGE_BREAK] ?: true
    }

    val justifyText: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.JUSTIFY_TEXT] ?: false
    }

    val layoutAdvanced: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.LAYOUT_ADVANCED] ?: false
    }

    val lineHeight: Flow<Double> = dataStore.data.map { prefs ->
        prefs.getSafeDouble(keys.LINE_HEIGHT, 1.6)
    }

    val characterSpacing: Flow<Double> = dataStore.data.map { prefs ->
        prefs.getSafeDouble(keys.CHARACTER_SPACING, 0.0)
    }

    val paragraphSpacing: Flow<Double> = dataStore.data.map { prefs ->
        prefs.getSafeDouble(keys.PARAGRAPH_SPACING, 0.0)
    }






    val statisticsAutostartMode: Flow<StatisticsAutostartMode> = dataStore.data.map { prefs ->
        StatisticsAutostartMode.valueOf(prefs[keys.STATISTICS_AUTOSTART_MODE] ?: StatisticsAutostartMode.OFF.name)
    }



    val popupWidth: Flow<Int> = dataStore.data.map { prefs ->
        prefs.getSafeInt(keys.POPUP_WIDTH, 300)
    }

    val popupHeight: Flow<Int> = dataStore.data.map { prefs ->
        prefs.getSafeInt(keys.POPUP_HEIGHT, 200)
    }


    val popupSwipeToDismiss: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.POPUP_SWIPE_TO_DISMISS] ?: true
    }

    val popupSwipeThreshold: Flow<Int> = dataStore.data.map { prefs ->
        prefs.getSafeInt(keys.POPUP_SWIPE_THRESHOLD, 50)
    }

    val maxResults: Flow<Int> = dataStore.data.map { prefs ->
        prefs.getSafeInt(keys.MAX_RESULTS, 10)
    }


    val keepScreenOn: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.KEEP_SCREEN_ON] ?: false
    }

    val einkRefreshOnPageTurn: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.EINK_REFRESH_ON_PAGE_TURN] ?: false
    }

    val einkRefreshOnScroll: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keys.EINK_REFRESH_ON_SCROLL] ?: false
    }

    val einkRefreshDurationMillis: Flow<Int> = dataStore.data.map { prefs ->
        prefs.getSafeInt(keys.EINK_REFRESH_DURATION_MILLIS, 100)
    }

    val einkRefreshDelayMillis: Flow<Int> = dataStore.data.map { prefs ->
        prefs.getSafeInt(keys.EINK_REFRESH_DELAY_MILLIS, 0)
    }

    val einkRefreshPageInterval: Flow<Int> = dataStore.data.map { prefs ->
        prefs.getSafeInt(keys.EINK_REFRESH_PAGE_INTERVAL, 1)
    }

    val einkRefreshColor: Flow<String> = dataStore.data.map { prefs ->
        prefs[keys.EINK_REFRESH_COLOR] ?: "BLACK"
    }

    suspend fun setTheme(value: Theme) {
        dataStore.edit { prefs ->
            prefs[keys.THEME] = value.name
        }
    }

    suspend fun setSystemLightSepia(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.SYSTEM_LIGHT_SEPIA] = value
        }
    }


    suspend fun setCustomBackgroundColor(value: Int) {
        dataStore.edit { prefs ->
            prefs[keys.CUSTOM_BACKGROUND_COLOR] = value
        }
    }

    suspend fun setCustomTextColor(value: Int) {
        dataStore.edit { prefs ->
            prefs[keys.CUSTOM_TEXT_COLOR] = value
        }
    }

    suspend fun setCustomTheme(value: CustomReaderTheme) {
        dataStore.edit { prefs ->
            prefs[keys.CUSTOM_BACKGROUND_COLOR] = value.backgroundColor
            prefs[keys.CUSTOM_TEXT_COLOR] = value.textColor
            prefs[keys.THEME] = Theme.CUSTOM.name
        }
    }

    suspend fun addCustomTheme(value: CustomReaderTheme) {
        dataStore.edit { prefs ->
            val existing = decodeCustomThemes(prefs[keys.customThemes])
            val next = (existing + value).distinct().takeLast(MAX_CUSTOM_THEMES)
            prefs[keys.customThemes] = encodeCustomThemes(next)
            prefs[keys.CUSTOM_BACKGROUND_COLOR] = value.backgroundColor
            prefs[keys.CUSTOM_TEXT_COLOR] = value.textColor
            prefs[keys.THEME] = Theme.CUSTOM.name
        }
    }

    suspend fun deleteCustomTheme(value: CustomReaderTheme) {
        dataStore.edit { prefs ->
            val existing = decodeCustomThemes(prefs[keys.customThemes])
            val next = existing.filter { it != value }
            prefs[keys.customThemes] = encodeCustomThemes(next)
        }
    }

    suspend fun renameCustomTheme(old: CustomReaderTheme, newName: String) {
        dataStore.edit { prefs ->
            val existing = decodeCustomThemes(prefs[keys.customThemes])
            val next = existing.map {
                if (it == old) it.copy(name = newName) else it
            }
            prefs[keys.customThemes] = encodeCustomThemes(next)
        }
    }


    suspend fun setVerticalWriting(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.VERTICAL_WRITING] = value
        }
    }

    suspend fun setRtlReading(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.RTL_READING] = value
        }
    }

    suspend fun setSelectedFont(value: String) {
        dataStore.edit { prefs ->
            prefs[keys.SELECTED_FONT] = value
        }
    }

    suspend fun setFontSize(value: Double) {
        dataStore.edit { prefs ->
            prefs[keys.FONT_SIZE] = value
        }
    }

    suspend fun setReaderHideFurigana(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.READER_HIDE_FURIGANA] = value
        }
    }

    suspend fun setContinuousMode(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.CONTINUOUS_MODE] = value
        }
    }


    suspend fun setChapterSwipeDistance(value: Int) {
        dataStore.edit { prefs ->
            prefs[keys.CHAPTER_SWIPE_DISTANCE] = value
        }
    }

    suspend fun setChapterTapZones(value: Int) {
        dataStore.edit { prefs ->
            prefs[keys.CHAPTER_TAP_ZONES] = value
        }
    }

    suspend fun setTapHudZone(value: NovelTapHudZone) {
        dataStore.edit { prefs ->
            prefs[keys.TAP_HUD_ZONE] = value.name
        }
    }

    suspend fun setInvertTapZones(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.INVERT_TAP_ZONES] = value
        }
    }

    suspend fun setShowPageNumber(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.SHOW_PAGE_NUMBER] = value
        }
    }

    suspend fun setProgressFormat(value: NovelProgressFormat) {
        dataStore.edit { prefs ->
            prefs[keys.PROGRESS_FORMAT] = value.name
        }
    }

    suspend fun setShowProgressPercentage(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.SHOW_PROGRESS_PERCENTAGE] = value
        }
    }

    suspend fun setShowProgressSpeed(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.SHOW_PROGRESS_SPEED] = value
        }
    }

    suspend fun setShowProgressTimeLeft(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.SHOW_PROGRESS_TIME_LEFT] = value
        }
    }

    suspend fun setChapterCacheSizeMb(value: Int) {
        dataStore.edit { prefs ->
            prefs[keys.CHAPTER_CACHE_SIZE_MB] = value.coerceIn(10, 1000)
        }
    }

    suspend fun setHorizontalPadding(value: Double) {
        dataStore.edit { prefs ->
            prefs[keys.HORIZONTAL_PADDING] = value
        }
    }

    suspend fun setVerticalPadding(value: Double) {
        dataStore.edit { prefs ->
            prefs[keys.VERTICAL_PADDING] = value
        }
    }

    suspend fun setAvoidPageBreak(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.AVOID_PAGE_BREAK] = value
        }
    }

    suspend fun setJustifyText(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.JUSTIFY_TEXT] = value
        }
    }

    suspend fun setLayoutAdvanced(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.LAYOUT_ADVANCED] = value
        }
    }

    suspend fun setLineHeight(value: Double) {
        dataStore.edit { prefs ->
            prefs[keys.LINE_HEIGHT] = value
        }
    }

    suspend fun setCharacterSpacing(value: Double) {
        dataStore.edit { prefs ->
            prefs[keys.CHARACTER_SPACING] = value
        }
    }

    suspend fun setParagraphSpacing(value: Double) {
        dataStore.edit { prefs ->
            prefs[keys.PARAGRAPH_SPACING] = value
        }
    }






    suspend fun setStatisticsAutostartMode(value: StatisticsAutostartMode) {
        dataStore.edit { prefs ->
            prefs[keys.STATISTICS_AUTOSTART_MODE] = value.name
        }
    }



    suspend fun setPopupWidth(value: Int) {
        dataStore.edit { prefs ->
            prefs[keys.POPUP_WIDTH] = value
        }
    }

    suspend fun setPopupHeight(value: Int) {
        dataStore.edit { prefs ->
            prefs[keys.POPUP_HEIGHT] = value
        }
    }


    suspend fun setPopupSwipeToDismiss(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.POPUP_SWIPE_TO_DISMISS] = value
        }
    }

    suspend fun setPopupSwipeThreshold(value: Int) {
        dataStore.edit { prefs ->
            prefs[keys.POPUP_SWIPE_THRESHOLD] = value
        }
    }

    suspend fun setMaxResults(value: Int) {
        dataStore.edit { prefs ->
            prefs[keys.MAX_RESULTS] = value
        }
    }


    suspend fun setKeepScreenOn(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.KEEP_SCREEN_ON] = value
        }
    }

    suspend fun setEinkRefreshOnPageTurn(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.EINK_REFRESH_ON_PAGE_TURN] = value
        }
    }

    suspend fun setEinkRefreshOnScroll(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[keys.EINK_REFRESH_ON_SCROLL] = value
        }
    }

    suspend fun setEinkRefreshDurationMillis(value: Int) {
        dataStore.edit { prefs ->
            prefs[keys.EINK_REFRESH_DURATION_MILLIS] = value
        }
    }

    suspend fun setEinkRefreshDelayMillis(value: Int) {
        dataStore.edit { prefs ->
            prefs[keys.EINK_REFRESH_DELAY_MILLIS] = value
        }
    }

    suspend fun setEinkRefreshPageInterval(value: Int) {
        dataStore.edit { prefs ->
            prefs[keys.EINK_REFRESH_PAGE_INTERVAL] = value
        }
    }

    suspend fun setEinkRefreshColor(value: String) {
        dataStore.edit { prefs ->
            prefs[keys.EINK_REFRESH_COLOR] = value
        }
    }

    @Suppress("PropertyName", "ktlint:standard:property-naming")
    private inner class PreferencesKeys {
        val THEME = stringKey("theme")
        val SYSTEM_LIGHT_SEPIA = booleanKey("system_light_sepia")
        val WALLPAPER = stringKey("reader_wallpaper")
        val WALLPAPERS = stringKey("reader_wallpapers")
        val WALLPAPER_OPACITY = intKey("reader_wallpaper_opacity")
        val CUSTOM_BACKGROUND_COLOR = intKey("custom_background_color")
        val CUSTOM_TEXT_COLOR = intKey("custom_text_color")
        val customThemes = stringKey("custom_themes")
        val VERTICAL_WRITING = booleanKey("vertical_writing")
        val RTL_READING = booleanKey("rtl_reading")
        val SELECTED_FONT = stringKey("selected_font")
        val FONT_SIZE = doubleKey("font_size")
        val READER_HIDE_FURIGANA = booleanKey("reader_hide_furigana")
        val CONTINUOUS_MODE = booleanKey("continuous_mode")
        val CHAPTER_SWIPE_DISTANCE = intKey("chapter_swipe_distance")
        val CHAPTER_TAP_ZONES = intKey("chapter_tap_zones")
        val TAP_HUD_ZONE = stringKey("tap_hud_zone")
        val INVERT_TAP_ZONES = booleanKey("invert_tap_zones")
        val SHOW_PAGE_NUMBER = booleanKey("show_page_number")
        val PROGRESS_FORMAT = stringKey("progress_format")
        val SHOW_PROGRESS_PERCENTAGE = booleanKey("show_progress_percentage")
        val SHOW_PROGRESS_SPEED = booleanKey("show_progress_speed")
        val SHOW_PROGRESS_TIME_LEFT = booleanKey("show_progress_time_left")
        val HORIZONTAL_PADDING = doubleKey("horizontal_padding")
        val VERTICAL_PADDING = doubleKey("vertical_padding")
        val AVOID_PAGE_BREAK = booleanKey("avoid_page_break")
        val JUSTIFY_TEXT = booleanKey("justify_text")
        val LAYOUT_ADVANCED = booleanKey("layout_advanced")
        val LINE_HEIGHT = doubleKey("line_height")
        val CHARACTER_SPACING = doubleKey("character_spacing")
        val PARAGRAPH_SPACING = doubleKey("paragraph_spacing")
        val STATISTICS_AUTOSTART_MODE = stringKey("statistics_autostart_mode")
        val POPUP_WIDTH = intKey("popup_width")
        val POPUP_HEIGHT = intKey("popup_height")
        val POPUP_SWIPE_TO_DISMISS = booleanKey("popup_swipe_to_dismiss")
        val POPUP_SWIPE_THRESHOLD = intKey("popup_swipe_threshold")
        val MAX_RESULTS = intKey("max_results")
        val KEEP_SCREEN_ON = booleanKey("keep_screen_on")
        val EINK_REFRESH_ON_PAGE_TURN = booleanKey("eink_refresh_on_page_turn")
        val EINK_REFRESH_ON_SCROLL = booleanKey("eink_refresh_on_scroll")
        val EINK_REFRESH_DURATION_MILLIS = intKey("eink_refresh_duration_millis")
        val EINK_REFRESH_DELAY_MILLIS = intKey("eink_refresh_delay_millis")
        val EINK_REFRESH_PAGE_INTERVAL = intKey("eink_refresh_page_interval")
        val EINK_REFRESH_COLOR = stringKey("eink_refresh_color")
        val CHAPTER_CACHE_SIZE_MB = intKey("chapter_cache_size_mb")
    }

    private val keys = PreferencesKeys()
}

val Context.novelReaderSettings: NovelReaderSettings
    get() = NovelReaderSettings(this)
