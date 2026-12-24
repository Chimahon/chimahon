package eu.kanade.tachiyomi.ui.player.controls

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import eu.kanade.tachiyomi.ui.controller.PopupControls
import eu.kanade.tachiyomi.ui.player.Dialogs
import eu.kanade.tachiyomi.ui.player.Panels
import eu.kanade.tachiyomi.ui.player.PlayerViewModel
import eu.kanade.tachiyomi.ui.player.Sheets

/** The dictionary popup for subtitles. The video is paused while it is open. */
class SubtitleLookup(private val viewModel: PlayerViewModel, private val cancelLookup: () -> Unit) {
    var request by mutableStateOf<SubtitleLookupRequest?>(null)
        private set
    var popupControls: PopupControls? = null
    private var wasAlreadyPaused = false

    /** Does nothing while something else than [panel] is open, or if it shows [new] already. */
    fun open(new: SubtitleLookupRequest, panel: Panels = Panels.None) {
        if (
            request?.matchesTap(new) == true ||
            viewModel.sheetShown.value != Sheets.None ||
            viewModel.panelShown.value != panel ||
            viewModel.dialogShown.value != Dialogs.None
        ) {
            return
        }
        if (request == null) wasAlreadyPaused = viewModel.paused.value
        viewModel.pause()
        request = new
    }

    /** Looking up the same place again closes the popup. */
    fun toggle(new: SubtitleLookupRequest) {
        if (request?.matchesTap(new) == true) dismiss() else open(new)
    }

    fun onTermMatched(count: Int, offset: Int) {
        request = request?.copy(matchedCharCount = count, matchOffset = offset)
    }

    fun dismiss() {
        cancelLookup()
        request = null
        if (!wasAlreadyPaused) viewModel.unpause()
    }
}

internal fun SubtitleLookupRequest.matchesTap(selection: SubtitleLookupRequest): Boolean {
    return fullText.isNotEmpty() &&
        nativeCueKey == selection.nativeCueKey &&
        fullText == selection.fullText &&
        tapCharOffset == selection.tapCharOffset
}
