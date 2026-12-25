package eu.kanade.tachiyomi.ui.controller

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.player.Dialogs
import eu.kanade.tachiyomi.ui.player.Panels
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.player.PlayerViewModel
import eu.kanade.tachiyomi.ui.player.Sheets
import eu.kanade.tachiyomi.ui.player.controls.SubtitleCursorTarget
import eu.kanade.tachiyomi.ui.player.controls.SubtitleLookupRequest
import eu.kanade.tachiyomi.ui.player.controls.matchesTap
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class PlayerController(
    player: PlayerActivity,
    private val viewModel: PlayerViewModel,
) : ScreenController(player, Host.PLAYER, viewModel::dictionaryProfile) {

    private val request = mutableStateOf<SubtitleLookupRequest?>(null)

    /** What the dictionary popup shows. The video is paused while it is open. */
    var lookupRequest: SubtitleLookupRequest?
        get() = request.value
        set(value) {
            if (value == null) cursor.cancelLookup()
            request.value = value
        }

    /** Opens the popup, or closes it if it shows the same place already. */
    var toggleLookup: (SubtitleLookupRequest) -> Unit = {}

    override val target: TextCursorTarget = SubtitleCursorTarget(player.player, viewModel) { new ->
        if (lookupRequest?.matchesTap(new) != true) toggleLookup(new)
    }

    override val popupVisible get() = lookupRequest != null

    override val covered
        get() = viewModel.sheetShown.value != Sheets.None ||
            viewModel.panelShown.value != Panels.None ||
            viewModel.dialogShown.value != Dialogs.None ||
            viewModel.ocrScreenshot.value != null

    override val pageSituation
        get() = when {
            covered -> Situation.APP.takeUnless { activity.isTyping }
            cursor.active -> Situation.PLAYER_LOOKUP_CURSOR
            else -> Situation.READER_PLAYER
        }

    init {
        // It needs subtitles that stay where they are.
        viewModel
            .run { merge(paused, subtitlesVisible, sheetShown, panelShown, dialogShown) }
            .onEach { if (!viewModel.paused.value || !viewModel.subtitlesVisible.value || covered) cursor.hide() }
            .launchIn(activity.lifecycleScope)
        player.player.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) cursor.hide()
        }
        // Playing on ends the wait for another subtitle, and mpv tells about the time first.
        viewModel.pos
            .onEach { if (cursor.active && player.player.paused == true) cursor.onTextChanged() }
            .launchIn(activity.lifecycleScope)
    }

    @Composable
    fun Overlay() = LookupCursorOverlay(cursor, reading = false)

    override fun performOnPage(action: ControllerAction, direction: Direction?): Boolean {
        when (action) {
            ControllerAction.PLAYER_PLAY_PAUSE, ControllerAction.PLAYER_CLOSE_AND_RESUME -> {
                val stopped = popupVisible || cursor.active
                lookupRequest?.let(toggleLookup)
                if (stopped) viewModel.unpause() else viewModel.pauseUnpause()
            }
            ControllerAction.PLAYER_CURSOR_SHOW -> {
                if (!cursor.perform(ControllerAction.CURSOR_SHOW, null)) return false
                viewModel.pause()
                // They cover the subtitles.
                viewModel.hideControls()
            }
            ControllerAction.SUBTITLE_PREV -> viewModel.seekToAdjacentSubtitle(forward = false)
            ControllerAction.SUBTITLE_NEXT -> viewModel.seekToAdjacentSubtitle(forward = true)
            ControllerAction.SUBTITLE_REPLAY -> viewModel.replayCurrentSubtitle()
            ControllerAction.SEEK_BACKWARD -> viewModel.leftSeek()
            ControllerAction.SEEK_FORWARD -> viewModel.rightSeek()
            else -> return activity.performNavigation(action)
        }
        return true
    }
}

/** The same as for the popup. */
private fun PlayerViewModel.dictionaryProfile() = Injekt.get<DictionaryPreferences>().profileResolver.resolve(
    animeId = currentAnime.value?.id ?: 0L,
    sourceId = currentSource.value?.id ?: 0L,
    sourceLang = currentSource.value?.lang.orEmpty(),
)
