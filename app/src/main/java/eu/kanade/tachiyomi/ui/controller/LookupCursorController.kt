package eu.kanade.tachiyomi.ui.controller

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Drives a keyboard/controller "lookup cursor" over whatever text a reader currently shows.
 *
 * The same logic serves the novel reader (WebView text), the manga reader (OCR blocks) and the
 * anime player (subtitle glyphs); each supplies a [Host] that knows how to read its text and how
 * to open its dictionary popup. Actions are processed sequentially on the caller's scope so
 * held-down keys and asynchronous text snapshots cannot interleave.
 */
class LookupCursorController<K>(
    private val scope: CoroutineScope,
    private val host: Host<K>,
    private val preferences: ControllerPreferences = Injekt.get(),
) {
    interface Host<K> {
        /** Cheap synchronous check: is there any text a cursor could land on right now? */
        fun hasText(): Boolean

        /** Snapshot of the on-screen text, or null when unavailable. */
        suspend fun loadModel(): LookupCursorModel<K>?

        /** Rebuild the snapshot for every action because geometry can change freely. */
        val rebuildOnEveryAction: Boolean get() = false

        /** Opens the dictionary popup for the text starting at [position]. */
        fun lookupAt(model: LookupCursorModel<K>, position: CursorPosition)

        val isPopupVisible: Boolean
        fun dismissPopup()
        fun navigatePopup(delta: Int)
        fun mineFromPopup()

        /**
         * How many characters of [model] the user has probably read already, or null when unknown.
         * Called only when the cursor is first shown on a screen.
         */
        fun estimateCharsRead(model: LookupCursorModel<K>): Int?

        /** Returns false when the action does not apply (e.g. last subtitle). */
        fun turnPage(forward: Boolean): Boolean
        fun toggleMenu(): Boolean

        /** Length of the dictionary match for [text], used by word navigation. */
        suspend fun matchLength(text: String): Int? = null
    }

    private sealed interface Command {
        data class Action(val action: ControllerAction) : Command
        data object Reveal : Command
        data object Revalidate : Command
    }

    private enum class Placement { START, END }

    /** Screen rectangle of the cursor glyph, observed by the hosts' overlays. */
    var cursorRect by mutableStateOf<CursorRect?>(null)
        private set

    val isCursorVisible: Boolean get() = cursorRect != null

    private val commands = Channel<Command>(capacity = 32)
    private var model: LookupCursorModel<K>? = null
    private var position: CursorPosition? = null
    private var positionKey: CursorKey<K>? = null
    private var lastLookupKey: CursorKey<K>? = null
    private var matchKey: CursorKey<K>? = null
    private var matchLength: Int = 0
    private var pendingPlacement: Placement? = null
    private var lookupJob: Job? = null
    private var revealJob: Job? = null

    init {
        scope.launch {
            for (command in commands) {
                runCatching {
                    when (command) {
                        is Command.Action -> process(command.action)
                        Command.Reveal -> reveal()
                        Command.Revalidate -> if (position != null) {
                            model = null
                            ensureModel()
                        }
                    }
                }
            }
        }
    }

    /**
     * Returns whether [action] applies in the current state. Accepted actions are queued and
     * performed asynchronously; declined ones should fall through to the default key handling.
     */
    fun handle(action: ControllerAction): Boolean {
        val applies = when (action) {
            ControllerAction.CURSOR_UP,
            ControllerAction.CURSOR_DOWN,
            ControllerAction.CURSOR_LEFT,
            ControllerAction.CURSOR_RIGHT,
            ControllerAction.NEXT_WORD,
            ControllerAction.PREVIOUS_WORD,
            ControllerAction.LOOKUP,
            -> host.hasText()
            ControllerAction.POPUP_NEXT_ENTRY,
            ControllerAction.POPUP_PREVIOUS_ENTRY,
            ControllerAction.MINE,
            -> host.isPopupVisible
            ControllerAction.CLOSE -> host.isPopupVisible || isCursorVisible
            ControllerAction.NEXT_PAGE,
            ControllerAction.PREVIOUS_PAGE,
            ControllerAction.TOGGLE_MENU,
            -> true
        }
        if (applies) commands.trySend(Command.Action(action))
        return applies
    }

    /**
     * Must be called when the visible text changed (page turn, scroll, new subtitle...). The
     * cursor hides, unless it is following a page turn it caused, in which case it reappears at
     * the start/end of the new page once the layout settled.
     */
    fun onContentChanged(settleMillis: Long = 250) {
        model = null
        revealJob?.cancel()
        if (pendingPlacement != null) {
            revealJob = scope.launch {
                delay(settleMillis)
                commands.trySend(Command.Reveal)
            }
        } else {
            clearCursor()
        }
    }

    /**
     * Re-reads the on-screen text while the cursor is visible: the box follows zoom, pan and
     * scrolling, and disappears when its text is gone (e.g. the subtitle line ended).
     */
    fun revalidate() {
        if (isCursorVisible) commands.trySend(Command.Revalidate)
    }

    /** Called by the host once the lookup started from the cursor resolved its first match. */
    fun onLookupMatched(length: Int) {
        val key = lastLookupKey ?: return
        matchKey = key
        matchLength = length
    }

    fun hideCursor() {
        pendingPlacement = null
        model = null
        clearCursor()
    }

    private fun clearCursor() {
        lookupJob?.cancel()
        position = null
        positionKey = null
        cursorRect = null
    }

    private suspend fun process(action: ControllerAction) {
        when (action) {
            ControllerAction.CURSOR_UP,
            ControllerAction.CURSOR_DOWN,
            ControllerAction.CURSOR_LEFT,
            ControllerAction.CURSOR_RIGHT,
            ControllerAction.NEXT_WORD,
            ControllerAction.PREVIOUS_WORD,
            -> moveCursor(action)
            ControllerAction.LOOKUP -> lookupAction()
            ControllerAction.CLOSE -> if (host.isPopupVisible) host.dismissPopup() else hideCursor()
            ControllerAction.POPUP_NEXT_ENTRY -> host.navigatePopup(1)
            ControllerAction.POPUP_PREVIOUS_ENTRY -> host.navigatePopup(-1)
            ControllerAction.MINE -> host.mineFromPopup()
            ControllerAction.NEXT_PAGE, ControllerAction.PREVIOUS_PAGE -> {
                hideCursor()
                host.turnPage(action == ControllerAction.NEXT_PAGE)
            }
            ControllerAction.TOGGLE_MENU -> host.toggleMenu()
        }
    }

    private suspend fun ensureModel(): LookupCursorModel<K>? {
        if (model == null || host.rebuildOnEveryAction) {
            val fresh = host.loadModel()
            model = fresh
            val key = positionKey
            if (fresh != null && key != null) {
                val found = fresh.find(key)
                if (found == null) clearCursor() else applyPosition(fresh, found)
            }
        }
        return model?.takeUnless { it.isEmpty }
    }

    /** Shows the cursor at its starting point if hidden; returns true when it just appeared. */
    private fun showIfHidden(model: LookupCursorModel<K>): Boolean {
        if (position != null) return false
        val start = when (pendingPlacement) {
            Placement.START -> model.firstLookupable()
            Placement.END -> model.lastLookupable()
            null -> estimatedStart(model)
        } ?: return false
        pendingPlacement = null
        applyPosition(model, start)
        return true
    }

    private fun estimatedStart(model: LookupCursorModel<K>): CursorPosition? {
        if (!preferences.cursorStartsAtReadingPosition().get()) return model.firstLookupable()
        val read = host.estimateCharsRead(model) ?: return model.firstLookupable()
        return model.readingPosition(read)
    }

    private fun applyPosition(model: LookupCursorModel<K>, target: CursorPosition) {
        position = target
        positionKey = model.keyOf(target)
        cursorRect = model.glyph(target)?.rect
    }

    private suspend fun moveCursor(action: ControllerAction) {
        val model = ensureModel() ?: return
        if (showIfHidden(model)) {
            maybeLookupWhileMoving()
            return
        }
        val current = position ?: return
        val line = model.line(current) ?: return
        val forward: Boolean
        val target = when (action) {
            ControllerAction.NEXT_WORD -> {
                forward = true
                model.stepWord(current, forward = true, matchLength = knownMatchLength() ?: resolveMatchLength(model, current))
            }
            ControllerAction.PREVIOUS_WORD -> {
                forward = false
                model.stepWord(current, forward = false)
            }
            else -> {
                val step = action.cursorStep(line.vertical) ?: return
                forward = step.isForward
                model.step(current, step)
            }
        }
        if (target == null) {
            onEdge(forward)
            return
        }
        applyPosition(model, target)
        maybeLookupWhileMoving()
    }

    private fun onEdge(forward: Boolean) {
        if (!preferences.cursorTurnsPages().get()) return
        val placement = if (forward) Placement.START else Placement.END
        if (host.isPopupVisible) host.dismissPopup()
        pendingPlacement = placement
        if (!host.turnPage(forward)) {
            pendingPlacement = null
        } else {
            clearCursor()
        }
    }

    private suspend fun reveal() {
        if (pendingPlacement == null) return
        val model = ensureModel()
        if (model == null) {
            pendingPlacement = null
            return
        }
        clearCursor()
        showIfHidden(model)
    }

    private suspend fun lookupAction() {
        val model = ensureModel() ?: return
        showIfHidden(model)
        val key = positionKey ?: return
        if (host.isPopupVisible && key == lastLookupKey) {
            host.dismissPopup()
            return
        }
        lookupNow(model)
    }

    private fun lookupNow(model: LookupCursorModel<K>) {
        lookupJob?.cancel()
        val target = position ?: return
        lastLookupKey = positionKey
        host.lookupAt(model, target)
    }

    private fun maybeLookupWhileMoving() {
        if (!host.isPopupVisible || !preferences.lookupWhileMoving().get()) return
        lookupJob?.cancel()
        lookupJob = scope.launch {
            // Coalesce held-down keys so slow (e-ink) screens only redraw the final position.
            delay(LOOKUP_DEBOUNCE_MILLIS)
            val model = model ?: return@launch
            lookupNow(model)
        }
    }

    private fun knownMatchLength(): Int? =
        matchLength.takeIf { it > 0 && matchKey != null && matchKey == positionKey }

    private suspend fun resolveMatchLength(model: LookupCursorModel<K>, at: CursorPosition): Int? {
        val text = model.textFrom(at)
        if (text.isBlank()) return null
        return withTimeoutOrNull(MATCH_TIMEOUT_MILLIS) { runCatching { host.matchLength(text) }.getOrNull() }
            ?.takeIf { it > 0 }
    }

    companion object {
        private const val LOOKUP_DEBOUNCE_MILLIS = 140L
        private const val MATCH_TIMEOUT_MILLIS = 600L

        /** Characters read in [elapsedMillis] at [charsPerHour]. */
        fun charsReadIn(elapsedMillis: Long, charsPerHour: Int): Int {
            if (elapsedMillis <= 0 || charsPerHour <= 0) return 0
            return (elapsedMillis.toDouble() / 3_600_000.0 * charsPerHour).toInt()
        }
    }
}
