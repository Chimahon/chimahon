package eu.kanade.tachiyomi.ui.controller

import android.app.Activity
import android.content.Intent
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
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
        press(DOWN)
        isAt('は')
        press(R2, R2, R2)
        isAt('図')
        press(L2)
        isAt('な')

        // Up to the end of the page and over it, and back.
        press(X)
        isIn(Situation.READER_PLAYER)
        press(R1)
        press(A)
        isIn(Situation.LOOKUP_CURSOR)
        val second = onMain { glyph() }
        press(UP)
        eventually(true) { glyph() != second }
        press(DOWN)
        eventually(second) { glyph() }

        press(B)
        isIn(Situation.READER_PLAYER)
        press(R2, R2)
        press(A)
        isAt('外', Situation.LOOKUP_CURSOR)
        // The longest word in the dictionary, not the one the system sees.
        press(R2)
        isAt('が')
    }

    @Test
    fun popup() = openNovel {
        enter(Situation.LOOKUP_CURSOR, A)
        press(R2, R2, R2, R2)
        isAt('図')
        press(A)
        isIn(Situation.DICTIONARY_POPUP)

        // The cursor inside the definition: library 本を読む所
        enter(Situation.DEFINITION_CURSOR, START)
        press(START)
        isIn(Situation.DEFINITION_SELECTION)
        press(B)
        isIn(Situation.DEFINITION_CURSOR)
        // From the headword over the name of the dictionary.
        press(Y, Y, Y, A)
        isIn(Situation.DICTIONARY_POPUP)
        press(B)
        isIn(Situation.DICTIONARY_POPUP)

        // The popup follows the cursor of the page.
        press(UP)
        isAt('な', Situation.DICTIONARY_POPUP)
        press(B)
        isIn(Situation.LOOKUP_CURSOR)
        press(B)
        isIn(Situation.READER_PLAYER)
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
    fun manga() {
        val (manga, chapter) = fixtures.manga()
        open<ReaderActivity>(ReaderActivity.newIntent(context, manga, chapter)) { activity ->
            Screen(activity.cursor, activity.controller).apply {
                enter(Situation.LOOKUP_CURSOR, A)
                isAt('猫')
                eventually(true) { cursor.nextBox(forward = true) != null }
                press(LEFT)
                isAt('図')
                press(SELECT)
                isAt('猫')
                press(START)
                isAt('図')
                press(A)
                isIn(Situation.DICTIONARY_POPUP)
                press(B)
                isIn(Situation.LOOKUP_CURSOR)
                // Over the page without text.
                press(R1)
                press(R1)
                isAt('外')
                press(B)
                isIn(Situation.READER_PLAYER)
            }
        }
    }

    @Test
    fun player() {
        val intent = PlayerActivity.newStandaloneIntent(context, fixtures.video().toUri())
        open<PlayerActivity>(intent) { activity ->
            Screen(activity.cursor, activity.controller).apply {
                enter(Situation.PLAYER_LOOKUP_CURSOR, Y)
                isAt('猫')
                press(A)
                isIn(Situation.DICTIONARY_POPUP)
                press(B)
                isIn(Situation.PLAYER_LOOKUP_CURSOR)
                press(R1)
                isAt('外', Situation.PLAYER_LOOKUP_CURSOR)
                press(B)
                isIn(Situation.READER_PLAYER)
            }
        }
    }

    @Test
    fun homeTabs() {
        openHome {
            isSelected(MR.strings.label_library)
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
            tap(KMR.strings.controller_action_cursor_show)
            // The dialog names the button once it has it.
            poll(200) { device.hasObject(By.text("Y")).also { if (!it) press(Y) } }
            tap(MR.strings.action_save)
            eventually(listOf(Y)) {
                val reader = fixtures.preferences.bindings().get().of(Situation.READER_PLAYER)
                reader[ControllerAction.CURSOR_SHOW]?.inputs
            }
        }
        openNovel {
            enter(Situation.LOOKUP_CURSOR, Y)
        }
    }

    private fun openHome(test: () -> Unit) =
        open<MainActivity>(Intent(context, MainActivity::class.java)) { test() }

    private fun openNovel(test: Screen.() -> Unit) {
        val intent = Intent(context, ChimaReaderActivity::class.java)
            .putExtra("extra_book_dir", fixtures.book().path)
        open<ChimaReaderActivity>(intent) { Screen(it.cursor, it.controller).test() }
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

    private inner class Screen(val cursor: LookupCursor, val controller: ControllerInput) {
        fun glyph() = cursor.glyph?.id

        /** Presses [key] until the text it needs has loaded. */
        fun enter(situation: Situation, key: Int) {
            poll(200) { (onMain(controller.situation) == situation).also { if (!it) press(key) } }
            isIn(situation)
        }

        fun isIn(situation: Situation) = eventually(situation) { controller.situation() }

        fun isAt(char: Char, situation: Situation? = null) {
            eventually(char) { cursor.glyph?.codePoint?.toChar() }
            situation?.let(::isIn)
        }
    }

    private fun press(vararg keys: Int) = keys.forEach { key ->
        val inFront = poll { instrumentation.uiAutomation.rootInActiveWindow?.packageName == context.packageName }
        assertEquals("Only this app may get the buttons", true, inFront)
        val down = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val event = KeyEvent(
                down, SystemClock.uptimeMillis(), action, key, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_GAMEPAD,
            )
            instrumentation.uiAutomation.injectInputEvent(event, true)
        }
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

    private fun poll(intervalMs: Long = 50, done: () -> Boolean): Boolean {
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
        return device.wait(Until.findObject(node), 2_000)
            ?: checkNotNull(
                device.findObject(By.scrollable(true))
                    ?.scrollUntil(ScrollDirection.DOWN, Until.findObject(node)),
            ) { "Not found: $node" }
    }

    private fun isSelected(tab: StringResource) {
        val node = By.selected(true).hasDescendant(By.text(context.stringResource(tab)))
        assertEquals(true, device.wait(Until.hasObject(node), TIMEOUT_MS))
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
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
    }
}
