package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ControllerBindingsTest {

    @Test
    fun blankValueMeansDefaults() {
        val bindings = ControllerBindings.parse("")
        assertEquals(ControllerAction.LOOKUP, bindings.actionFor(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(ControllerAction.CURSOR_DOWN, bindings.actionFor(KeyEvent.KEYCODE_DPAD_DOWN))
    }

    @Test
    fun roundTripsThroughSerialization() {
        val edited = ControllerBindings.DEFAULT
            .withKey(ControllerAction.NEXT_PAGE, KeyEvent.KEYCODE_VOLUME_DOWN)
            .withoutKey(ControllerAction.LOOKUP, KeyEvent.KEYCODE_ENTER)
        assertEquals(edited, ControllerBindings.parse(edited.serialize()))
    }

    @Test
    fun bindingAKeyMovesItFromItsPreviousAction() {
        val edited = ControllerBindings.DEFAULT.withKey(ControllerAction.MINE, KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(ControllerAction.MINE, edited.actionFor(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(false, KeyEvent.KEYCODE_BUTTON_A in edited.keysFor(ControllerAction.LOOKUP))
    }

    @Test
    fun explicitlyUnboundActionsStayUnbound() {
        val parsed = ControllerBindings.parse("LOOKUP:|CLOSE:${KeyEvent.KEYCODE_BUTTON_B}")
        assertEquals(emptyList<Int>(), parsed.keysFor(ControllerAction.LOOKUP))
        assertNull(parsed.actionFor(KeyEvent.KEYCODE_BUTTON_A))
    }

    @Test
    fun actionsMissingFromStoredValueGetUnusedDefaults() {
        // MINE is absent and its default key was reassigned to CLOSE: it must not steal it back.
        val parsed = ControllerBindings.parse("CLOSE:${KeyEvent.KEYCODE_BUTTON_SELECT}")
        assertEquals(ControllerAction.CLOSE, parsed.actionFor(KeyEvent.KEYCODE_BUTTON_SELECT))
        assertEquals(emptyList<Int>(), parsed.keysFor(ControllerAction.MINE))
        assertEquals(ControllerAction.LOOKUP, parsed.actionFor(KeyEvent.KEYCODE_BUTTON_A))
    }

    @Test
    fun resetRestoresDefaultsForOneAction() {
        val edited = ControllerBindings.DEFAULT
            .withoutKey(ControllerAction.LOOKUP, KeyEvent.KEYCODE_BUTTON_A)
            .reset(ControllerAction.LOOKUP)
        assertEquals(ControllerAction.LOOKUP.defaultKeys, edited.keysFor(ControllerAction.LOOKUP))
    }
}
