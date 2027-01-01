package desktop.player

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import chimahon.DictionaryRepository
import chimahon.MediaInfo
import chimahon.anki.AnkiMediaRequest
import chimahon.ocr.OcrLanguage
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.data.ocr.recognizePage
import eu.kanade.tachiyomi.ui.dictionary.DictionaryNativeWarmup
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.OcrBlockCanvas
import eu.kanade.tachiyomi.ui.dictionary.OcrSelection
import eu.kanade.tachiyomi.ui.dictionary.OcrSelectionPanel
import eu.kanade.tachiyomi.ui.dictionary.OcrSelectionPanelState
import eu.kanade.tachiyomi.ui.dictionary.OcrStatusOverlay
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryPaths
import eu.kanade.tachiyomi.ui.dictionary.screenLookupCharOffset
import eu.kanade.tachiyomi.ui.dictionary.toScreenLookupBlocks
import eu.kanade.tachiyomi.ui.player.controls.showPlayerAnkiMediaWarnings
import eu.kanade.tachiyomi.ui.reader.viewer.OcrLineGeometry
import eu.kanade.tachiyomi.ui.reader.viewer.OcrLookupPopup
import eu.kanade.tachiyomi.ui.reader.viewer.OcrTextBlock
import eu.kanade.tachiyomi.ui.reader.viewer.extractOcrLookupString
import eu.kanade.tachiyomi.ui.reader.viewer.isLookupStartChar
import eu.kanade.tachiyomi.ui.reader.viewer.orderedFullText
import eu.kanade.tachiyomi.ui.reader.viewer.toOrderedOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.core.common.i18n.stringResource as contextStringResource
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.episode.model.Episode
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.min

/**
 * Desktop counterpart of Android's `PlayerVideoOcrOverlay`: runs OCR on a captured
 * video frame and lets the user click any detected text block for dictionary lookup
 * and Anki mining (with sentence audio + animated AVIF scene + cover).
 */
@Composable
internal fun DesktopPlayerVideoOcrOverlay(
    screenshot: Bitmap?,
    anime: Anime?,
    episode: Episode?,
    source: AnimeSource?,
    createVideoOcrAudioMediaRequest: () -> AnkiMediaRequest,
    captureVideoOcrAnimatedForAnki: suspend () -> ByteArray?,
    loadCoverBytes: suspend () -> ByteArray?,
    onDismiss: () -> Unit,
) {
    if (screenshot == null) return

    val context = LocalContext.current
    val localDensity = LocalDensity.current
    val dictionaryPreferences = remember { Injekt.get<DictionaryPreferences>() }
    val repository = remember { Injekt.get<DictionaryRepository>() }
    val activeProfile = remember(source?.id, anime?.id, source?.lang) {
        dictionaryPreferences.profileResolver.resolve(
            animeId = anime?.id ?: 0L,
            sourceId = source?.id ?: 0L,
            sourceLang = source?.lang.orEmpty(),
        )
    }
    val boxScaleX = dictionaryPreferences.ocrBoxScaleX().get()
    val boxScaleY = dictionaryPreferences.ocrBoxScaleY().get()

    LaunchedEffect(activeProfile) {
        DictionaryNativeWarmup.warm(context)
        withContext(Dispatchers.IO) {
            runCatching {
                repository.warmUp(getDictionaryPaths(context, activeProfile), activeProfile.id, activeProfile.languageCode)
            }
        }
    }

    var matchedCharCount by remember { mutableIntStateOf(0) }
    var matchOffset by remember { mutableIntStateOf(0) }
    var blocks by remember { mutableStateOf<List<OcrTextBlock>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var selection by remember { mutableStateOf<OcrSelection?>(null) }
    var selectionPanel by remember { mutableStateOf<OcrSelectionPanelState?>(null) }
    var lookupNonce by remember { mutableIntStateOf(0) }

    BackHandler {
        if (selectionPanel != null) {
            selectionPanel = null
        } else {
            onDismiss()
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
    ) {
        val widthPx = with(localDensity) { maxWidth.toPx() }
        val heightPx = with(localDensity) { maxHeight.toPx() }

        LaunchedEffect(screenshot, activeProfile.languageCode, widthPx, heightPx) {
            isLoading = true
            error = null
            blocks = emptyList()
            val language = OcrLanguage.entries.find {
                it.bcp47.equals(activeProfile.languageCode, ignoreCase = true)
            } ?: OcrLanguage.JAPANESE

            runCatching {
                withContext(Dispatchers.Default) {
                    recognizePage(screenshot, language)
                        .toScreenLookupBlocks(language.bcp47)
                }
            }.onSuccess { ocrBlocks ->
                blocks = remapVideoOcrBlocksToScreen(
                    ocrBlocks,
                    imgWidth = screenshot.width,
                    imgHeight = screenshot.height,
                    screenWidth = widthPx,
                    screenHeight = heightPx,
                )
                if (blocks.isEmpty()) {
                    error = context.contextStringResource(MR.strings.screen_lookup_no_text)
                }
            }.onFailure {
                error = it.message ?: context.contextStringResource(MR.strings.screen_lookup_capture_failed)
            }
            isLoading = false
        }

        OcrBlockCanvas(
            blocks = blocks,
            boxScaleX = boxScaleX,
            boxScaleY = boxScaleY,
            activeBlock = selection?.block,
            activeMatchCount = matchedCharCount,
            activeMatchOffset = matchOffset,
            selection = selection,
            onBlockTapped = { tapped, tapX, tapY ->
                selectionPanel = null
                val charOffset = tapped.screenLookupCharOffset(tapX, tapY, widthPx, heightPx)
                val orderedCharOffset = tapped.toOrderedOffset(charOffset)
                val text = tapped.orderedFullText
                if (selection?.block == tapped && selection?.sentenceOffset == orderedCharOffset) {
                    selection = null
                    matchedCharCount = 0
                    matchOffset = 0
                } else if (orderedCharOffset in text.indices && isLookupStartChar(text[orderedCharOffset])) {
                    val lookupString = extractOcrLookupString(text, orderedCharOffset)
                    if (lookupString.isNotBlank()) {
                        lookupNonce++
                        matchedCharCount = 0
                        matchOffset = 0
                        selection = OcrSelection(
                            block = tapped,
                            lookupString = lookupString,
                            sentence = text,
                            sentenceOffset = orderedCharOffset,
                            anchorX = tapped.xmin * widthPx,
                            anchorY = tapped.ymin * heightPx,
                            anchorWidth = (tapped.xmax - tapped.xmin) * widthPx,
                            anchorHeight = (tapped.ymax - tapped.ymin) * heightPx,
                        )
                    } else {
                        selection = null
                    }
                } else {
                    selection = null
                }
            },
            onEmptyTap = {
                if (selectionPanel != null) {
                    selectionPanel = null
                } else {
                    onDismiss()
                }
            },
            onBlockLongPressed = { tapped, ax, ay, aw, ah ->
                val text = tapped.orderedFullText
                if (text.isNotBlank()) {
                    selection = null
                    selectionPanel = OcrSelectionPanelState(text, ax, ay, aw, ah)
                }
            },
        )

        selectionPanel?.let { panel ->
            OcrSelectionPanel(
                state = panel,
                onDismiss = { selectionPanel = null },
                isScreenCoordinates = false,
            )
        }

        OcrStatusOverlay(
            isLoading = isLoading,
            error = error,
            loadingText = stringResource(MR.strings.screen_lookup_finding_text),
            modifier = Modifier.align(Alignment.Center),
        )

        val selected = selection
        if (selected != null) {
            val mediaRequest = remember(selected, lookupNonce) {
                createVideoOcrAudioMediaRequest()
            }
            key(selected.lookupString, lookupNonce) {
                OcrLookupPopup(
                    visible = true,
                    lookupString = selected.lookupString,
                    fullText = selected.sentence,
                    charOffset = selected.sentenceOffset,
                    onDismiss = { selection = null },
                    repository = repository,
                    anchorX = selected.anchorX,
                    anchorY = selected.anchorY,
                    anchorWidth = selected.anchorWidth,
                    anchorHeight = selected.anchorHeight,
                    isVertical = selected.block.vertical,
                    activeProfile = activeProfile,
                    type = "anime",
                    mediaInfo = MediaInfo(
                        mangaTitle = anime?.title.orEmpty(),
                        chapterName = episode?.name.orEmpty(),
                    ),
                    onRequestScreenshot = { screenshot },
                    onRequestAnimatedScene = { captureVideoOcrAnimatedForAnki() },
                    onRequestCover = { loadCoverBytes() },
                    mediaRequest = mediaRequest,
                    onAnkiMediaWarnings = context::showPlayerAnkiMediaWarnings,
                    usePopup = false,
                    titleId = anime?.id?.toString(),
                    onTermMatched = { count, off ->
                        matchedCharCount = count
                        matchOffset = off
                    },
                )
            }
        }
    }
}

private fun remapVideoOcrBlocksToScreen(
    blocks: List<OcrTextBlock>,
    imgWidth: Int,
    imgHeight: Int,
    screenWidth: Float,
    screenHeight: Float,
): List<OcrTextBlock> {
    if (imgWidth <= 0 || imgHeight <= 0 || screenWidth <= 0f || screenHeight <= 0f) return blocks
    val scale = min(screenWidth / imgWidth, screenHeight / imgHeight)
    val videoW = imgWidth * scale
    val videoH = imgHeight * scale
    val offX = (screenWidth - videoW) / 2f
    val offY = (screenHeight - videoH) / 2f
    return blocks.mapNotNull { block ->
        val newXmin = (offX + block.xmin * videoW) / screenWidth
        val newYmin = (offY + block.ymin * videoH) / screenHeight
        val newXmax = (offX + block.xmax * videoW) / screenWidth
        val newYmax = (offY + block.ymax * videoH) / screenHeight
        if (newXmax <= newXmin || newYmax <= newYmin) return@mapNotNull null
        val newGeometries = block.lineGeometries?.map { geo ->
            OcrLineGeometry(
                xmin = (offX + geo.xmin * videoW) / screenWidth,
                ymin = (offY + geo.ymin * videoH) / screenHeight,
                xmax = (offX + geo.xmax * videoW) / screenWidth,
                ymax = (offY + geo.ymax * videoH) / screenHeight,
                rotation = geo.rotation,
                charSpans = geo.charSpans,
            )
        }
        block.copy(
            xmin = newXmin,
            ymin = newYmin,
            xmax = newXmax,
            ymax = newYmax,
            lineGeometries = newGeometries,
        )
    }
}
