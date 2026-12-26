package eu.kanade.tachiyomi.ui.controller

import android.app.Activity
import android.content.Intent
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.ui.library.novels.ChimaReaderActivity
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import androidx.test.uiautomator.Direction as ScrollDirection

/** Presses gamepad buttons on the real screens. The device has to be unlocked. */
@RunWith(AndroidJUnit4::class)
class ControllerTest {
    @get:Rule
    val fixtures = ControllerFixtures()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)

    @Before
    fun wakeUp() = device.wakeUp()

    @Test
    fun novel() = openNovel {
        enter(Situation.LOOKUP_CURSOR, A)
        isAt('猫')
        // By line, and by character.
        press(LEFT)
        eventually(true) { offset() > 5 }
        press(RIGHT)
        isAt('猫')
        press(DOWN)
        isAt('は')
        press(R2, R2, R2)
        isAt('図')
        press(L2)
        isAt('な')

        // Up to the end of the page and over it, and back.
        press(X)
        isIn(Situation.READER_PLAYER)
        // Has no action here, but Android would leave the book.
        press(B)
        press(R1)
        press(A)
        isIn(Situation.LOOKUP_CURSOR)
        val second = onMain { glyph() }
        press(UP)
        eventually(true) { glyph() != second }
        press(DOWN)
        eventually(second) { glyph() }
        fixtures.preferences.cursorTurnsPages().set(false)
        press(UP)
        SystemClock.sleep(PAGE_TURN_SETTLE_MS)
        assertEquals(second, onMain { glyph() })

        press(B)
        isIn(Situation.READER_PLAYER)
        press(R2, R2)
        press(A)
        isAt('外', Situation.LOOKUP_CURSOR)
        // The longest word in the dictionary, not the one the system sees.
        press(R2)
        isAt('が')
        press(START)
        isAt('本')
        press(SELECT)
        isAt('外')

        // The second entry, although both of them fit into the popup.
        press(A)
        popupLoads()
        press(R2)
        sends("外", "", SELECT)
    }

    @Test
    fun scrollingNovel() {
        fixtures.scrollNovels()
        openNovel {
            enter(Situation.LOOKUP_CURSOR, A)
            press(B)
            // By hand, until nothing is left of the first page. Vertical text goes on to the left.
            val (width, y) = device.displayWidth to device.displayHeight / 2
            repeat(2) { device.swipe(width / 5, y, width * 4 / 5, y, 10) }
            enter(Situation.LOOKUP_CURSOR, A)

            // Every step goes on, also where a line is on two pages.
            repeat(15) {
                val line = onMain { offset() }
                press(LEFT)
                eventually(true) { offset() > line }
            }
            // Back over the start of a page, which the popup survives.
            press(R1)
            poll(INPUT_RETRY_MS) { (onMain { cursor.glyph?.codePoint?.toChar() } == '図').also { if (!it) press(R2) } }
            press(A)
            isIn(Situation.DICTIONARY_POPUP)
            repeat(20) { press(UP) }
            staysIn(Situation.DICTIONARY_POPUP)
        }
    }

    @Test
    fun popup() = openNovel {
        enter(Situation.LOOKUP_CURSOR, A)
        press(R2, R2, R2, R2)
        isAt('図')
        press(A)
        isIn(Situation.DICTIONARY_POPUP)

        // The cursor inside the definition, past its tag: library 本を読む所
        enter(Situation.DEFINITION_CURSOR, START)
        press(START)
        isIn(Situation.DEFINITION_SELECTION)
        press(B)
        isIn(Situation.DEFINITION_CURSOR)
        press(Y, A)
        popupLoads()
        // In the popup on top, not the one behind it.
        press(R2)
        sends("本", "", SELECT)
        press(B)
        isIn(Situation.DICTIONARY_POPUP)
        sends("図書館", "", SELECT)

        // The popup follows the cursor of the page, unless that is off.
        press(UP)
        isAt('な')
        staysIn(Situation.DICTIONARY_POPUP)
        sends("な", "", SELECT)
        fixtures.preferences.lookupWhileMoving().set(false)
        press(DOWN)
        isAt('図')
        staysIn(Situation.DICTIONARY_POPUP)
        sends("な", "", SELECT)
        fixtures.preferences.lookupWhileMoving().set(true)
        press(B)
        popupStaysClosed()
        press(B)
        isIn(Situation.READER_PLAYER)
    }

    @Test
    fun keyboard() = openNovel {
        enter(Situation.LOOKUP_CURSOR, KeyEvent.KEYCODE_ENTER)
        isAt('猫')
        press(KeyEvent.KEYCODE_D)
        isAt('は')
        press(KeyEvent.KEYCODE_A)
        isAt('猫')
        press(KeyEvent.KEYCODE_ENTER)
        popupLoads()
        sends("猫", "", KeyEvent.KEYCODE_W)
        enter(Situation.DEFINITION_CURSOR, KeyEvent.KEYCODE_S)
        press(KeyEvent.KEYCODE_S)
        isIn(Situation.DEFINITION_SELECTION)
        repeat(2) { press(KeyEvent.KEYCODE_ESCAPE) }
        isIn(Situation.DICTIONARY_POPUP)
        press(KeyEvent.KEYCODE_X)
        isIn(Situation.LOOKUP_CURSOR)
        press(KeyEvent.KEYCODE_ESCAPE)
        isIn(Situation.READER_PLAYER)
    }

    @Test
    fun entries() = openNovel {
        enter(Situation.LOOKUP_CURSOR, A)
        press(R2, R2, R2, R2, R2, R2)
        isAt('本')
        press(A)
        isIn(Situation.DICTIONARY_POPUP)

        /** Selects two characters where the cursor starts, to see where the popup is. */
        fun shows(definition: String, word: String = "本を") {
            enter(Situation.DEFINITION_CURSOR, START)
            sends(word, definition, START, RIGHT, SELECT)
            press(B)
            isIn(Situation.DICTIONARY_POPUP)
        }
        shows("一あ")
        press(R1)
        shows("ああ")
        press(L1)
        shows("一あ")
        press(A)
        shows("二あ")
        // From the other dictionary, and the last one of the entry.
        press(A)
        shows("三あ")
        press(A)
        shows("三あ")
        press(Y)
        shows("二あ")

        // Short, and at the end.
        press(R2)
        sends("本", "", SELECT)
        shows("bo", "本")
        press(L2)
        shows("一あ")
    }

    @Test
    fun holdsAndCombos() {
        val cursor = Situation.LOOKUP_CURSOR
        bind(
            cursor,
            ControllerAction.CURSOR_HIDE to Trigger(listOf(R2), TriggerType.HOLD),
            ControllerAction.LOOKUP_TOGGLE to Trigger(listOf(L1, R1), TriggerType.COMBO),
        )
        openNovel {
            enter(cursor, A)
            send(KeyEvent.ACTION_DOWN, L1)
            send(KeyEvent.ACTION_DOWN, R1)
            isIn(Situation.DICTIONARY_POPUP)
            send(KeyEvent.ACTION_UP, L1)
            send(KeyEvent.ACTION_UP, R1)
            press(B)
            isAt('猫', cursor)
            press(R2)
            isAt('は')

            // It goes on while the button is down.
            send(KeyEvent.ACTION_DOWN, DOWN)
            eventually(true) { offset() > 5 }
            send(KeyEvent.ACTION_UP, DOWN)
            val stopped = onMain { offset() }
            SystemClock.sleep(REPEAT_SETTLE_MS)
            assertEquals(stopped, onMain { offset() })

            send(KeyEvent.ACTION_DOWN, R2)
            isIn(Situation.READER_PLAYER)
            send(KeyEvent.ACTION_UP, R2)
            press(A)
            isAt('猫', cursor)
        }
    }

    @Test
    fun estimatedStart() {
        // A hundred characters a second, until the reader has measured it.
        fixtures.preferences.fallbackCharsPerHour().set(360_000)
        openNovel {
            /** How many characters into the page it starts. */
            fun start(): Int {
                val (estimated, first) = listOf(CursorStart.ESTIMATED, CursorStart.FIRST_CHARACTER).map {
                    fixtures.preferences.cursorStart().set(it)
                    press(A)
                    isIn(Situation.LOOKUP_CURSOR)
                    onMain { offset() }.also { press(B) }
                }
                return estimated - first
            }
            enter(Situation.LOOKUP_CURSOR, A)
            press(B)
            SystemClock.sleep(READING_SAMPLE_MS)
            val before = start()
            assertEquals(true, before >= 100)
            // The time on another page does not count.
            press(R1)
            val after = start()
            assertEquals("$after after $before", true, after in 1 until before)
        }
    }

    @Test
    fun switchedOff() {
        openNovel {
            enter(Situation.LOOKUP_CURSOR, A)
            press(B)
            isIn(Situation.READER_PLAYER)
            fixtures.preferences.enabled().set(false)
            press(A, R2, DOWN)
            assertEquals(null, onMain { glyph() })
        }
    }

    @Test
    fun manga() = openManga {
        enter(Situation.LOOKUP_CURSOR, A)
        isAt('猫')
        popupStaysClosed()
        eventually(true) { cursor.nextBox(forward = true) != null }
        press(LEFT)
        isAt('図')
        press(SELECT)
        isAt('猫')
        press(START)
        isAt('図')
        // Over the page without text.
        press(R1)
        press(R1)
        isAt('外')
        press(B)
        isIn(Situation.READER_PLAYER)

        // A press on a button with a hold waits for the release, which the viewer turns the page with.
        val hold = Trigger(listOf(UP, DOWN), TriggerType.HOLD)
        bind(Situation.READER_PLAYER, ControllerAction.CHAPTER_PREV to hold)
        press(L1)
        press(UP)
        enter(Situation.LOOKUP_CURSOR, A)
        isAt('猫')
        press(B)
        // The other buttons do not wait.
        send(KeyEvent.ACTION_DOWN, A)
        isIn(Situation.LOOKUP_CURSOR)
        send(KeyEvent.ACTION_UP, A)
        press(B, START)
        assertEquals(false, device.hasObject(By.focused(true)))
        press(DOWN)
        assertEquals(true, device.wait(Until.hasObject(By.focused(true)), TIMEOUT_MS))
    }

    @Test
    fun remappedDirectionTurnsPageWithoutText() = openManga {
        enter(Situation.LOOKUP_CURSOR, A)
        val directions = Trigger(listOf(UP, X, LEFT, RIGHT))
        bind(Situation.READER_PLAYER, ControllerAction.CURSOR_SHOW_OR_PAGE_TURN to directions)

        press(R1)
        isIn(Situation.READER_PLAYER)
        // The viewer must still receive the original release for a direction that was not remapped.
        onMain {
            assertEquals(null, controller.dispatch(KeyEvent(KeyEvent.ACTION_DOWN, LEFT)))
            assertEquals(null, controller.dispatch(KeyEvent(KeyEvent.ACTION_UP, LEFT)))
        }
        press(X)
        isAt('外', Situation.LOOKUP_CURSOR)
    }

    @Test
    fun longStrip() {
        fixtures.longStrip()
        openManga {
            enter(Situation.LOOKUP_CURSOR, A)
            isAt('猫')
            press(START)
            isAt('図')
            // Over the page without text.
            press(START)
            isAt('外')
            press(A)
            isIn(Situation.DICTIONARY_POPUP)
            press(B)
            isIn(Situation.LOOKUP_CURSOR)
            press(SELECT)
            isAt('図')
        }
    }

    @Test
    fun player() {
        val intent = PlayerActivity.newStandaloneIntent(context, fixtures.video().toUri())
        open<PlayerActivity>(intent) { activity ->
            Screen(activity, activity.controller).apply {
                enter(Situation.PLAYER_LOOKUP_CURSOR, Y)
                isAt('猫')
                eventually(true) { activity.player.paused }
                press(A)
                isIn(Situation.DICTIONARY_POPUP)
                // Over a comma and back to the word that is already open.
                press(RIGHT, LEFT)
                staysIn(Situation.DICTIONARY_POPUP)
                press(B)
                isIn(Situation.PLAYER_LOOKUP_CURSOR)

                // Dismiss via Android Back before the second move can run its delayed lookup.
                press(A)
                popupLoads()
                onMain {
                    repeat(2) { cursor.perform(ControllerAction.CURSOR_MOVE_AND_RELOOKUP, Direction.RIGHT) }
                    activity.onBackPressedDispatcher.onBackPressed()
                }
                staysIn(Situation.PLAYER_LOOKUP_CURSOR)
                press(R1)
                isAt('外', Situation.PLAYER_LOOKUP_CURSOR)
                press(UP)
                isAt('む')
                press(B)
                isIn(Situation.READER_PLAYER)
                eventually(false) { activity.player.paused }
            }
        }
    }

    @Test
    fun homeTabs() {
        openHome {
            isSelected(MR.strings.label_library)
            // Pressed on another screen.
            send(KeyEvent.ACTION_UP, R1)
            press(R1)
            isSelected(MR.strings.history)
            press(L1, L1)
            isSelected(MR.strings.label_more)
        }
    }

    @Test
    fun bindingEditor() {
        openHome {
            tap(MR.strings.label_more)
            tap(MR.strings.label_settings)
            tap(KMR.strings.pref_category_controller)
            tap(KMR.strings.pref_controller_bindings)
            tap(KMR.strings.controller_situation_reader_player)
            val opening = SystemClock.uptimeMillis()
            tap(KMR.strings.controller_action_cursor_show)
            find(MR.strings.action_save)
            val inherit = context.stringResource(KMR.strings.pref_controller_inherit)
            assertEquals("There is nothing to inherit", false, device.hasObject(By.text(inherit)))
            send(KeyEvent.ACTION_UP, X, opening)
            // The dialog names the button once it has it.
            poll(INPUT_RETRY_MS) { device.hasObject(By.text("Button Y")).also { if (!it) press(Y) } }
            tap(MR.strings.action_save)
            eventually(listOf(Y)) {
                val reader = fixtures.preferences.bindings().get().of(Situation.READER_PLAYER)
                reader[ControllerAction.CURSOR_SHOW]?.inputs
            }
            tap(KMR.strings.controller_action_nav_back)
            tap(KMR.strings.pref_controller_inherit)
            tap(MR.strings.action_save)
            eventually(listOf(B, KeyEvent.KEYCODE_ESCAPE)) {
                fixtures.preferences.bindings().get().resolve(Situation.READER_PLAYER, Host.READER)
                    .find { it.action == ControllerAction.NAV_BACK }?.trigger?.inputs
            }
        }
        openNovel {
            enter(Situation.LOOKUP_CURSOR, Y)
        }
    }

    private fun bind(situation: Situation, vararg changes: Pair<ControllerAction, Trigger>) =
        fixtures.preferences.bindings().set(mapOf(situation to DefaultBindings.getValue(situation) + changes))

    private fun openHome(test: () -> Unit) =
        open<MainActivity>(Intent(context, MainActivity::class.java)) { test() }

    private fun openNovel(test: Screen.() -> Unit) {
        val intent = Intent(context, ChimaReaderActivity::class.java)
            .putExtra("extra_book_dir", fixtures.book().path)
        open<ChimaReaderActivity>(intent) { Screen(it, it.controller).test() }
    }

    private fun openManga(test: Screen.() -> Unit) {
        val (manga, chapter) = fixtures.manga()
        open<ReaderActivity>(ReaderActivity.newIntent(context, manga, chapter)) {
            Screen(it, it.controller).test()
        }
    }

    /** Without ActivityScenario, which waits for the main thread to be idle: it never is while a video plays. */
    private inline fun <reified A : Activity> open(intent: Intent, test: (A) -> Unit) {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        var activity: A? = null
        eventually(true) {
            activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .firstNotNullOfOrNull { it as? A }
            activity != null
        }
        try {
            test(activity!!)
            assertEquals("The screen should stay open", false, activity!!.isFinishing)
        } finally {
            instrumentation.runOnMainSync { activity?.finishAndRemoveTask() }
            // It saves the position while it closes, into the files that are removed next.
            poll { activity?.isDestroyed != false }
        }
    }

    private inner class Screen(
        val activity: ComponentActivity,
        val controller: ScreenController,
    ) {
        val cursor get() = controller.cursor

        fun glyph() = cursor.glyph?.id

        /** How many characters into the chapter of a novel it is. They take three bytes each. */
        fun offset() = ((glyph() as Pair<*, *>).second as Int) / 3

        /** Presses [key] until the text it needs has loaded. */
        fun enter(situation: Situation, key: Int) {
            poll(INPUT_RETRY_MS) { (onMain { controller.situation } == situation).also { if (!it) press(key) } }
            isIn(situation)
        }

        fun isIn(situation: Situation) = eventually(situation) { controller.situation }

        /** It ignores buttons until then. */
        fun popupLoads() {
            isIn(Situation.DICTIONARY_POPUP)
            enter(Situation.DEFINITION_CURSOR, START)
            press(B)
        }

        /** For what would only change it after a while. */
        fun staysIn(situation: Situation) {
            SystemClock.sleep(STABILITY_WINDOW_MS)
            assertEquals(situation, onMain { controller.situation })
        }

        /** Closes the popup in every way while the cursor waits to look up where it is. */
        fun popupStaysClosed() {
            fun closedBy(close: () -> Unit) {
                press(A)
                popupLoads()
                onMain {
                    // There is nothing to look up at the first step, and the second one has to wait.
                    cursor.perform(ControllerAction.CURSOR_MOVE_AND_RELOOKUP, Direction.DOWN)
                    cursor.perform(ControllerAction.CURSOR_MOVE_AND_RELOOKUP, Direction.UP)
                    close()
                }
                staysIn(Situation.LOOKUP_CURSOR)
            }
            fun touch(action: Int) {
                val time = SystemClock.uptimeMillis()
                // Beside the popup and the text.
                activity.dispatchTouchEvent(MotionEvent.obtain(time, time, action, 1f, device.displayHeight / 2f, 0))
            }
            closedBy { controller.dispatch(KeyEvent(KeyEvent.ACTION_DOWN, B)) }
            closedBy { activity.onBackPressedDispatcher.onBackPressed() }
            closedBy {
                touch(MotionEvent.ACTION_DOWN)
                touch(MotionEvent.ACTION_UP)
            }
        }

        fun isAt(char: Char, situation: Situation? = null) {
            eventually(char) { cursor.glyph?.codePoint?.toChar() }
            situation?.let(::isIn)
        }
    }

    /** Presses [keys], which should send a card to Anki. */
    private fun sends(word: String, selection: String, vararg keys: Int) {
        fixtures.cards.clear()
        press(*keys)
        eventually(mapOf("word" to word, "selection" to selection)) { fixtures.cards.lastOrNull() }
    }

    private fun press(vararg keys: Int) = keys.forEach { key ->
        val inFront = poll { instrumentation.uiAutomation.rootInActiveWindow?.packageName == context.packageName }
        assertEquals("Only this app may get the buttons", true, inFront)
        val down = SystemClock.uptimeMillis()
        send(KeyEvent.ACTION_DOWN, key, down)
        send(KeyEvent.ACTION_UP, key, down)
    }

    private fun send(action: Int, key: Int, down: Long = SystemClock.uptimeMillis()) {
        val event = KeyEvent(
            down, SystemClock.uptimeMillis(), action, key, 0, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_GAMEPAD,
        )
        instrumentation.uiAutomation.injectInputEvent(event, true)
    }

    private fun <T> eventually(expected: T, actual: () -> T) {
        poll { onMain(actual) == expected }
        assertEquals(expected, onMain(actual))
    }

    /** On other threads, the state of the screens can be out of date. */
    private fun <T> onMain(read: () -> T): T {
        var value: Result<T>? = null
        instrumentation.runOnMainSync { value = runCatching(read) }
        return value!!.getOrThrow()
    }

    private fun poll(intervalMs: Long = POLL_INTERVAL_MS, done: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (!done()) {
            if (SystemClock.uptimeMillis() > end) return false
            SystemClock.sleep(intervalMs)
        }
        return true
    }

    private fun tap(text: StringResource) = find(text).click()

    private fun find(text: StringResource): UiObject2 {
        val node = By.text(context.stringResource(text))
        return device.wait(Until.findObject(node), ELEMENT_WAIT_MS)
            ?: checkNotNull(
                device.findObjects(By.scrollable(true)).lastOrNull()
                    ?.scrollUntil(ScrollDirection.DOWN, Until.findObject(node)),
            ) { "Not found: $node" }
    }

    private fun isSelected(tab: StringResource) {
        val node = By.selected(true).hasDescendant(By.text(context.stringResource(tab)))
        assertEquals(true, device.wait(Until.hasObject(node), TIMEOUT_MS))
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
        const val POLL_INTERVAL_MS = 50L
        const val INPUT_RETRY_MS = 200L
        const val PAGE_TURN_SETTLE_MS = 500L
        const val REPEAT_SETTLE_MS = 500L
        const val READING_SAMPLE_MS = 1_000L
        const val STABILITY_WINDOW_MS = 1_000L
        const val ELEMENT_WAIT_MS = 2_000L
        const val A = KeyEvent.KEYCODE_BUTTON_A
        const val B = KeyEvent.KEYCODE_BUTTON_B
        const val X = KeyEvent.KEYCODE_BUTTON_X
        const val Y = KeyEvent.KEYCODE_BUTTON_Y
        const val L1 = KeyEvent.KEYCODE_BUTTON_L1
        const val R1 = KeyEvent.KEYCODE_BUTTON_R1
        const val L2 = KeyEvent.KEYCODE_BUTTON_L2
        const val R2 = KeyEvent.KEYCODE_BUTTON_R2
        const val SELECT = KeyEvent.KEYCODE_BUTTON_SELECT
        const val START = KeyEvent.KEYCODE_BUTTON_START
        const val UP = KeyEvent.KEYCODE_DPAD_UP
        const val DOWN = KeyEvent.KEYCODE_DPAD_DOWN
        const val LEFT = KeyEvent.KEYCODE_DPAD_LEFT
        const val RIGHT = KeyEvent.KEYCODE_DPAD_RIGHT
    }
}
