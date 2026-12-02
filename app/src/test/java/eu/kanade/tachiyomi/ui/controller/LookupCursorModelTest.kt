package eu.kanade.tachiyomi.ui.controller

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LookupCursorModelTest {

    /** Vertical columns laid out right to left, characters top to bottom, 10px cells. */
    private fun verticalModel(vararg columns: String): LookupCursorModel<Int> = LookupCursorModel(
        columns.mapIndexed { column, text ->
            val right = 1000f - column * 10f
            CursorLine(
                key = column,
                glyphs = text.mapIndexed { row, ch ->
                    CursorGlyph(ch.toString(), CursorRect(right - 10f, row * 10f, right, row * 10f + 10f), lookupable = ch !in "、。「」")
                },
                vertical = true,
                group = 0,
            )
        },
    )

    private fun horizontalModel(vararg rows: String): LookupCursorModel<Int> = LookupCursorModel(
        rows.mapIndexed { row, text ->
            CursorLine(
                key = row,
                glyphs = text.mapIndexed { column, ch ->
                    CursorGlyph(ch.toString(), CursorRect(column * 10f, row * 10f, column * 10f + 10f, row * 10f + 10f), lookupable = ch != ' ')
                },
                vertical = false,
                group = 0,
            )
        },
    )

    @Test
    fun spatialDirectionsFollowWritingMode() {
        assertEquals(CursorStep.NEXT_CHAR, ControllerAction.CURSOR_DOWN.cursorStep(vertical = true))
        assertEquals(CursorStep.NEXT_LINE, ControllerAction.CURSOR_LEFT.cursorStep(vertical = true))
        assertEquals(CursorStep.NEXT_CHAR, ControllerAction.CURSOR_RIGHT.cursorStep(vertical = false))
        assertEquals(CursorStep.NEXT_LINE, ControllerAction.CURSOR_DOWN.cursorStep(vertical = false))
        assertNull(ControllerAction.LOOKUP.cursorStep(vertical = true))
    }

    @Test
    fun charStepsSkipPunctuationAndCrossLines() {
        val model = verticalModel("猫が、", "「犬」")
        val start = model.firstLookupable()!!
        assertEquals(CursorPosition(0, 0), start)
        val second = model.stepChar(start, forward = true)!!
        assertEquals(CursorPosition(0, 1), second)
        // Skips "、" at the end of the first column and "「" at the start of the second.
        assertEquals(CursorPosition(1, 1), model.stepChar(second, forward = true))
        assertNull(model.stepChar(CursorPosition(1, 1), forward = true))
        assertNull(model.stepChar(start, forward = false))
    }

    @Test
    fun lineStepsKeepTheSameHeight() {
        val model = verticalModel("あいうえ", "かきくけ")
        assertEquals(CursorPosition(1, 2), model.stepLine(CursorPosition(0, 2), forward = true))
        assertEquals(CursorPosition(0, 3), model.stepLine(CursorPosition(1, 3), forward = false))
        assertNull(model.stepLine(CursorPosition(1, 0), forward = true))
    }

    @Test
    fun readingPositionCountsOnlyLookupableCharactersAndClamps() {
        val model = verticalModel("猫が、", "犬")
        assertEquals(CursorPosition(0, 0), model.readingPosition(0))
        assertEquals(CursorPosition(1, 0), model.readingPosition(2))
        assertEquals(CursorPosition(1, 0), model.readingPosition(500))
        assertEquals(3, model.readableCount)
    }

    @Test
    fun wordStepUsesMatchLengthThenFallsBackToScriptRuns() {
        val model = horizontalModel("食べ物を見る")
        // Dictionary matched "食べ物" (3 characters).
        assertEquals(CursorPosition(0, 3), model.stepWord(CursorPosition(0, 0), forward = true, matchLength = 3))
        // Without a match: kanji run "食" ends at the hiragana "べ".
        assertEquals(CursorPosition(0, 1), model.stepWord(CursorPosition(0, 0), forward = true))
        // Backward goes to the start of the previous run.
        assertEquals(CursorPosition(0, 2), model.stepWord(CursorPosition(0, 3), forward = false))
    }

    @Test
    fun wordStepOnSpacedTextSkipsWholeWords() {
        val model = horizontalModel("the quick fox")
        assertEquals(CursorPosition(0, 4), model.stepWord(CursorPosition(0, 0), forward = true))
        assertEquals(CursorPosition(0, 10), model.stepWord(CursorPosition(0, 4), forward = true))
        assertEquals(CursorPosition(0, 4), model.stepWord(CursorPosition(0, 10), forward = false))
    }

    @Test
    fun textFromStopsAtGroupBoundaries() {
        val model = LookupCursorModel(
            listOf(
                CursorLine(0, listOf(glyph("吾"), glyph("輩")), vertical = true, group = "a"),
                CursorLine(1, listOf(glyph("は")), vertical = true, group = "a"),
                CursorLine(2, listOf(glyph("猫")), vertical = true, group = "b"),
            ),
        )
        assertEquals("吾輩は", model.textFrom(CursorPosition(0, 0)))
    }

    @Test
    fun findReResolvesByKeyAfterRebuild() {
        val model = verticalModel("あいう", "かきく")
        val key = model.keyOf(CursorPosition(1, 2))!!
        val rebuilt = verticalModel("ん", "あいう", "かきく").let { original ->
            LookupCursorModel(original.lines.mapIndexed { i, line -> CursorLine(i - 1, line.glyphs, line.vertical, line.group) })
        }
        assertEquals(CursorPosition(2, 2), rebuilt.find(key))
    }

    @Test
    fun flowLinesSplitColumnsAndParagraphs() {
        fun flow(x: Float, y: Float, group: Int) =
            FlowGlyph(CursorGlyph("字", CursorRect(x, y, x + 10f, y + 10f), true), vertical = true, group = group)
        val lines = buildFlowLines(
            listOf(
                flow(100f, 0f, 0), flow(100f, 10f, 0), // column 1
                flow(90f, 0f, 0), // column 2 (no horizontal overlap)
                flow(90f, 10f, 1), // same place, new paragraph
            ),
        )
        assertEquals(listOf(2, 1, 1), lines.map { it.glyphs.size })
        assertTrue(lines.all { it.vertical })
    }

    @Test
    fun keyedFlowLinesSurviveScrolling() {
        // Two horizontal lines; after scrolling, the first one left the collected window.
        fun flow(id: String, x: Float, y: Float) =
            FlowGlyph(CursorGlyph("a", CursorRect(x, y, x + 10f, y + 10f), true), vertical = false, group = 0, id = id)
        val before = LookupCursorModel(
            buildKeyedFlowLines(listOf(flow("1:0", 0f, 0f), flow("1:1", 10f, 0f), flow("1:2", 0f, 20f), flow("1:3", 10f, 20f))),
        )
        val key = before.keyOf(CursorPosition(1, 1))!!
        val after = LookupCursorModel(
            buildKeyedFlowLines(listOf(flow("1:2", 0f, -80f), flow("1:3", 10f, -80f), flow("1:4", 0f, -60f))),
        )
        assertEquals(CursorPosition(0, 1), after.find(key))
        assertEquals(-80f, after.glyph(after.find(key)!!)!!.rect.top)
    }

    @Test
    fun spacedWordsAreMeasuredWithoutTheDictionary() {
        val model = horizontalModel("hello world")
        assertEquals(5, model.spacedWordLength(CursorPosition(0, 0)))
        assertEquals(3, model.spacedWordLength(CursorPosition(0, 8)))
        // Japanese needs a dictionary match.
        assertNull(horizontalModel("吾輩は猫").spacedWordLength(CursorPosition(0, 0)))
    }

    @Test
    fun wordShapeMergesPerLineAndStopsAtGroup() {
        fun g(x: Float, y: Float) = CursorGlyph("字", CursorRect(x, y, x + 10f, y + 10f), true)
        val model = LookupCursorModel(
            listOf(
                CursorLine(0, listOf(g(0f, 0f), g(10f, 0f)), vertical = false, group = 0),
                CursorLine(1, listOf(g(0f, 20f), g(10f, 20f)), vertical = false, group = 0),
                CursorLine(2, listOf(g(0f, 40f)), vertical = false, group = 1),
            ),
        )
        val wrapped = model.shapeOf(CursorPosition(0, 1), length = 2)!!
        assertEquals(listOf(CursorRect(10f, 0f, 20f, 10f), CursorRect(0f, 20f, 10f, 30f)), wrapped.rects)
        // A match longer than the paragraph never covers the next one.
        val clamped = model.shapeOf(CursorPosition(1, 0), length = 9)!!
        assertEquals(listOf(CursorRect(0f, 20f, 20f, 30f)), clamped.rects)
    }

    @Test
    fun emptyModelWhenNothingIsLookupable() {
        val model = horizontalModel("   ")
        assertTrue(model.isEmpty)
        assertNull(model.firstLookupable())
    }

    @Test
    fun readingEstimateFromSpeed() {
        assertEquals(100, LookupCursorController.charsReadIn(elapsedMillis = 60_000, charsPerHour = 6_000))
        assertEquals(0, LookupCursorController.charsReadIn(elapsedMillis = -5, charsPerHour = 6_000))
    }

    private fun glyph(text: String) = CursorGlyph(text, CursorRect(0f, 0f, 1f, 1f), lookupable = true)
}
