package eu.kanade.tachiyomi.ui.controller

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Screen-space rectangle in pixels. Kept free of Android types so the model is unit-testable. */
data class CursorRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

/**
 * What the overlay draws: one rectangle per visual line the cursor covers (several when a word
 * wraps), in reading order.
 */
data class CursorShape(val rects: List<CursorRect>, val vertical: Boolean)

/** One visible character (a full code point / grapheme the host can look up from). */
data class CursorGlyph(
    val text: String,
    val rect: CursorRect,
    /** A dictionary lookup can start here, i.e. not whitespace or punctuation. */
    val lookupable: Boolean,
)

/**
 * A visual line (a column for vertical text) in reading order.
 *
 * @param key stable identity used to find the cursor again after the model is rebuilt.
 * @param group lines sharing a group form one continuous text (paragraph, OCR block, subtitle
 * event); word lookups never read across a group boundary.
 */
class CursorLine<K>(
    val key: K,
    val glyphs: List<CursorGlyph>,
    val vertical: Boolean,
    val group: Any? = null,
)

data class CursorPosition(val line: Int, val index: Int)

enum class CursorStep { NEXT_CHAR, PREVIOUS_CHAR, NEXT_LINE, PREVIOUS_LINE }

/**
 * Maps a spatial direction to a reading step for the writing mode of the current line.
 * Vertical text is assumed right-to-left (tategaki), horizontal text left-to-right.
 */
fun ControllerAction.cursorStep(vertical: Boolean): CursorStep? = when (this) {
    ControllerAction.CURSOR_DOWN -> if (vertical) CursorStep.NEXT_CHAR else CursorStep.NEXT_LINE
    ControllerAction.CURSOR_UP -> if (vertical) CursorStep.PREVIOUS_CHAR else CursorStep.PREVIOUS_LINE
    ControllerAction.CURSOR_LEFT -> if (vertical) CursorStep.NEXT_LINE else CursorStep.PREVIOUS_CHAR
    ControllerAction.CURSOR_RIGHT -> if (vertical) CursorStep.PREVIOUS_LINE else CursorStep.NEXT_CHAR
    else -> null
}

val CursorStep.isForward: Boolean
    get() = this == CursorStep.NEXT_CHAR || this == CursorStep.NEXT_LINE

/** Immutable snapshot of the text currently on screen, with cursor navigation rules. */
class LookupCursorModel<K>(lines: List<CursorLine<K>>) {

    val lines: List<CursorLine<K>> = lines.filter { it.glyphs.isNotEmpty() }

    /** True when there is nothing a lookup could start from. */
    val isEmpty: Boolean = this.lines.none { line -> line.glyphs.any { it.lookupable } }

    fun line(position: CursorPosition): CursorLine<K>? = lines.getOrNull(position.line)

    fun glyph(position: CursorPosition): CursorGlyph? = line(position)?.glyphs?.getOrNull(position.index)

    fun keyOf(position: CursorPosition): CursorKey<K>? =
        line(position)?.let { CursorKey(it.key, position.index) }

    fun find(key: CursorKey<K>): CursorPosition? {
        val lineIndex = lines.indexOfFirst { it.key == key.line }
        if (lineIndex < 0) return null
        val index = key.index.coerceIn(0, lines[lineIndex].glyphs.lastIndex)
        val position = CursorPosition(lineIndex, index)
        return if (glyph(position)?.lookupable == true) position else nearestLookupable(position)
    }

    fun firstLookupable(): CursorPosition? = firstFrom(CursorPosition(0, 0))?.let {
        if (glyph(it)?.lookupable == true) it else stepChar(it, forward = true)
    }

    fun lastLookupable(): CursorPosition? {
        val lastLine = lines.lastIndex.takeIf { it >= 0 } ?: return null
        val last = CursorPosition(lastLine, lines[lastLine].glyphs.lastIndex)
        return if (glyph(last)?.lookupable == true) last else stepChar(last, forward = false)
    }

    /**
     * The [charsRead]-th lookupable character in reading order (0-based), clamped to the last one.
     * Used to drop the cursor where the reader probably is.
     */
    fun readingPosition(charsRead: Int): CursorPosition? {
        var remaining = charsRead.coerceAtLeast(0)
        var last: CursorPosition? = null
        lines.forEachIndexed { lineIndex, line ->
            line.glyphs.forEachIndexed { index, glyph ->
                if (glyph.lookupable) {
                    val position = CursorPosition(lineIndex, index)
                    if (remaining == 0) return position
                    remaining--
                    last = position
                }
            }
        }
        return last
    }

    /** Number of lookupable characters, i.e. the length [readingPosition] indexes into. */
    val readableCount: Int = this.lines.sumOf { line -> line.glyphs.count { it.lookupable } }

    fun step(position: CursorPosition, step: CursorStep): CursorPosition? = when (step) {
        CursorStep.NEXT_CHAR -> stepChar(position, forward = true)
        CursorStep.PREVIOUS_CHAR -> stepChar(position, forward = false)
        CursorStep.NEXT_LINE -> stepLine(position, forward = true)
        CursorStep.PREVIOUS_LINE -> stepLine(position, forward = false)
    }

    /** Next/previous lookupable character in reading order, or null at the edge. */
    fun stepChar(position: CursorPosition, forward: Boolean): CursorPosition? {
        var current = position
        while (true) {
            current = (if (forward) next(current) else previous(current)) ?: return null
            if (glyph(current)?.lookupable == true) return current
        }
    }

    /**
     * Moves to the adjacent line that has lookupable text, keeping the cursor at the same height
     * (vertical text) or horizontal offset (horizontal text) as closely as possible.
     */
    fun stepLine(position: CursorPosition, forward: Boolean): CursorPosition? {
        val origin = glyph(position) ?: return null
        var lineIndex = position.line
        while (true) {
            lineIndex += if (forward) 1 else -1
            val line = lines.getOrNull(lineIndex) ?: return null
            val best = line.glyphs.withIndex()
                .filter { it.value.lookupable }
                .minByOrNull { (_, glyph) ->
                    if (line.vertical) abs(glyph.rect.centerY - origin.rect.centerY) else abs(glyph.rect.centerX - origin.rect.centerX)
                }
            if (best != null) return CursorPosition(lineIndex, best.index)
        }
    }

    /**
     * Word navigation.
     *
     * Forward: when the dictionary matched [matchLength] characters at the cursor, skip exactly
     * that word; otherwise skip the run of characters sharing the cursor's script (kanji,
     * hiragana, katakana, letters...). Backward always jumps to the start of the previous run.
     */
    fun stepWord(position: CursorPosition, forward: Boolean, matchLength: Int? = null): CursorPosition? {
        if (forward) {
            var current = position
            if (matchLength != null && matchLength > 0) {
                repeat(matchLength) {
                    current = next(current) ?: return null
                }
                return if (glyph(current)?.lookupable == true) current else stepChar(current, forward = true)
            }
            val cls = glyph(position)?.let { charClass(it.text) } ?: return null
            while (true) {
                val candidate = next(current) ?: return null
                val candidateGlyph = glyph(candidate) ?: return null
                if (!candidateGlyph.lookupable || charClass(candidateGlyph.text) != cls || !sameGroup(current, candidate)) {
                    return if (candidateGlyph.lookupable) candidate else stepChar(candidate, forward = true)
                }
                current = candidate
            }
        } else {
            var current = stepChar(position, forward = false) ?: return null
            val cls = glyph(current)?.let { charClass(it.text) } ?: return current
            while (true) {
                val candidate = previous(current) ?: return current
                val candidateGlyph = glyph(candidate) ?: return current
                if (!candidateGlyph.lookupable || charClass(candidateGlyph.text) != cls || !sameGroup(current, candidate)) {
                    return current
                }
                current = candidate
            }
        }
    }

    /**
     * Length of the word starting at [position] in text separated by spaces (letters, digits,
     * apostrophes...), or null for scripts written without spaces, where only a dictionary match
     * can tell where the word ends.
     */
    fun spacedWordLength(position: CursorPosition): Int? {
        val cls = glyph(position)?.let { charClass(it.text) } ?: return null
        if (cls != CharClass.WORD && cls != CharClass.HANGUL) return null
        var length = 1
        var current = position
        while (true) {
            val candidate = next(current) ?: return length
            val candidateGlyph = glyph(candidate) ?: return length
            if (charClass(candidateGlyph.text) != cls || !sameGroup(current, candidate)) return length
            length++
            current = candidate
        }
    }

    /**
     * The cursor outline for [length] characters from [position] (stopping at the end of its
     * group), merged into one rectangle per visual line.
     */
    fun shapeOf(position: CursorPosition, length: Int = 1): CursorShape? {
        val first = glyph(position) ?: return null
        val rects = mutableListOf<CursorRect>()
        var lineRect = first.rect
        var lineIndex = position.line
        var current = position
        for (step in 1 until length) {
            val candidate = next(current) ?: break
            if (!sameGroup(position, candidate)) break
            val rect = glyph(candidate)?.rect ?: break
            if (candidate.line != lineIndex) {
                rects += lineRect
                lineRect = rect
                lineIndex = candidate.line
            } else {
                lineRect = CursorRect(
                    min(lineRect.left, rect.left),
                    min(lineRect.top, rect.top),
                    max(lineRect.right, rect.right),
                    max(lineRect.bottom, rect.bottom),
                )
            }
            current = candidate
        }
        rects += lineRect
        return CursorShape(rects, vertical = lines[position.line].vertical)
    }

    /** Up to [maxChars] characters of continuous text starting at [position], for match lookups. */
    fun textFrom(position: CursorPosition, maxChars: Int = 24): String = buildString {
        var current: CursorPosition? = position
        var count = 0
        while (current != null && count < maxChars) {
            if (current != position && !sameGroup(position, current)) break
            append(glyph(current)?.text.orEmpty())
            count++
            current = next(current)
        }
    }

    private fun sameGroup(a: CursorPosition, b: CursorPosition): Boolean {
        val lineA = lines[a.line]
        val lineB = lines[b.line]
        return a.line == b.line || (lineA.group != null && lineA.group == lineB.group)
    }

    private fun next(position: CursorPosition): CursorPosition? {
        val line = lines.getOrNull(position.line) ?: return null
        if (position.index + 1 < line.glyphs.size) return position.copy(index = position.index + 1)
        return if (position.line + 1 < lines.size) CursorPosition(position.line + 1, 0) else null
    }

    private fun previous(position: CursorPosition): CursorPosition? {
        if (position.index > 0) return position.copy(index = position.index - 1)
        val lineIndex = position.line - 1
        if (lineIndex < 0) return null
        return CursorPosition(lineIndex, lines[lineIndex].glyphs.lastIndex)
    }

    private fun firstFrom(position: CursorPosition): CursorPosition? =
        if (glyph(position) != null) position else null

    private fun nearestLookupable(position: CursorPosition): CursorPosition? =
        stepChar(position, forward = true) ?: stepChar(position, forward = false)
}

data class CursorKey<K>(val line: K, val index: Int)

internal enum class CharClass { KANJI, HIRAGANA, KATAKANA, HANGUL, WORD, OTHER }

internal fun charClass(text: String): CharClass {
    if (text.isEmpty()) return CharClass.OTHER
    val cp = text.codePointAt(0)
    return when {
        cp in 0x3041..0x309F -> CharClass.HIRAGANA
        cp in 0x30A0..0x30FF || cp in 0x31F0..0x31FF || cp in 0xFF66..0xFF9F -> CharClass.KATAKANA
        cp == 0x3005 || cp == 0x3006 || cp == 0x3007 || cp == 0x303B ||
            Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN -> CharClass.KANJI
        Character.UnicodeScript.of(cp) == Character.UnicodeScript.HANGUL -> CharClass.HANGUL
        Character.isLetterOrDigit(cp) || cp == '\''.code || cp == '-'.code -> CharClass.WORD
        else -> CharClass.OTHER
    }
}

/** A glyph in document order before it is split into visual lines. */
data class FlowGlyph(
    val glyph: CursorGlyph,
    val vertical: Boolean,
    /** Paragraph / block identity; a new group always starts a new line. */
    val group: Int,
    /** Stable identity of the glyph, used as the key of the line it starts (see [buildKeyedFlowLines]). */
    val id: Any? = null,
)

/**
 * Splits glyphs that arrive in reading order into visual lines (columns for vertical text):
 * a new line starts when the paragraph or writing mode changes, or when the next glyph no
 * longer overlaps the current line on the cross axis.
 */
fun buildFlowLines(glyphs: List<FlowGlyph>): List<CursorLine<Int>> = buildFlowLinesWith(glyphs) { index, _ -> index }

/**
 * Like [buildFlowLines], keyed by the [FlowGlyph.id] of each line's first glyph, so the cursor
 * finds its line again after the text scrolled and the visible window changed.
 */
fun buildKeyedFlowLines(glyphs: List<FlowGlyph>): List<CursorLine<Any>> =
    buildFlowLinesWith(glyphs) { index, first -> first.id ?: index }

private fun <K> buildFlowLinesWith(glyphs: List<FlowGlyph>, keyOf: (Int, FlowGlyph) -> K): List<CursorLine<K>> {
    val lines = mutableListOf<CursorLine<K>>()
    var current = mutableListOf<CursorGlyph>()
    var currentFirst: FlowGlyph? = null
    var currentVertical = false
    var currentGroup = Int.MIN_VALUE
    var crossStart = 0f
    var crossEnd = 0f

    fun flush() {
        val first = currentFirst
        if (current.isNotEmpty() && first != null) {
            lines += CursorLine(key = keyOf(lines.size, first), glyphs = current, vertical = currentVertical, group = currentGroup)
        }
        current = mutableListOf()
        currentFirst = null
    }

    glyphs.forEach { flow ->
        val rect = flow.glyph.rect
        val start = if (flow.vertical) rect.left else rect.top
        val end = if (flow.vertical) rect.right else rect.bottom
        val sameLine = current.isNotEmpty() &&
            flow.group == currentGroup &&
            flow.vertical == currentVertical &&
            run {
                val overlap = min(end, crossEnd) - max(start, crossStart)
                val size = min(end - start, crossEnd - crossStart).coerceAtLeast(1f)
                overlap >= size * 0.4f
            }
        if (!sameLine) {
            flush()
            currentVertical = flow.vertical
            currentGroup = flow.group
            crossStart = start
            crossEnd = end
        } else {
            crossStart = min(crossStart, start)
            crossEnd = max(crossEnd, end)
        }
        if (current.isEmpty()) currentFirst = flow
        current += flow.glyph
    }
    flush()
    return lines
}
