package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent.KEYCODE_BUTTON_A
import android.view.KeyEvent.KEYCODE_BUTTON_B
import android.view.KeyEvent.KEYCODE_BUTTON_L1
import android.view.KeyEvent.KEYCODE_BUTTON_L2
import android.view.KeyEvent.KEYCODE_BUTTON_R1
import android.view.KeyEvent.KEYCODE_BUTTON_X
import android.view.KeyEvent.KEYCODE_DPAD_LEFT
import android.view.KeyEvent.KEYCODE_VOLUME_UP
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference

class ControllerInputTest {

    private val enabled = InMemoryPreference("pref_controller_enabled", true, false)
    private val bindings = InMemoryPreference<ControllerBindings>("pref_controller_bindings", null, emptyMap())
    private val preferences = ControllerPreferences(InMemoryPreferenceStore(sequenceOf(enabled, bindings)))
    private val fired = mutableListOf<Pair<ControllerAction, Direction?>>()
    private val scheduled = mutableListOf<Pair<Long, () -> Unit>>()
    private var situation: Situation? = Situation.READER
    private var ignored = emptySet<ControllerAction>()

    private fun input(inPlayer: Boolean = false) = ControllerInput(
        preferences = preferences,
        inPlayer = inPlayer,
        schedule = { delay, block -> scheduled += delay to block },
        situation = { situation },
        perform = { action, direction ->
            fired += action to direction
            action !in ignored
        },
    )

    private fun bind(situation: Situation, vararg changes: Pair<ControllerAction, Trigger?>) {
        bindings.set(bindings.get() + (situation to DefaultBindings.getValue(situation) + changes))
    }

    @Test
    fun `nothing is used while the master switch is off`() {
        enabled.set(false)
        val input = input()
        input.onDown(KEYCODE_BUTTON_A, 0) shouldBe false
        input.onUp(KEYCODE_BUTTON_A, 10) shouldBe false
        fired.shouldBeEmpty()
    }

    @Test
    fun `an unbound key passes through on press and release`() {
        val input = input()
        input.onDown(KEYCODE_VOLUME_UP, 0) shouldBe false
        input.onUp(KEYCODE_VOLUME_UP, 10) shouldBe false
    }

    @Test
    fun `an action that does not apply lets the whole key press through`() {
        ignored = ControllerAction.entries.toSet()
        val input = input()
        input.onDown(KEYCODE_DPAD_LEFT, 0) shouldBe false
        input.onUp(KEYCODE_DPAD_LEFT, 10) shouldBe false
    }

    @Test
    fun `a button without a use does nothing, rather than what Android would do with it`() {
        bind(Situation.APP, ControllerAction.NAV_BACK to null)
        val input = input()
        input.onDown(KEYCODE_BUTTON_B, 0) shouldBe true
        input.onDown(KEYCODE_BUTTON_B, 500, repeatCount = 1) shouldBe true
        input.onUp(KEYCODE_BUTTON_B, 550) shouldBe true
        fired.shouldBeEmpty()
    }

    @Test
    fun `an action that does not apply falls back to the parent's use of the button`() {
        ignored = setOf(ControllerAction.CURSOR_SHOW)
        input().onDown(KEYCODE_BUTTON_A, 0) shouldBe true
        fired.last().first shouldBe ControllerAction.NAV_ACTIVATE
    }

    @Test
    fun `the release belongs to the situation the press started in`() {
        val input = input()
        input.onDown(KEYCODE_BUTTON_A, 0) shouldBe true
        situation = Situation.DICTIONARY_POPUP
        input.onUp(KEYCODE_BUTTON_A, 10) shouldBe true
        fired.shouldContainExactly(ControllerAction.CURSOR_SHOW to null)
    }

    @Test
    fun `the nearest situation wins a shared button and other actions are inherited`() {
        val input = input()
        situation = Situation.LOOKUP_CURSOR
        input.onDown(KEYCODE_BUTTON_L1, 0)
        input.onDown(KEYCODE_BUTTON_B, 1000)
        situation = Situation.DEFINITION_CURSOR
        input.onDown(KEYCODE_BUTTON_L1, 2000)
        fired.map { it.first }.shouldContainExactly(
            ControllerAction.PAGE_PREV_FOLLOW,
            ControllerAction.CURSOR_HIDE,
            ControllerAction.POPUP_SCROLL_UP,
        )
    }

    @Test
    fun `a disabled action does not come back from the parent`() {
        bind(Situation.LOOKUP_CURSOR, ControllerAction.PAGE_PREV_FOLLOW to null, ControllerAction.PAGE_PREV to null)
        situation = Situation.LOOKUP_CURSOR
        input().onDown(KEYCODE_BUTTON_L1, 0)
        fired.shouldContainExactly(ControllerAction.TAB_PREV to null)
    }

    @Test
    fun `the popup inherits from the player cursor inside the player`() {
        Situation.DICTIONARY_POPUP.chain(inPlayer = true).shouldContainExactly(
            Situation.DICTIONARY_POPUP,
            Situation.PLAYER_LOOKUP_CURSOR,
            Situation.PLAYER,
            Situation.APP,
        )
    }

    @Test
    fun `directional actions report which input was pressed`() {
        situation = Situation.LOOKUP_CURSOR
        input().onDown(KEYCODE_DPAD_LEFT, 0)
        fired.shouldContainExactly(ControllerAction.CURSOR_MOVE to Direction.LEFT)
    }

    @Test
    fun `held movement repeats at a limited rate and held page turns do not`() {
        val input = input()
        situation = Situation.LOOKUP_CURSOR
        input.onDown(KEYCODE_DPAD_LEFT, 0)
        input.onDown(KEYCODE_DPAD_LEFT, 500, repeatCount = 1) shouldBe true
        input.onDown(KEYCODE_DPAD_LEFT, 550, repeatCount = 2) shouldBe true
        input.onDown(KEYCODE_DPAD_LEFT, 600, repeatCount = 3) shouldBe true
        fired.size shouldBe 3
        input.onDown(KEYCODE_BUTTON_R1, 1000)
        input.onDown(KEYCODE_BUTTON_R1, 1500, repeatCount = 1) shouldBe true
        fired.size shouldBe 4
    }

    @Test
    fun `a hold makes presses wait for the release`() {
        bind(
            Situation.READER,
            ControllerAction.CHAPTER_PREV to Trigger(listOf(KEYCODE_BUTTON_A), TriggerType.HOLD),
        )
        val input = input()
        input.onDown(KEYCODE_BUTTON_A, 0) shouldBe true
        fired.shouldBeEmpty()
        input.onUp(KEYCODE_BUTTON_A, 100)
        scheduled.single().second()
        fired.shouldContainExactly(ControllerAction.CURSOR_SHOW to null)
    }

    @Test
    fun `a hold fires at its threshold and swallows the tap`() {
        bind(
            Situation.READER,
            ControllerAction.CHAPTER_PREV to Trigger(listOf(KEYCODE_BUTTON_A), TriggerType.HOLD, holdMs = 250),
        )
        val input = input()
        input.onDown(KEYCODE_BUTTON_A, 0)
        scheduled.single().first shouldBe 250L
        scheduled.single().second()
        input.onUp(KEYCODE_BUTTON_A, 300) shouldBe true
        fired.shouldContainExactly(ControllerAction.CHAPTER_PREV to null)
    }

    @Test
    fun `a hold can fire on release instead`() {
        bind(
            Situation.READER,
            ControllerAction.CHAPTER_PREV to
                Trigger(listOf(KEYCODE_BUTTON_A), TriggerType.HOLD, fireOn = HoldFireOn.RELEASE),
        )
        val input = input()
        input.onDown(KEYCODE_BUTTON_A, 0)
        scheduled.shouldBeEmpty()
        input.onUp(KEYCODE_BUTTON_A, 400)
        fired.shouldContainExactly(ControllerAction.CHAPTER_PREV to null)
    }

    @Test
    fun `a release trigger hides the parent's press on the same button`() {
        bind(
            Situation.LOOKUP_CURSOR,
            ControllerAction.PAGE_PREV_FOLLOW to Trigger(listOf(KEYCODE_BUTTON_L1), TriggerType.RELEASE),
        )
        situation = Situation.LOOKUP_CURSOR
        val input = input()
        input.onDown(KEYCODE_BUTTON_L1, 0) shouldBe true
        fired.shouldBeEmpty()
        input.onUp(KEYCODE_BUTTON_L1, 50) shouldBe true
        fired.shouldContainExactly(ControllerAction.PAGE_PREV_FOLLOW to null)
    }

    @Test
    fun `a combo beats its buttons' own actions`() {
        bind(
            Situation.READER,
            ControllerAction.CHAPTER_PREV to Trigger(listOf(KEYCODE_BUTTON_L1, KEYCODE_BUTTON_X), TriggerType.COMBO),
        )
        val input = input()
        input.onDown(KEYCODE_BUTTON_L1, 0)
        input.onDown(KEYCODE_BUTTON_X, 100) shouldBe true
        input.onUp(KEYCODE_BUTTON_L1, 200) shouldBe true
        input.onUp(KEYCODE_BUTTON_X, 210) shouldBe true
        fired.shouldContainExactly(ControllerAction.CHAPTER_PREV to null)
    }

    @Test
    fun `buttons pressed too far apart are not a combo`() {
        bind(
            Situation.READER,
            ControllerAction.CHAPTER_NEXT to Trigger(listOf(KEYCODE_BUTTON_L1, KEYCODE_BUTTON_L2), TriggerType.COMBO),
        )
        val input = input()
        input.onDown(KEYCODE_BUTTON_L1, 0)
        input.onDown(KEYCODE_BUTTON_L2, 400)
        input.onUp(KEYCODE_BUTTON_L2, 450)
        fired.shouldContainExactly(ControllerAction.CHAPTER_PREV to null)
    }

    @Test
    fun `every default uses a button once per situation`() {
        DefaultBindings.values.forEach { situation ->
            val inputs = situation.values.filterNotNull().flatMap { it.inputs }
            inputs shouldBe inputs.distinct()
        }
    }

    @Test
    fun `a release without a press counts as a press`() {
        input().onUp(KEYCODE_DPAD_LEFT, 0) shouldBe true
        fired.shouldContainExactly(ControllerAction.CURSOR_SHOW_OR_PAGE_TURN to Direction.LEFT)
    }

    @Test
    fun `a held button whose press was missed starts with its first repeat`() {
        situation = Situation.LOOKUP_CURSOR
        val input = input()
        input.onDown(KEYCODE_DPAD_LEFT, 500, repeatCount = 1) shouldBe true
        input.onDown(KEYCODE_DPAD_LEFT, 600, repeatCount = 2) shouldBe true
        input.onUp(KEYCODE_DPAD_LEFT, 650) shouldBe true
        fired.map { it.first }.shouldContainExactly(ControllerAction.CURSOR_MOVE, ControllerAction.CURSOR_MOVE)
    }

    @Test
    fun `a button left to others stays theirs until it is released`() {
        ignored = ControllerAction.entries.toSet()
        val input = input()
        input.onDown(KEYCODE_DPAD_LEFT, 0) shouldBe false
        ignored = emptySet()
        input.onDown(KEYCODE_DPAD_LEFT, 500, repeatCount = 1) shouldBe false
        input.onUp(KEYCODE_DPAD_LEFT, 550) shouldBe false
        input.onDown(KEYCODE_DPAD_LEFT, 600) shouldBe true
    }
}
