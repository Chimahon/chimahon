package eu.kanade.presentation.util

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import dev.chrisbanes.haze.HazeState
import chimahon.novel.download.NovelDownloadManager
import chimahon.novel.ui.detail.NovelChapterItem
import chimahon.novel.ui.detail.NovelDetailScreenModel
import chimahon.novel.ui.detail.NovelDetailState
import eu.kanade.presentation.entries.DownloadAction as EntryDownloadAction
import eu.kanade.presentation.entries.anime.components.EpisodeDownloadAction
import eu.kanade.presentation.manga.DownloadAction
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.tachiyomi.sourcenovel.NovelSource
import eu.kanade.tachiyomi.ui.entries.anime.AnimeScreenModel
import eu.kanade.tachiyomi.ui.entries.anime.EpisodeList
import eu.kanade.tachiyomi.ui.manga.ChapterList
import eu.kanade.tachiyomi.ui.manga.MangaScreenModel
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.entries.anime.model.AnimeCover
import tachiyomi.domain.entries.anime.model.SeasonAnime
import tachiyomi.domain.episode.model.Episode
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import java.time.Instant

typealias MangaScreenRenderer = @Composable (MangaScreenParams) -> Unit
typealias AnimeScreenRenderer = @Composable (AnimeScreenParams) -> Unit
typealias NovelDetailScreenRenderer = @Composable (NovelDetailScreenParams) -> Unit

/**
 * Full parameter bundle forwarded from [eu.kanade.presentation.manga.MangaScreen]
 * to an optional desktop layout override without duplicating controller or dialog logic.
 */
@Immutable
class MangaScreenParams(
    val state: MangaScreenModel.State.Success,
    val snackbarHostState: SnackbarHostState,
    val nextUpdate: Instant?,
    val chapterSwipeStartAction: LibraryPreferences.ChapterSwipeAction,
    val chapterSwipeEndAction: LibraryPreferences.ChapterSwipeAction,
    val navigateUp: () -> Unit,
    val onChapterClicked: (Chapter) -> Unit,
    val onDownloadChapter: ((List<ChapterList.Item>, ChapterDownloadAction) -> Unit)?,
    val onAddToLibraryClicked: () -> Unit,
    val onWebViewClicked: (() -> Unit)?,
    val onWebViewLongClicked: (() -> Unit)?,
    val onTrackingClicked: () -> Unit,
    val onTagSearch: (String) -> Unit,
    val onCopyTagToClipboard: (String) -> Unit,
    val onFilterButtonClicked: () -> Unit,
    val onRefresh: () -> Unit,
    val onContinueReading: () -> Unit,
    val onSearch: (query: String, global: Boolean) -> Unit,
    val onCoverClicked: () -> Unit,
    val onShareClicked: (() -> Unit)?,
    val onDownloadActionClicked: ((DownloadAction) -> Unit)?,
    val onEditCategoryClicked: (() -> Unit)?,
    val onEditFetchIntervalClicked: (() -> Unit)?,
    val onMigrateClicked: (() -> Unit)?,
    val onEditNotesClicked: () -> Unit,
    val onMetadataViewerClicked: () -> Unit,
    val onEditInfoClicked: () -> Unit,
    val onRecommendClicked: () -> Unit,
    val onMergedSettingsClicked: () -> Unit,
    val onMergeClicked: () -> Unit,
    val onMergeWithAnotherClicked: () -> Unit,
    val onOpenPagePreview: (Int) -> Unit,
    val onMorePreviewsClicked: () -> Unit,
    val previewsRowCount: Int,
    val onMultiBookmarkClicked: (List<Chapter>, bookmarked: Boolean) -> Unit,
    val onMultiMarkAsReadClicked: (List<Chapter>, markAsRead: Boolean) -> Unit,
    val onMarkPreviousAsReadClicked: (Chapter) -> Unit,
    val onMultiDeleteClicked: (List<Chapter>) -> Unit,
    val onChapterSwipe: (ChapterList.Item, LibraryPreferences.ChapterSwipeAction) -> Unit,
    val onChapterSelected: (ChapterList.Item, Boolean, Boolean) -> Unit,
    val onAllChapterSelected: (Boolean) -> Unit,
    val onInvertSelection: () -> Unit,
    val getMangaState: @Composable (Manga) -> State<Manga>,
    val onClickSourceSettingsClicked: (() -> Unit)?,
    val onClearManga: () -> Unit,
    val onClearOcrCache: (() -> Unit)?,
    val onOpenMangaFolder: (() -> Unit)?,
    val onRelatedMangasScreenClick: () -> Unit,
    val onRelatedMangaClick: (Manga) -> Unit,
    val onRelatedMangaLongClick: (Manga) -> Unit,
    val librarySearch: (query: String) -> Unit,
    val onSourceClick: () -> Unit,
    val onCoverLoaded: (MangaCover) -> Unit,
    val coverRatio: MutableFloatState,
    val onPaletteScreenClick: () -> Unit,
    val hazeState: HazeState,
    val onClickDictionaryProfile: (() -> Unit)?,
    val onClickPreOcr: (() -> Unit)?,
    val onOcrChapters: ((List<ChapterList.Item>) -> Unit)?,
    val onExportMokuro: ((ChapterList.Item) -> Unit)?,
    val onClickMangaStats: (() -> Unit)?,
)

@Immutable
class AnimeScreenParams(
    val state: AnimeScreenModel.State.Success,
    val snackbarHostState: SnackbarHostState,
    val nextUpdate: Instant?,
    val showNextEpisodeAirTime: Boolean,
    val alwaysUseExternalPlayer: Boolean,
    val navigateUp: () -> Unit,
    val onEpisodeClicked: (episode: Episode, alt: Boolean) -> Unit,
    val onDownloadEpisode: ((List<EpisodeList.Item>, EpisodeDownloadAction) -> Unit)?,
    val onAddToLibraryClicked: () -> Unit,
    val onWebViewClicked: (() -> Unit)?,
    val onWebViewLongClicked: (() -> Unit)?,
    val onTrackingClicked: (() -> Unit)?,
    val onTagSearch: (String) -> Unit,
    val onCopyTagToClipboard: (String) -> Unit,
    val onFilterButtonClicked: () -> Unit,
    val onRefresh: () -> Unit,
    val onContinueWatching: () -> Unit,
    val onSearch: (query: String, global: Boolean) -> Unit,
    val onCoverClicked: () -> Unit,
    val onCoverLoaded: (AnimeCover) -> Unit,
    val onShareClicked: (() -> Unit)?,
    val onDownloadActionClicked: ((EntryDownloadAction) -> Unit)?,
    val onEditCategoryClicked: (() -> Unit)?,
    val onEditInfoClicked: (() -> Unit)?,
    val onEditFetchIntervalClicked: (() -> Unit)?,
    val onMigrateClicked: (() -> Unit)?,
    val onSettingsClicked: (() -> Unit)?,
    val changeAnimeSkipIntro: (() -> Unit)?,
    val onClickDictionaryProfile: (() -> Unit)?,
    val onMultiBookmarkClicked: (List<Episode>, bookmarked: Boolean) -> Unit,
    val onMultiFillermarkClicked: (List<Episode>, fillermarked: Boolean) -> Unit,
    val onMultiMarkAsSeenClicked: (List<Episode>, markAsSeen: Boolean) -> Unit,
    val onMarkPreviousAsSeenClicked: (Episode) -> Unit,
    val onMultiDeleteClicked: (List<Episode>) -> Unit,
    val onEpisodeSelected: (EpisodeList.Item, Boolean, Boolean, Boolean) -> Unit,
    val onAllEpisodeSelected: (Boolean) -> Unit,
    val onInvertSelection: () -> Unit,
    val onSeasonClicked: (SeasonAnime) -> Unit,
    val onContinueWatchingClicked: ((SeasonAnime) -> Unit)?,
    val onRelatedAnimeScreenClick: (() -> Unit)?,
    val onRecommendClicked: () -> Unit,
)

@Immutable
class NovelDetailScreenParams(
    val state: NovelDetailState,
    val source: NovelSource,
    val isLocalSource: Boolean,
    val screenModel: NovelDetailScreenModel,
    val downloadManager: NovelDownloadManager,
    val visibleChapters: List<NovelChapterItem>,
    val snackbarHostState: SnackbarHostState,
    val openingChapter: Boolean,
    val navigateUp: () -> Unit,
    val onOpenChapter: (NovelChapterItem) -> Unit,
    val onContinueReading: () -> Unit,
    val onShowChapterSettings: () -> Unit,
    val onShare: () -> Unit,
    val onEditCategory: (() -> Unit)?,
    val onOpenWebView: (() -> Unit)?,
    val onOpenCover: () -> Unit,
    val onTagSearch: (String) -> Unit,
    val onCopyTag: (String) -> Unit,
)

/**
 * Optional screen-level layout overrides provided once by the desktop host.
 * All slots default to null so Android always runs the upstream screens unchanged.
 */
@Immutable
data class DesktopUiOverrides(
    val mangaScreen: MangaScreenRenderer? = null,
    val animeScreen: AnimeScreenRenderer? = null,
    val novelDetailScreen: NovelDetailScreenRenderer? = null,
)

val LocalDesktopUiOverrides = staticCompositionLocalOf { DesktopUiOverrides() }
