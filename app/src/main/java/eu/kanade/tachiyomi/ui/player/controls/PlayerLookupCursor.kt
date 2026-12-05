package eu.kanade.tachiyomi.ui.player.controls

import android.content.Context
import androidx.compose.ui.unit.IntSize
import chimahon.DictionaryRepository
import eu.kanade.tachiyomi.ui.controller.ControllerAction
import eu.kanade.tachiyomi.ui.controller.CursorLine
import eu.kanade.tachiyomi.ui.controller.CursorPosition
import eu.kanade.tachiyomi.ui.controller.DictionaryPopupHandle
import eu.kanade.tachiyomi.ui.controller.LookupCursorController
import eu.kanade.tachiyomi.ui.controller.LookupCursorModel
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryPaths
import eu.kanade.tachiyomi.ui.player.PlayerViewModel
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal data class SubtitleCursorKey(val track: String, val eventId: Int, val eventStart: Double, val line: Int)

/**
 * Player-specific controller actions (playback, subtitle lines, episodes). Returns false for
 * actions it does not handle, which then go to the subtitle lookup cursor.
 */
internal fun playerControllerAction(
    action: ControllerAction,
    viewModel: PlayerViewModel,
    lookupCursor: LookupCursorController<SubtitleCursorKey>,
    isLookupOpen: Boolean,
    closeLookup: () -> Unit,
    goBack: () -> Unit,
): Boolean {
    when (action) {
        ControllerAction.PLAY_PAUSE -> {
            if (isLookupOpen) {
                // Playing again means done studying this line.
                closeLookup()
                lookupCursor.hideCursor()
                viewModel.unpause()
            } else {
                viewModel.pauseUnpause()
            }
        }
        // Subtitle lines are the player's pages: a visible cursor follows to the new line.
        ControllerAction.NEXT_SUBTITLE -> return lookupCursor.handle(ControllerAction.NEXT_PAGE)
        ControllerAction.PREVIOUS_SUBTITLE -> return lookupCursor.handle(ControllerAction.PREVIOUS_PAGE)
        ControllerAction.REPLAY_SUBTITLE -> {
            if (isLookupOpen) closeLookup()
            lookupCursor.hideCursor()
            runCatching { MPVLib.command(arrayOf("sub-seek", "0")) }
            viewModel.unpause()
        }
        ControllerAction.SEEK_FORWARD -> viewModel.rightSeek()
        ControllerAction.SEEK_BACKWARD -> viewModel.leftSeek()
        ControllerAction.NEXT_EPISODE -> viewModel.changeEpisode(previous = false)
        ControllerAction.PREVIOUS_EPISODE -> viewModel.changeEpisode(previous = true)
        ControllerAction.TOGGLE_SUBTITLES -> viewModel.setSubtitlesVisible(!viewModel.subtitlesVisible.value)
        ControllerAction.GO_BACK -> goBack()
        else -> return false
    }
    return true
}

/** mpv properties publishing the rendered glyph geometry of the primary and secondary subtitles. */
internal val SUBTITLE_GEOMETRY_PROPERTIES = listOf("sub-text-geometry", "secondary-sub-text-geometry")

/**
 * Controller cursor over the subtitle glyphs currently rendered by mpv.
 *
 * "Pages" are subtitle lines here: next/previous page seeks to the adjacent subtitle, and the
 * initial cursor position follows how far the current line has been spoken.
 */
internal class PlayerCursorHost(
    private val context: Context,
    private val viewModel: PlayerViewModel,
    private val popupHandle: DictionaryPopupHandle,
    private val viewport: () -> IntSize,
    /** Subtitles visible, controls unlocked and no sheet/panel/dialog in the way. */
    private val canLookup: () -> Boolean,
    private val isLookupOpen: () -> Boolean,
    private val openLookup: (SubtitleLookupRequest) -> Unit,
    /** Closes the popup; [resume] restores playback if the popup paused it. */
    private val closeLookup: (resume: Boolean) -> Unit,
    private val onCursorLookup: () -> Unit,
) : LookupCursorController.Host<SubtitleCursorKey> {

    private var lines: Map<SubtitleCursorKey, SubtitleCursorLine> = emptyMap()

    private fun geometries(): List<Pair<String, NativeSubtitleGeometry>> =
        SUBTITLE_GEOMETRY_PROPERTIES.mapNotNull { property ->
            NativeSubtitleGeometry.parse(runCatching { MPVLib.getPropertyString(property) }.getOrNull())
                ?.let { property to it }
        }

    override fun hasText(): Boolean {
        if (!canLookup()) return false
        val size = viewport()
        return geometries().any { (_, geometry) ->
            geometry.cursorLines(size.width, size.height).any { line -> line.glyphs.any { it.lookupable } }
        }
    }

    override val rebuildOnEveryAction: Boolean = true

    override suspend fun loadModel(): LookupCursorModel<SubtitleCursorKey> {
        val size = viewport()
        val collected = geometries().flatMap { (track, geometry) ->
            geometry.cursorLines(size.width, size.height).map { line ->
                SubtitleCursorKey(track, line.eventId, line.eventStart, line.lineIndex) to line
            }
        }
        // Read top to bottom: a secondary track rendered at the top comes before the primary one.
        val ordered = collected
            .groupBy { (key, _) -> Triple(key.track, key.eventId, key.eventStart) }
            .values
            .sortedBy { event -> event.minOf { (_, line) -> line.glyphs.minOf { it.rect.top } } }
            .flatten()
        lines = ordered.toMap()
        return LookupCursorModel(
            ordered.map { (key, line) ->
                CursorLine(key, line.glyphs, line.vertical, group = Triple(key.track, key.eventId, key.eventStart))
            },
        )
    }

    override fun lookupAt(model: LookupCursorModel<SubtitleCursorKey>, position: CursorPosition) {
        val key = model.line(position)?.key ?: return
        val line = lines[key] ?: return
        val offset = line.offsets.getOrNull(position.index) ?: return
        val size = viewport()
        val geometry = geometries().firstOrNull { it.first == key.track }?.second ?: return
        val request = geometry.lookupAtOffset(key.eventId, key.eventStart, offset, size.width, size.height, key.track)
            ?: return
        onCursorLookup()
        openLookup(request)
    }

    override val isPopupVisible: Boolean get() = isLookupOpen()

    override fun dismissPopup() = closeLookup(true)

    override fun navigatePopup(delta: Int) = popupHandle.navigate(delta)

    override fun mineFromPopup() = popupHandle.mineCurrent()

    /** Characters already spoken: the elapsed fraction of the first visible line's cue. */
    override fun estimateCharsRead(model: LookupCursorModel<SubtitleCursorKey>): Int? {
        val first = model.lines.firstOrNull()?.let { lines[it.key] } ?: return null
        val duration = first.eventEnd - first.eventStart
        if (duration <= 0.0) return null
        val now = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull()
            ?: viewModel.pos.value.toDouble()
        val fraction = ((now - first.eventStart) / duration).coerceIn(0.0, 1.0)
        return (fraction * model.readableCount).toInt()
    }

    override fun turnPage(forward: Boolean): Boolean {
        // Stay paused when studying line by line: close the popup without resuming playback.
        if (isLookupOpen()) closeLookup(false)
        MPVLib.command(arrayOf("sub-seek", if (forward) "1" else "-1"))
        return true
    }

    override fun toggleMenu(): Boolean {
        if (viewModel.controlsShown.value) viewModel.hideControls() else viewModel.showControls()
        return true
    }

    /** mpv seeks silently; reveal a cursor that follows a subtitle change once the line rendered. */
    override val pageTurnSettleMillis: Long = 350L

    override suspend fun matchLength(text: String): Int? {
        val preferences = Injekt.get<DictionaryPreferences>()
        val profile = preferences.profileResolver.resolve(
            animeId = viewModel.currentAnime.value?.id ?: 0L,
            sourceId = viewModel.currentSource.value?.id ?: 0L,
            sourceLang = viewModel.currentSource.value?.lang.orEmpty(),
        )
        return withContext(Dispatchers.Default) {
            Injekt.get<DictionaryRepository>()
                .lookupWithSearchResolution(text, getDictionaryPaths(context, profile), profile)
                .results.firstOrNull()?.matched?.let { it.codePointCount(0, it.length) }
        }
    }
}
