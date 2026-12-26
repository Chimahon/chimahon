package chimahon.sync.drive

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

const val DRIVE_SYNC_SCHEMA_VERSION = 2

/**
 * Deterministic UUID for backfilling pre-existing categories on first v2 migration
 * so already-synced devices assign identical `sync_id` values without duplicating categories.
 */
fun deterministicCategorySyncId(domain: String, name: String): String {
    val normalized = "${domain.lowercase()}:${name.trim().lowercase()}"
    return UUID.nameUUIDFromBytes(normalized.toByteArray(StandardCharsets.UTF_8)).toString()
}

@Serializable
data class DriveDeltaPacket(
    @ProtoNumber(1) val schemaVersion: Int = DRIVE_SYNC_SCHEMA_VERSION,
    @ProtoNumber(2) val deviceId: String = "",
    @ProtoNumber(3) val seq: Long = 0L,
    @ProtoNumber(4) val createdAt: Long = 0L,
    @ProtoNumber(5) val isSnapshot: Boolean = false,
    // Manga
    @ProtoNumber(10) val mangaCategories: List<DriveCategoryOp> = emptyList(),
    @ProtoNumber(11) val mangaCategoryOrder: DriveCategoryOrderOp? = null,
    @ProtoNumber(12) val mangas: List<DriveMangaOp> = emptyList(),
    @ProtoNumber(13) val mangaCategoryLinks: List<DriveEntryCategoriesOp> = emptyList(),
    @ProtoNumber(14) val chapters: List<DriveChapterOp> = emptyList(),
    @ProtoNumber(15) val mangaHistory: List<DriveHistoryOp> = emptyList(),
    @ProtoNumber(16) val mangaTracks: List<DriveTrackOp> = emptyList(),
    @ProtoNumber(17) val mangaExcludedScanlators: List<DriveExcludedScanlatorsOp> = emptyList(),
    @ProtoNumber(18) val mergedMangas: List<DriveMergedEntryOp> = emptyList(),
    @ProtoNumber(19) val customMangaInfos: List<DriveCustomMangaInfoOp> = emptyList(),
    @ProtoNumber(20) val flatMetadatas: List<DriveFlatMetadataOp> = emptyList(),
    // Anime
    @ProtoNumber(30) val animeCategories: List<DriveCategoryOp> = emptyList(),
    @ProtoNumber(31) val animeCategoryOrder: DriveCategoryOrderOp? = null,
    @ProtoNumber(32) val animes: List<DriveAnimeOp> = emptyList(),
    @ProtoNumber(33) val animeCategoryLinks: List<DriveEntryCategoriesOp> = emptyList(),
    @ProtoNumber(34) val episodes: List<DriveEpisodeOp> = emptyList(),
    @ProtoNumber(35) val animeHistory: List<DriveHistoryOp> = emptyList(),
    @ProtoNumber(36) val animeTracks: List<DriveTrackOp> = emptyList(),
    @ProtoNumber(37) val animeExcludedScanlators: List<DriveExcludedScanlatorsOp> = emptyList(),
    @ProtoNumber(38) val mergedAnimes: List<DriveMergedEntryOp> = emptyList(),
    // Novels
    @ProtoNumber(50) val novelCategories: List<DriveCategoryOp> = emptyList(),
    @ProtoNumber(51) val novelCategoryOrder: DriveCategoryOrderOp? = null,
    @ProtoNumber(52) val novels: List<DriveNovelOp> = emptyList(),
    @ProtoNumber(53) val novelCategoryLinks: List<DriveEntryCategoriesOp> = emptyList(),
    @ProtoNumber(54) val novelChapters: List<DriveNovelChapterOp> = emptyList(),
    @ProtoNumber(55) val novelHighlights: List<DriveNovelHighlightOp> = emptyList(),
    @ProtoNumber(56) val novelStats: List<DriveNovelStatOp> = emptyList(),
    @ProtoNumber(57) val novelHistory: List<DriveHistoryOp> = emptyList(),
    // Global Chimahon stats (merged by date/key, never LWW)
    @ProtoNumber(70) val mangaStats: List<DriveMangaStatOp> = emptyList(),
    @ProtoNumber(71) val ankiStats: List<DriveAnkiStatOp> = emptyList(),
    @ProtoNumber(72) val animeStats: List<DriveAnimeStatOp> = emptyList(),
    // Anki/Dictionary profiles + cross-device-safe overrides + app/source preferences
    @ProtoNumber(80) val ankiProfiles: DriveAnkiProfilesOp? = null,
    @ProtoNumber(81) val profileOverrides: List<DriveProfileOverrideOp> = emptyList(),
    @ProtoNumber(82) val appPreferences: List<DrivePreferenceOp> = emptyList(),
    @ProtoNumber(83) val sourcePreferences: List<DriveSourcePreferencesOp> = emptyList(),
    // Ecosystem & auxiliary tables
    @ProtoNumber(90) val extensionStores: List<DriveExtensionStoreOp> = emptyList(),
    @ProtoNumber(91) val extensionRepos: List<DriveExtensionRepoOp> = emptyList(),
    @ProtoNumber(92) val savedSearches: List<DriveSavedSearchOp> = emptyList(),
    @ProtoNumber(93) val feeds: List<DriveFeedOp> = emptyList(),
    @ProtoNumber(94) val searchHistory: List<DriveSearchHistoryOp> = emptyList(),
    @ProtoNumber(95) val customButtons: List<DriveCustomButtonOp> = emptyList(),
) {
    fun isEmpty(): Boolean =
        mangaCategories.isEmpty() &&
            mangaCategoryOrder == null &&
            mangas.isEmpty() &&
            mangaCategoryLinks.isEmpty() &&
            chapters.isEmpty() &&
            mangaHistory.isEmpty() &&
            mangaTracks.isEmpty() &&
            mangaExcludedScanlators.isEmpty() &&
            mergedMangas.isEmpty() &&
            customMangaInfos.isEmpty() &&
            flatMetadatas.isEmpty() &&
            animeCategories.isEmpty() &&
            animeCategoryOrder == null &&
            animes.isEmpty() &&
            animeCategoryLinks.isEmpty() &&
            episodes.isEmpty() &&
            animeHistory.isEmpty() &&
            animeTracks.isEmpty() &&
            animeExcludedScanlators.isEmpty() &&
            mergedAnimes.isEmpty() &&
            novelCategories.isEmpty() &&
            novelCategoryOrder == null &&
            novels.isEmpty() &&
            novelCategoryLinks.isEmpty() &&
            novelChapters.isEmpty() &&
            novelHighlights.isEmpty() &&
            novelStats.isEmpty() &&
            novelHistory.isEmpty() &&
            mangaStats.isEmpty() &&
            ankiStats.isEmpty() &&
            animeStats.isEmpty() &&
            ankiProfiles == null &&
            profileOverrides.isEmpty() &&
            appPreferences.isEmpty() &&
            sourcePreferences.isEmpty() &&
            extensionStores.isEmpty() &&
            extensionRepos.isEmpty() &&
            savedSearches.isEmpty() &&
            feeds.isEmpty() &&
            searchHistory.isEmpty() &&
            customButtons.isEmpty()
}

@Serializable
data class DriveCategoryOp(
    @ProtoNumber(1) val syncId: String,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val flags: Long = 0L,
    @ProtoNumber(4) val hidden: Boolean = false,
    @ProtoNumber(5) val updatedAt: Long = 0L,
    @ProtoNumber(6) val deletedAt: Long? = null,
)

/**
 * Whole-set LWW ordering for categories.
 * Storing the ordered list of stable UUIDs makes order collisions mathematically impossible.
 */
@Serializable
data class DriveCategoryOrderOp(
    @ProtoNumber(1) val orderedSyncIds: List<String> = emptyList(),
    @ProtoNumber(2) val updatedAt: Long = 0L,
)

/**
 * Whole-set LWW category membership for a single manga/anime/novel entry.
 * Eliminates join-table tombstones and prevents ghost category moves.
 */
@Serializable
data class DriveEntryCategoriesOp(
    @ProtoNumber(1) val source: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val categorySyncIds: List<String> = emptyList(),
    @ProtoNumber(4) val updatedAt: Long = 0L,
)

@Serializable
data class DriveMangaOp(
    @ProtoNumber(1) val source: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val title: String = "",
    @ProtoNumber(4) val artist: String? = null,
    @ProtoNumber(5) val author: String? = null,
    @ProtoNumber(6) val description: String? = null,
    @ProtoNumber(7) val genre: String? = null,
    @ProtoNumber(8) val status: Long = 0L,
    @ProtoNumber(9) val thumbnailUrl: String? = null,
    @ProtoNumber(10) val favorite: Boolean = false,
    @ProtoNumber(11) val favoriteUpdatedAt: Long = 0L,
    @ProtoNumber(12) val dateAdded: Long = 0L,
    @ProtoNumber(13) val viewerFlags: Long = 0L,
    @ProtoNumber(14) val chapterFlags: Long = 0L,
    @ProtoNumber(15) val notes: String = "",
    @ProtoNumber(16) val memo: String? = null,
    @ProtoNumber(17) val updatedAt: Long = 0L,
)

@Serializable
data class DriveChapterOp(
    @ProtoNumber(1) val mangaSource: Long,
    @ProtoNumber(2) val mangaUrl: String,
    @ProtoNumber(3) val url: String,
    @ProtoNumber(4) val name: String = "",
    @ProtoNumber(5) val scanlator: String? = null,
    @ProtoNumber(6) val read: Boolean = false,
    @ProtoNumber(7) val bookmark: Boolean = false,
    @ProtoNumber(8) val lastPageRead: Long = 0L,
    @ProtoNumber(9) val chapterNumber: Float = -1f,
    @ProtoNumber(10) val sourceOrder: Long = 0L,
    @ProtoNumber(11) val dateFetch: Long = 0L,
    @ProtoNumber(12) val dateUpload: Long = 0L,
    @ProtoNumber(13) val memo: String? = null,
    @ProtoNumber(14) val updatedAt: Long = 0L,
)

@Serializable
data class DriveHistoryOp(
    @ProtoNumber(1) val parentSource: Long,
    @ProtoNumber(2) val parentUrl: String,
    @ProtoNumber(3) val itemUrl: String,
    @ProtoNumber(4) val lastRead: Long = 0L,
    @ProtoNumber(5) val timeRead: Long = 0L,
    @ProtoNumber(6) val updatedAt: Long = 0L,
)

@Serializable
data class DriveTrackOp(
    @ProtoNumber(1) val parentSource: Long,
    @ProtoNumber(2) val parentUrl: String,
    @ProtoNumber(3) val syncId: Long,
    @ProtoNumber(4) val remoteId: Long = 0L,
    @ProtoNumber(5) val libraryId: Long? = null,
    @ProtoNumber(6) val title: String = "",
    @ProtoNumber(7) val lastProgress: Double = 0.0,
    @ProtoNumber(8) val totalItems: Long = 0L,
    @ProtoNumber(9) val status: Long = 0L,
    @ProtoNumber(10) val score: Double = 0.0,
    @ProtoNumber(11) val remoteUrl: String = "",
    @ProtoNumber(12) val startDate: Long = 0L,
    @ProtoNumber(13) val finishDate: Long = 0L,
    @ProtoNumber(14) val privateTrack: Boolean = false,
    @ProtoNumber(15) val updatedAt: Long = 0L,
    @ProtoNumber(16) val deleted: Boolean = false,
)

@Serializable
data class DriveExcludedScanlatorsOp(
    @ProtoNumber(1) val source: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val scanlators: List<String> = emptyList(),
    @ProtoNumber(4) val updatedAt: Long = 0L,
)

@Serializable
data class DriveAnimeOp(
    @ProtoNumber(1) val source: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val title: String = "",
    @ProtoNumber(4) val artist: String? = null,
    @ProtoNumber(5) val author: String? = null,
    @ProtoNumber(6) val description: String? = null,
    @ProtoNumber(7) val genre: String? = null,
    @ProtoNumber(8) val status: Long = 0L,
    @ProtoNumber(9) val thumbnailUrl: String? = null,
    @ProtoNumber(10) val favorite: Boolean = false,
    @ProtoNumber(11) val favoriteUpdatedAt: Long = 0L,
    @ProtoNumber(12) val dateAdded: Long = 0L,
    @ProtoNumber(13) val viewerFlags: Long = 0L,
    @ProtoNumber(14) val episodeFlags: Long = 0L,
    @ProtoNumber(15) val fetchType: Long = 0L,
    @ProtoNumber(16) val parentSource: Long? = null,
    @ProtoNumber(17) val parentUrl: String? = null,
    @ProtoNumber(18) val seasonFlags: Long = 0L,
    @ProtoNumber(19) val seasonNumber: Double = -1.0,
    @ProtoNumber(20) val seasonSourceOrder: Long = 0L,
    @ProtoNumber(21) val updatedAt: Long = 0L,
)

@Serializable
data class DriveEpisodeOp(
    @ProtoNumber(1) val animeSource: Long,
    @ProtoNumber(2) val animeUrl: String,
    @ProtoNumber(3) val url: String,
    @ProtoNumber(4) val name: String = "",
    @ProtoNumber(5) val scanlator: String? = null,
    @ProtoNumber(6) val seen: Boolean = false,
    @ProtoNumber(7) val bookmark: Boolean = false,
    @ProtoNumber(8) val fillermark: Boolean = false,
    @ProtoNumber(9) val lastSecondSeen: Long = 0L,
    @ProtoNumber(10) val totalSeconds: Long = 0L,
    @ProtoNumber(11) val episodeNumber: Float = -1f,
    @ProtoNumber(12) val sourceOrder: Long = 0L,
    @ProtoNumber(13) val dateFetch: Long = 0L,
    @ProtoNumber(14) val dateUpload: Long = 0L,
    @ProtoNumber(15) val updatedAt: Long = 0L,
)

@Serializable
data class DriveNovelOp(
    @ProtoNumber(1) val source: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val title: String = "",
    @ProtoNumber(4) val author: String? = null,
    @ProtoNumber(5) val description: String? = null,
    @ProtoNumber(6) val thumbnailUrl: String? = null,
    @ProtoNumber(7) val favorite: Boolean = false,
    @ProtoNumber(8) val favoriteUpdatedAt: Long = 0L,
    @ProtoNumber(9) val notes: String = "",
    @ProtoNumber(10) val chapterSortMode: Long = 0L,
    @ProtoNumber(11) val chapterSortDescending: Boolean = false,
    @ProtoNumber(12) val isLocal: Boolean = false,
    @ProtoNumber(13) val updatedAt: Long = 0L,
    @ProtoNumber(14) val localFolder: String? = null,
    @ProtoNumber(15) val lang: String? = null,
    @ProtoNumber(16) val artist: String? = null,
    @ProtoNumber(17) val genre: String? = null,
    @ProtoNumber(18) val status: Long = 0L,
    @ProtoNumber(19) val dateAdded: Long = 0L,
    @ProtoNumber(20) val totalChapters: Long = 0L,
)

@Serializable
data class DriveNovelChapterOp(
    @ProtoNumber(1) val novelSource: Long,
    @ProtoNumber(2) val novelUrl: String,
    @ProtoNumber(3) val url: String,
    @ProtoNumber(4) val name: String = "",
    @ProtoNumber(5) val read: Boolean = false,
    @ProtoNumber(6) val bookmark: Boolean = false,
    @ProtoNumber(7) val lastPageRead: Long = 0L,
    @ProtoNumber(8) val progress: Double = 0.0,
    @ProtoNumber(9) val chapterNumber: Float = -1f,
    @ProtoNumber(10) val sourceOrder: Long = 0L,
    @ProtoNumber(11) val updatedAt: Long = 0L,
    @ProtoNumber(12) val spineIndex: Long = 0L,
    @ProtoNumber(13) val totalCharacters: Long = 0L,
)

@Serializable
data class DriveNovelHighlightOp(
    @ProtoNumber(1) val novelSource: Long,
    @ProtoNumber(2) val novelUrl: String,
    @ProtoNumber(3) val chapterUrl: String,
    @ProtoNumber(4) val spine: Long = 0L,
    @ProtoNumber(5) val begin: Long = 0L,
    @ProtoNumber(6) val end: Long = 0L,
    @ProtoNumber(7) val text: String = "",
    @ProtoNumber(8) val color: Long = -16733441L,
    @ProtoNumber(9) val createdAt: Long = 0L,
    @ProtoNumber(10) val updatedAt: Long = 0L,
    @ProtoNumber(11) val deleted: Boolean = false,
)

@Serializable
data class DriveNovelStatOp(
    @ProtoNumber(1) val novelSource: Long,
    @ProtoNumber(2) val novelUrl: String,
    @ProtoNumber(3) val dateKey: String,
    @ProtoNumber(4) val charactersRead: Long = 0L,
    @ProtoNumber(5) val readingTime: Long = 0L,
    @ProtoNumber(6) val completedBook: Boolean = false,
)

@Serializable
data class DriveMangaStatOp(
    @ProtoNumber(1) val dateKey: String,
    @ProtoNumber(2) val charactersRead: Int = 0,
    @ProtoNumber(3) val readingTime: Long = 0L,
    @ProtoNumber(4) val mangaId: Long = 0L,
    @ProtoNumber(5) val mangaSource: Long? = null,
    @ProtoNumber(6) val mangaUrl: String? = null,
)

@Serializable
data class DriveAnkiStatOp(
    @ProtoNumber(1) val dateKey: String,
    @ProtoNumber(2) val mangaCards: Int = 0,
    @ProtoNumber(3) val novelCards: Int = 0,
    @ProtoNumber(4) val animeCards: Int = 0,
    @ProtoNumber(5) val profileId: String = "",
    @ProtoNumber(6) val titleId: String? = null,
    @ProtoNumber(7) val titleSource: Long? = null,
    @ProtoNumber(8) val titleUrl: String? = null,
    @ProtoNumber(9) val titleDomain: String? = null,
)

@Serializable
data class DriveAnimeStatOp(
    @ProtoNumber(1) val dateKey: String,
    @ProtoNumber(2) val watchTime: Long = 0L,
    @ProtoNumber(3) val animeId: Long = 0L,
    @ProtoNumber(4) val animeSource: Long? = null,
    @ProtoNumber(5) val animeUrl: String? = null,
)

/**
 * Atomic whole-set LWW snapshot of Anki/Dictionary profiles (`pref_anki_profiles` + `pref_active_profile_id`).
 * Syncing both together prevents torn state where activeProfileId points to a missing profile.
 */
@Serializable
data class DriveAnkiProfilesOp(
    @ProtoNumber(1) val profilesJson: String = "[]",
    @ProtoNumber(2) val activeProfileId: String = "",
    @ProtoNumber(3) val updatedAt: Long = 0L,
)

/**
 * Cross-device-safe per-title / per-source Anki/Dictionary profile override.
 * Resolves local manga/anime DB _id to stable (source, url) on the wire so overrides
 * never break across devices with different auto-increment IDs.
 * Empty [profileId] clears the override (tombstone).
 */
@Serializable
data class DriveProfileOverrideOp(
    @ProtoNumber(1) val kind: String, // "manga" | "anime" | "novel" | "source"
    @ProtoNumber(2) val source: Long = 0L,
    @ProtoNumber(3) val url: String = "",
    @ProtoNumber(4) val profileId: String = "",
    @ProtoNumber(5) val updatedAt: Long = 0L,
)

@Serializable
data class DrivePreferenceOp(
    @ProtoNumber(1) val key: String,
    @ProtoNumber(2) val type: String = "", // "int" | "long" | "float" | "string" | "bool" | "string_set"
    @ProtoNumber(3) val value: String = "",
    @ProtoNumber(4) val stringSet: List<String> = emptyList(),
    @ProtoNumber(5) val deleted: Boolean = false,
    @ProtoNumber(6) val updatedAt: Long = 0L,
)

@Serializable
data class DriveSourcePreferencesOp(
    @ProtoNumber(1) val sourceKey: String,
    @ProtoNumber(2) val prefs: List<DrivePreferenceOp> = emptyList(),
    @ProtoNumber(3) val updatedAt: Long = 0L,
)

@Serializable
data class DriveExtensionStoreOp(
    @ProtoNumber(1) val indexUrl: String,
    @ProtoNumber(2) val name: String = "",
    @ProtoNumber(3) val badgeLabel: String = "",
    @ProtoNumber(4) val signingKey: String = "",
    @ProtoNumber(5) val contactWebsite: String = "",
    @ProtoNumber(6) val contactDiscord: String? = null,
    @ProtoNumber(7) val isLegacy: Boolean = false,
    @ProtoNumber(8) val extensionListUrl: String? = null,
    @ProtoNumber(9) val deleted: Boolean = false,
    @ProtoNumber(10) val updatedAt: Long = 0L,
)

@Serializable
data class DriveExtensionRepoOp(
    @ProtoNumber(1) val domain: String, // "anime" | "novel"
    @ProtoNumber(2) val baseUrl: String,
    @ProtoNumber(3) val name: String = "",
    @ProtoNumber(4) val shortName: String? = null,
    @ProtoNumber(5) val website: String = "",
    @ProtoNumber(6) val signingKeyFingerprint: String = "",
    @ProtoNumber(7) val deleted: Boolean = false,
    @ProtoNumber(8) val updatedAt: Long = 0L,
)

@Serializable
data class DriveSavedSearchOp(
    @ProtoNumber(1) val domain: String, // "manga" | "anime"
    @ProtoNumber(2) val source: Long,
    @ProtoNumber(3) val name: String,
    @ProtoNumber(4) val query: String? = null,
    @ProtoNumber(5) val filtersJson: String? = null,
    @ProtoNumber(6) val deleted: Boolean = false,
    @ProtoNumber(7) val updatedAt: Long = 0L,
)

@Serializable
data class DriveFeedOp(
    @ProtoNumber(1) val domain: String, // "manga" | "anime"
    @ProtoNumber(2) val source: Long,
    @ProtoNumber(3) val savedSearchName: String? = null,
    @ProtoNumber(4) val global: Boolean = true,
    @ProtoNumber(5) val feedOrder: Long = 0L,
    @ProtoNumber(6) val deleted: Boolean = false,
    @ProtoNumber(7) val updatedAt: Long = 0L,
)

@Serializable
data class DriveSearchHistoryOp(
    @ProtoNumber(1) val scope: String,
    @ProtoNumber(2) val query: String,
    @ProtoNumber(3) val lastSearchedAt: Long = 0L,
)

@Serializable
data class DriveCustomButtonOp(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(2) val isFavorite: Boolean = false,
    @ProtoNumber(3) val sortIndex: Long = 0L,
    @ProtoNumber(4) val content: String = "",
    @ProtoNumber(5) val longPressContent: String = "",
    @ProtoNumber(6) val onStartup: String = "",
    @ProtoNumber(7) val deleted: Boolean = false,
    @ProtoNumber(8) val updatedAt: Long = 0L,
)


@Serializable
data class DriveMergedReference(
    @ProtoNumber(1) val isInfo: Boolean = false,
    @ProtoNumber(2) val getUpdates: Boolean = true,
    @ProtoNumber(3) val sortMode: Int = 0,
    @ProtoNumber(4) val priority: Int = 0,
    @ProtoNumber(5) val download: Boolean = true,
    @ProtoNumber(6) val entrySource: Long = 0L,
    @ProtoNumber(7) val entryUrl: String = "",
)

@Serializable
data class DriveMergedEntryOp(
    @ProtoNumber(1) val mergeSource: Long,
    @ProtoNumber(2) val mergeUrl: String,
    @ProtoNumber(3) val references: List<DriveMergedReference> = emptyList(),
    @ProtoNumber(4) val updatedAt: Long = 0L,
    @ProtoNumber(5) val deleted: Boolean = false,
)

@Serializable
data class DriveCustomMangaInfoOp(
    @ProtoNumber(1) val mangaSource: Long,
    @ProtoNumber(2) val mangaUrl: String,
    @ProtoNumber(3) val title: String? = null,
    @ProtoNumber(4) val author: String? = null,
    @ProtoNumber(5) val artist: String? = null,
    @ProtoNumber(6) val thumbnailUrl: String? = null,
    @ProtoNumber(7) val description: String? = null,
    @ProtoNumber(8) val genre: List<String>? = null,
    @ProtoNumber(9) val status: Long? = null,
    @ProtoNumber(10) val updatedAt: Long = 0L,
    @ProtoNumber(11) val deleted: Boolean = false,
)

@Serializable
data class DriveSearchTag(
    @ProtoNumber(1) val namespace: String? = null,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val type: Int = 0,
)

@Serializable
data class DriveSearchTitle(
    @ProtoNumber(1) val title: String,
    @ProtoNumber(2) val type: Int = 0,
)

@Serializable
data class DriveFlatMetadataOp(
    @ProtoNumber(1) val mangaSource: Long,
    @ProtoNumber(2) val mangaUrl: String,
    @ProtoNumber(3) val uploader: String? = null,
    @ProtoNumber(4) val extra: String = "",
    @ProtoNumber(5) val indexedExtra: String? = null,
    @ProtoNumber(6) val extraVersion: Int = 0,
    @ProtoNumber(7) val tags: List<DriveSearchTag> = emptyList(),
    @ProtoNumber(8) val titles: List<DriveSearchTitle> = emptyList(),
    @ProtoNumber(9) val updatedAt: Long = 0L,
    @ProtoNumber(10) val deleted: Boolean = false,
)

object DriveSyncCodec {
    fun encode(packet: DriveDeltaPacket, protoBuf: ProtoBuf = ProtoBuf): ByteArray {
        val raw = protoBuf.encodeToByteArray(DriveDeltaPacket.serializer(), packet)
        return ByteArrayOutputStream().use { baos ->
            GZIPOutputStream(baos).use { gzip -> gzip.write(raw) }
            baos.toByteArray()
        }
    }

    fun decode(gzippedBytes: ByteArray, protoBuf: ProtoBuf = ProtoBuf): DriveDeltaPacket {
        val raw = GZIPInputStream(ByteArrayInputStream(gzippedBytes)).use { it.readBytes() }
        return protoBuf.decodeFromByteArray(DriveDeltaPacket.serializer(), raw)
    }
}
