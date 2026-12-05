package eu.kanade.tachiyomi.ui.controller

import android.view.KeyEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ControllerBindingsTest {

    private val player = ControllerContext.PLAYER
    private val cursor = ControllerContext.TEXT_CURSOR
    private val popup = ControllerContext.POPUP

    @Test
    fun blankValueMeansDefaults() {
        val bindings = ControllerBindings.parse("")
        assertEquals(ControllerAction.LOOKUP, bindings.actionFor(cursor, KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(ControllerAction.CURSOR_DOWN, bindings.actionFor(cursor, KeyEvent.KEYCODE_DPAD_DOWN))
    }

    @Test
    fun sameKeyMeansDifferentActionsPerContext() {
        val bindings = ControllerBindings.DEFAULT
        assertEquals(ControllerAction.PLAY_PAUSE, bindings.actionFor(player, KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(ControllerAction.LOOKUP, bindings.actionFor(cursor, KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(ControllerAction.POPUP_BACK, bindings.actionFor(popup, KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(ControllerAction.CLOSE, bindings.actionFor(cursor, KeyEvent.KEYCODE_BUTTON_B))
    }

    @Test
    fun defaultsNeverBindAKeyTwiceInOneContext() {
        ControllerContext.entries.forEach { context ->
            val keys = ControllerAction.availableIn(context).flatMap { it.defaultKeys(context) }
            assertEquals(keys.size, keys.toSet().size, "duplicate default key in $context")
        }
    }

    @Test
    fun defaultsOnlyUseContextsTheActionSupports() {
        ControllerAction.entries.forEach { action ->
            assertTrue(action.contexts.containsAll(action.defaults.keys), "$action has defaults outside its contexts")
        }
    }

    @Test
    fun roundTripsThroughSerialization() {
        val edited = ControllerBindings.DEFAULT
            .withKey(player, ControllerAction.NEXT_EPISODE, KeyEvent.KEYCODE_VOLUME_DOWN)
            .withoutKey(cursor, ControllerAction.LOOKUP, KeyEvent.KEYCODE_ENTER)
        assertEquals(edited, ControllerBindings.parse(edited.serialize()))
    }

    @Test
    fun bindingAKeyMovesItOnlyWithinItsContext() {
        val edited = ControllerBindings.DEFAULT.withKey(cursor, ControllerAction.NEXT_WORD, KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(ControllerAction.NEXT_WORD, edited.actionFor(cursor, KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(false, KeyEvent.KEYCODE_BUTTON_A in edited.keysFor(cursor, ControllerAction.LOOKUP))
        // Other contexts keep their own meaning for the key.
        assertEquals(ControllerAction.PLAY_PAUSE, edited.actionFor(player, KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(ControllerAction.LOOKUP, edited.actionFor(ControllerContext.DEFINITION_CURSOR, KeyEvent.KEYCODE_BUTTON_A))
    }

    @Test
    fun explicitlyUnboundActionsStayUnbound() {
        val parsed = ControllerBindings.parse("TEXT_CURSOR.LOOKUP:|TEXT_CURSOR.CLOSE:${KeyEvent.KEYCODE_BUTTON_B}")
        assertEquals(emptyList<Int>(), parsed.keysFor(cursor, ControllerAction.LOOKUP))
        assertNull(parsed.actionFor(cursor, KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(ControllerAction.LOOKUP, parsed.actionFor(ControllerContext.NOVEL, KeyEvent.KEYCODE_BUTTON_A))
    }

    @Test
    fun slotsMissingFromStoredValueGetUnusedDefaults() {
        // POPUP.MINE is absent and its default key was reassigned: it must not steal it back.
        val parsed = ControllerBindings.parse("POPUP.CLOSE:${KeyEvent.KEYCODE_BUTTON_SELECT}")
        assertEquals(ControllerAction.CLOSE, parsed.actionFor(popup, KeyEvent.KEYCODE_BUTTON_SELECT))
        assertEquals(emptyList<Int>(), parsed.keysFor(popup, ControllerAction.MINE))
        // The same default in another context is unaffected.
        assertEquals(ControllerAction.MINE, parsed.actionFor(ControllerContext.DEFINITION_CURSOR, KeyEvent.KEYCODE_BUTTON_SELECT))
    }

    @Test
    fun invalidSlotsAreIgnored() {
        // PLAY_PAUSE cannot be bound in the novel reader; the v1 format has no context.
        val parsed = ControllerBindings.parse("NOVEL.PLAY_PAUSE:${KeyEvent.KEYCODE_BUTTON_A}|LOOKUP:5")
        assertEquals(ControllerAction.LOOKUP, parsed.actionFor(ControllerContext.NOVEL, KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(ControllerBindings.DEFAULT.serialize(), parsed.serialize())
    }

    private val novel = ControllerContext.NOVEL
    private val novelStack = listOf(ControllerContext.DEFINITION_CURSOR, popup, cursor, novel)

    private fun ControllerBindings.resolveIn(key: Int, situation: ControllerContext) =
        resolve(key, situation, novelStack - situation)

    @Test
    fun onlyTheCurrentSituationFires() {
        // The reported conflict: one key for "next entry" in the popup and "next page" in the novel.
        val key = KeyEvent.KEYCODE_PAGE_DOWN
        val bindings = ControllerBindings.DEFAULT
            .withKey(popup, ControllerAction.POPUP_NEXT_ENTRY, key)
            .withKey(novel, ControllerAction.NEXT_PAGE, key)
        assertEquals(
            KeyResolution.Fire(BindingSlot(popup, ControllerAction.POPUP_NEXT_ENTRY), fallThroughOnDecline = false),
            bindings.resolveIn(key, popup),
        )
        assertEquals(
            KeyResolution.Fire(BindingSlot(novel, ControllerAction.NEXT_PAGE), fallThroughOnDecline = true),
            bindings.resolveIn(key, novel),
        )
    }

    @Test
    fun keysOfOtherSituationsDoNothingUnderAnOverlay() {
        // Page Down turns the page in the reader and the lookup cursor; unbound in the popup, it must do nothing.
        val bindings = ControllerBindings.DEFAULT
        assertNull(bindings.actionFor(popup, KeyEvent.KEYCODE_PAGE_DOWN))
        assertEquals(KeyResolution.Swallow, bindings.resolveIn(KeyEvent.KEYCODE_PAGE_DOWN, popup))
        // The definition cursor does not use the popup's or the lookup cursor's bindings either.
        val unbound = bindings.withoutKey(ControllerContext.DEFINITION_CURSOR, ControllerAction.CURSOR_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(KeyResolution.Swallow, unbound.resolveIn(KeyEvent.KEYCODE_DPAD_DOWN, ControllerContext.DEFINITION_CURSOR))
        // Keys bound nowhere keep their default meaning.
        assertEquals(KeyResolution.Ignore, bindings.resolveIn(KeyEvent.KEYCODE_Q, popup))
    }

    @Test
    fun screenSituationsKeepTheDefaultHandlingForOtherKeys() {
        // Select (Add to Anki) is a popup binding: in the reader itself it keeps its normal meaning.
        assertEquals(KeyResolution.Ignore, ControllerBindings.DEFAULT.resolveIn(KeyEvent.KEYCODE_BUTTON_SELECT, novel))
    }

    @Test
    fun overlaysHaveTheirOwnDefaultsForWhatUsedToFallThrough() {
        val bindings = ControllerBindings.DEFAULT
        assertEquals(ControllerAction.CURSOR_RIGHT, bindings.actionFor(popup, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(ControllerAction.NEXT_WORD, bindings.actionFor(popup, KeyEvent.KEYCODE_BUTTON_X))
        assertEquals(ControllerAction.NEXT_PAGE, bindings.actionFor(cursor, KeyEvent.KEYCODE_BUTTON_R1))
        assertEquals(ControllerAction.NEXT_CHAPTER, bindings.actionFor(cursor, KeyEvent.KEYCODE_BUTTON_R2))
        assertEquals(ControllerAction.TOGGLE_MENU, bindings.actionFor(cursor, KeyEvent.KEYCODE_BUTTON_START))
    }

    @Test
    fun onlyScreenSituationsFallThroughWhenTheirActionDeclines() {
        val inNovel = ControllerBindings.DEFAULT.resolveIn(KeyEvent.KEYCODE_DPAD_DOWN, novel)
        assertEquals(true, (inNovel as KeyResolution.Fire).fallThroughOnDecline)
        val inPopup = ControllerBindings.DEFAULT.resolveIn(KeyEvent.KEYCODE_BUTTON_L2, popup)
        assertEquals(false, (inPopup as KeyResolution.Fire).fallThroughOnDecline)
    }

    @Test
    fun resetRestoresDefaults() {
        val edited = ControllerBindings.DEFAULT
            .withoutKey(cursor, ControllerAction.LOOKUP, KeyEvent.KEYCODE_BUTTON_A)
            .reset(cursor, ControllerAction.LOOKUP)
        assertEquals(ControllerAction.LOOKUP.defaultKeys(cursor), edited.keysFor(cursor, ControllerAction.LOOKUP))

        val cleared = ControllerBindings.DEFAULT
            .withKey(player, ControllerAction.TOGGLE_SUBTITLES, KeyEvent.KEYCODE_S)
            .withoutKey(player, ControllerAction.PLAY_PAUSE, KeyEvent.KEYCODE_BUTTON_A)
            .resetContext(player)
        assertEquals(ControllerBindings.DEFAULT, cleared)
    }
}
