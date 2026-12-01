package eu.kanade.tachiyomi.ui.player.controls

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import chimahon.DictionaryRepository
import chimahon.MediaInfo
import chimahon.anki.AnkiMediaRequest
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryPaths
import eu.kanade.tachiyomi.ui.player.PlayerViewModel
import eu.kanade.tachiyomi.ui.reader.viewer.OcrLookupPopup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

data class SubtitleLookupRequest(
    val lookupString: String,
    val fullText: String,
    val charOffset: Int,
    val tapCharOffset: Int,
    val lineText: String,
    val lineIndex: Int,
    val lineStartOffset: Int,
    val anchorX: Float,
    val anchorY: Float,
    val anchorWidth: Float,
    val anchorHeight: Float,
    val lineLeft: Float,
    val lineTop: Float,
    val lineWidth: Float,
    val lineHeight: Float,
    val matchedCharCount: Int = 0,
    val matchOffset: Int = 0,
    val cueStartSeconds: Double? = null,
    val cueEndSeconds: Double? = null,
    val nativeCueKey: String? = null,
    val nativeRectangles: List<NativeSubtitleRectangle> = emptyList(),
)

@Composable
internal fun PlayerSubtitleLookupPopup(
    viewModel: PlayerViewModel,
    request: SubtitleLookupRequest?,
    onDismiss: () -> Unit,
    onTermMatched: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Receives the popup's navigation/mining hooks for controller and keyboard input. */
    popupHandle: eu.kanade.tachiyomi.ui.controller.DictionaryPopupHandle? = null,
) {
    val context = LocalContext.current
    val dictionaryPreferences = remember { Injekt.get<DictionaryPreferences>() }
    val repository = remember { Injekt.get<DictionaryRepository>() }
    val anime by viewModel.currentAnime.collectAsState()
    val episode by viewModel.currentEpisode.collectAsState()
    val source by viewModel.currentSource.collectAsState()
    val activeProfile = remember(anime?.id, source?.id, source?.lang) {
        dictionaryPreferences.profileResolver.resolve(
            animeId = anime?.id ?: 0L,
            sourceId = source?.id ?: 0L,
            sourceLang = source?.lang.orEmpty(),
        )
    }
    val webView = eu.kanade.tachiyomi.ui.dictionary.rememberDictionaryPopupWebView(activeProfile.languageCode)
    androidx.compose.runtime.SideEffect { popupHandle?.webView = webView }

    LaunchedEffect(activeProfile) {
        withContext(Dispatchers.IO) {
            repository.warmUp(getDictionaryPaths(context, activeProfile), activeProfile.id)
        }
    }

    BackHandler(enabled = request != null, onBack = onDismiss)

    val visible = request != null
    val mediaRequest: AnkiMediaRequest? = remember(request) {
        request?.let {
            viewModel.createSubtitleAudioMediaRequest(it.cueStartSeconds, it.cueEndSeconds)
        }
    }

    OcrLookupPopup(
        visible = visible,
        lookupString = request?.lookupString.orEmpty(),
        fullText = request?.fullText.orEmpty(),
        charOffset = request?.charOffset ?: 0,
        onDismiss = onDismiss,
        webView = webView,
        repository = repository,
        anchorX = request?.anchorX ?: 0f,
        anchorY = request?.anchorY ?: 0f,
        anchorWidth = request?.anchorWidth ?: 0f,
        anchorHeight = request?.anchorHeight ?: 0f,
        isVertical = false,
        activeProfile = activeProfile,
        type = "anime",
        mediaInfo = MediaInfo(
            mangaTitle = anime?.title.orEmpty(),
            chapterName = episode?.name.orEmpty(),
        ),
        onRequestScreenshot = {
            viewModel.captureVideoFrameForOcr()
        },
        onRequestCover = viewModel::loadCurrentAnimeCoverBytes,
        onRequestAnimatedScene = {
            viewModel.captureAnimatedVideoForAnki(
                startSeconds = request?.cueStartSeconds,
                endSeconds = request?.cueEndSeconds,
            )
        },
        mediaRequest = mediaRequest,
        onAnkiMediaWarnings = context::showPlayerAnkiMediaWarnings,
        usePopup = false,
        onTermMatched = onTermMatched,
        onNativeNavigateReady = { popupHandle?.nativeNavigate = it },
        onNativeMineReady = { popupHandle?.nativeMine = it },
        modifier = modifier,
        titleId = anime?.id?.toString(),
    )
}
