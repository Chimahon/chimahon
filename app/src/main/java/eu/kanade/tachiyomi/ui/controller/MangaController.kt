package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import chimahon.anki.AnkiProfile
import com.canopus.chimareader.data.MangaStatsStorage
import eu.kanade.presentation.reader.stats.MangaStatsDisplay
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.viewer.OcrCursorTarget
import eu.kanade.tachiyomi.ui.reader.viewer.pager.R2LPagerViewer
import tachiyomi.core.common.util.lang.launchIO

class MangaController(
    private val reader: ReaderActivity,
    profile: () -> AnkiProfile,
    private val isPopupVisible: () -> Boolean,
    private val clearHighlight: () -> Unit,
    private val loadChapter: (next: Boolean) -> Unit,
) : ScreenController(reader, Host.READER, profile) {

    private val state get() = reader.viewModel.state.value

    override var target: OcrCursorTarget? = null
        private set

    /** Read ahead: the cursor needs it in the middle of a button press. */
    @Volatile
    override var charsPerHour = 0
        private set

    override val popupVisible get() = isPopupVisible()
    override val menuVisible get() = state.menuVisible
    override val covered get() = menuVisible

    /** What is being dispatched. Holds can also fire on a timer. */
    private var event: KeyEvent? = null

    init {
        if (preferences.enabled().get()) {
            reader.lifecycleScope.launchIO {
                val stats = MangaStatsStorage.loadAll(reader)
                charsPerHour =
                    MangaStatsDisplay(stats.sumOf { it.charactersRead }, stats.sumOf { it.readingTime }).readingSpeed
            }
        }
        val window = reader.window.decorView
        // Pages only get to their place when they are drawn, which is right after this is called.
        window.viewTreeObserver.addOnDrawListener {
            if (preferences.enabled().get()) window.post(::followPages)
        }
    }

    /** Keeps the cursor on its text while pages load, turn, scroll and zoom. */
    private fun followPages() {
        val viewer = state.viewer
        if (target?.viewer !== viewer) {
            cursor.hide()
            target = viewer?.let { OcrCursorTarget.of(it, cursor) }
        }
        if (target?.hasMoved() == true) cursor.onTextChanged(reveal = false)
    }

    @Composable
    fun Overlay() {
        val state by reader.viewModel.state.collectAsState()
        LookupCursorOverlay(cursor, reading = !state.menuVisible && !popupVisible, boxes = true)
    }

    override fun dispatch(event: KeyEvent): Boolean? {
        this.event = event
        return super.dispatch(event).also { this.event = null }
    }

    override fun perform(action: ControllerAction, direction: Direction?): Boolean {
        val wasOpen = popupVisible
        return super.perform(action, direction).also { if (wasOpen && !popupVisible) clearHighlight() }
    }

    override fun performOnPage(action: ControllerAction, direction: Direction?): Boolean {
        when (action) {
            ControllerAction.READER_MENU_TOGGLE -> reader.toggleMenu()
            ControllerAction.NAV_BACK -> if (menuVisible) reader.hideMenu() else return reader.performNavigation(action)
            ControllerAction.CURSOR_SHOW_OR_PAGE_TURN -> {
                if (menuVisible || direction == null) return false
                val viewer = state.viewer ?: return false
                cursor.onPassingPage(direction.isForward(rightToLeft = viewer is R2LPagerViewer))
                // The viewer turns the page itself if the button is its own, and knows its modifiers.
                if (event?.keyCode == direction.dpadKeyCode) return false
                return viewer.handleKeyEvent(KeyEvent(KeyEvent.ACTION_UP, direction.dpadKeyCode))
            }
            ControllerAction.PAGE_PREV, ControllerAction.PAGE_NEXT -> {
                val forward = action == ControllerAction.PAGE_NEXT
                cursor.onPassingPage(forward)
                val key = if (forward) KeyEvent.KEYCODE_PAGE_DOWN else KeyEvent.KEYCODE_PAGE_UP
                state.viewer?.handleKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            }
            ControllerAction.CHAPTER_PREV -> loadChapter(false)
            ControllerAction.CHAPTER_NEXT -> loadChapter(true)
            else -> return reader.performNavigation(action)
        }
        return true
    }
}
