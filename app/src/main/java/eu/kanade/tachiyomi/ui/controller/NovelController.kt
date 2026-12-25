package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import chimahon.anki.AnkiProfile
import chimahon.novel.ui.reader.NovelTurnDirection
import chimahon.novel.ui.reader.ReaderViewModel

class NovelController(
    activity: ComponentActivity,
    profile: () -> AnkiProfile,
    private val isPopupVisible: () -> Boolean,
    private val isMenuVisible: () -> Boolean,
    private val viewModel: () -> ReaderViewModel?,
) : ScreenController(activity, Host.READER, profile) {

    override val target get() = viewModel()?.bridge?.cursorTarget
    override val charsPerHour get() = viewModel()?.statisticsTracker?.state?.allTime?.lastReadingSpeed ?: 0
    override val popupVisible get() = isPopupVisible()
    override val menuVisible get() = isMenuVisible()
    override val covered
        get() = menuVisible || viewModel()?.run { chapterTransition != null || bridge.pictureShown } == true

    @Composable
    fun Overlay() = LookupCursorOverlay(cursor, reading = !covered && !popupVisible)

    override fun performOnPage(action: ControllerAction, direction: Direction?): Boolean {
        val viewModel = viewModel() ?: return activity.performNavigation(action)
        if (viewModel.bridge.pictureShown) {
            // The page behind the picture stays as it is.
            activity.performNavigation(action)
            return true
        }
        when (action) {
            ControllerAction.READER_MENU_TOGGLE -> toggleMenu()
            ControllerAction.NAV_BACK -> if (menuVisible) toggleMenu() else return activity.performNavigation(action)
            ControllerAction.CURSOR_SHOW -> {
                val transition = viewModel.chapterTransition ?: return false
                viewModel.turnPage(transition.direction == NovelTurnDirection.NEXT)
            }
            ControllerAction.CURSOR_SHOW_OR_PAGE_TURN -> {
                if (menuVisible) return false
                viewModel.turnPage(direction?.isForward(rightToLeft = viewModel.verticalWriting) == true)
            }
            ControllerAction.PAGE_PREV -> viewModel.turnPage(forward = false)
            ControllerAction.PAGE_NEXT -> viewModel.turnPage(forward = true)
            ControllerAction.CHAPTER_PREV -> viewModel.onChapterEdge(NovelTurnDirection.PREV)
            ControllerAction.CHAPTER_NEXT -> viewModel.onChapterEdge(NovelTurnDirection.NEXT)
            else -> return activity.performNavigation(action)
        }
        return true
    }

    /** The reader does this for the menu key of a keyboard. */
    private fun toggleMenu() {
        activity.onKeyUp(KeyEvent.KEYCODE_MENU, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MENU))
    }

    /** On the screen between two chapters, going on the same way confirms and going back dismisses. */
    private fun ReaderViewModel.turnPage(forward: Boolean) {
        cursor.onPassingPage(forward)
        val transition = chapterTransition
        when {
            transition == null -> bridge.paginate(forward)
            transition.isLoading -> Unit
            forward != (transition.direction == NovelTurnDirection.NEXT) -> dismissTransition()
            transition.error != null -> retryTransitionLoad()
            else -> confirmTransition()
        }
    }
}
