package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ControllerBindingsTest {

    private val hold = Trigger(listOf(KeyEvent.KEYCODE_BUTTON_SELECT), TriggerType.HOLD)

    @Test
    fun `only situations that differ from the defaults are kept`() {
        val popup = DefaultBindings.getValue(Situation.DICTIONARY_POPUP)
        val changed = emptyMap<Situation, SituationBindings>()
            .with(Situation.DICTIONARY_POPUP, popup + (ControllerAction.ANKI_ADD to hold))
        changed.of(Situation.DICTIONARY_POPUP)[ControllerAction.ANKI_ADD] shouldBe hold
        changed.with(Situation.DICTIONARY_POPUP, popup).shouldBeEmpty()
    }

    @Test
    fun `an inherited action comes from the nearest parent, in the readers or in the player`() {
        val moved = Trigger(listOf(KeyEvent.KEYCODE_BUTTON_THUMBL))
        val cursor = DefaultBindings.getValue(Situation.LOOKUP_CURSOR)
        val bindings = emptyMap<Situation, SituationBindings>()
            .with(Situation.LOOKUP_CURSOR, cursor + (ControllerAction.PAGE_PREV to moved))
        bindings.inherited(Situation.DICTIONARY_POPUP, ControllerAction.PAGE_PREV) shouldBe moved
        bindings.inherited(Situation.DICTIONARY_POPUP, ControllerAction.SUBTITLE_REPLAY) shouldBe
            DefaultBindings.getValue(Situation.PLAYER)[ControllerAction.SUBTITLE_REPLAY]
        bindings.inherited(Situation.READER, ControllerAction.PAGE_PREV) shouldBe null
    }

    @Test
    fun `a hold converts the presses of its situation and those below it`() {
        val bindings = emptyMap<Situation, SituationBindings>().with(
            Situation.DICTIONARY_POPUP,
            DefaultBindings.getValue(Situation.DICTIONARY_POPUP) + (ControllerAction.ANKI_ADD to hold),
        )
        Situation.entries.filter(bindings::convertsPresses) shouldBe
            listOf(Situation.DICTIONARY_POPUP, Situation.DEFINITION_CURSOR, Situation.DEFINITION_SELECTION)
    }

    @Test
    fun `every action can be bound somewhere, and shows up once per situation`() {
        Situation.entries.flatMap { it.actions().getValue(it) }.toSet() shouldBe ControllerAction.entries.toSet()
        Situation.entries.forEach { situation ->
            val actions = situation.actions().values.flatten()
            actions.toSet().size shouldBe actions.size
        }
    }
}
