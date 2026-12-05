package eu.kanade.tachiyomi.ui.controller

import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.milliseconds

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

        /**
         * Hosts whose pages change without telling the controller (e.g. subtitle seeks) return the
         * delay after which a cursor following a page turn should reappear.
         */
        val pageTurnSettleMillis: Long? get() = null

        /**
         * True for scrollable text (popup definitions): at the edge [turnPage] scrolls, and the
         * cursor stays on its character and continues once the new text is loaded.
         */
        val scrollsInPlace: Boolean get() = false

        /** Scrolls [rect] into view; returns true when it scrolled and the geometry changed. */
        fun ensureVisible(rect: CursorRect): Boolean = false

        /** Hide the cursor once a lookup started (the text under it is about to be replaced). */
        val hideAfterLookup: Boolean get() = false

        /** Called whenever the cursor moved, appeared (non-null) or disappeared (null). */
        /** Called whenever the drawn cursor changed: moved, grew to a word, appeared or disappeared (null). */
        fun onCursorShape(shape: CursorShape?) {}
    }

    private sealed interface Command {
        data class Action(val action: ControllerAction) : Command
        data object Reveal : Command
        data object Revalidate : Command
        data object Show : Command
    }

    private enum class Placement { START, END }

    /** Screen rectangle of the cursor glyph, observed by the hosts' overlays. */
    private val cursorRectState = mutableStateOf<CursorRect?>(null)

    /** Screen rectangle of the character under the cursor (scrolling, hit testing). */
    var cursorRect: CursorRect?
        get() = cursorRectState.value
        private set(value) {
            cursorRectState.value = value
        }

    private val cursorShapeState = mutableStateOf<CursorShape?>(null)

    /** What the overlays draw: the character, or the whole word with "cursor spans word". */
    var cursorShape: CursorShape?
        get() = cursorShapeState.value
        private set(value) {
            cursorShapeState.value = value
            host.onCursorShape(value)
        }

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
    private var spanJob: Job? = null
    private var spanJobKey: CursorKey<K>? = null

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
                        Command.Show -> ensureModel()?.let { if (showIfHidden(it)) keepVisible() }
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
            else -> false
        }
        if (applies) commands.trySend(Command.Action(action))
        return applies
    }

    /** Shows the cursor (at the estimated reading position) without looking anything up. */
    fun show(): Boolean {
        if (!host.hasText()) return false
        commands.trySend(Command.Show)
        return true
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
                delay(settleMillis.milliseconds)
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
        // The popup lookup already measured the word: grow the cursor without another lookup.
        if ((key == positionKey) && (length > 0) && preferences.cursorSpansWord().get()) {
            spanJob?.cancel()
            val current = position ?: return
            model?.let { cursorShape = it.shapeOf(current, length) }
        }
    }

    fun hideCursor() {
        pendingPlacement = null
        model = null
        clearCursor()
    }

    private fun clearCursor() {
        lookupJob?.cancel()
        spanJob?.cancel()
        position = null
        positionKey = null
        cursorRect = null
        cursorShape = null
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
                val follow = isCursorVisible
                hideCursor()
                if (host.isPopupVisible) host.dismissPopup()
                // A visible cursor follows to the start of the new page so reading can continue.
                if (follow) pendingPlacement = Placement.START
                if (!host.turnPage(action == ControllerAction.NEXT_PAGE)) {
                    pendingPlacement = null
                } else if (follow) {
                    scheduleRevealIfSilent()
                }
            }
            ControllerAction.TOGGLE_MENU -> host.toggleMenu()
            else -> Unit
        }
    }

    private fun scheduleRevealIfSilent() {
        val settle = host.pageTurnSettleMillis ?: return
        revealJob?.cancel()
        revealJob = scope.launch {
            delay(settle.milliseconds)
            commands.trySend(Command.Reveal)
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
        // Scrollable hosts estimate "the first visible character", which is not a reading-speed guess.
        if (!host.scrollsInPlace && !preferences.cursorStartsAtReadingPosition().get()) return model.firstLookupable()
        val read = host.estimateCharsRead(model) ?: return model.firstLookupable()
        return model.readingPosition(read)
    }

    private fun applyPosition(model: LookupCursorModel<K>, target: CursorPosition) {
        position = target
        positionKey = model.keyOf(target)
        cursorRect = model.glyph(target)?.rect
        updateShape(model, target)
    }

    /**
     * Draws the character at once; with "cursor spans word" it then grows to the word. Spaced
     * scripts and already measured words are immediate, otherwise the dictionary match is resolved
     * once the cursor rests, so held-down keys do not queue a lookup per character.
     */
    private fun updateShape(model: LookupCursorModel<K>, target: CursorPosition) {
        val key = positionKey
        // A rebuild of the same text (revalidation) keeps the lookup already running for this key.
        if (spanJobKey != key) spanJob?.cancel()
        if (!preferences.cursorSpansWord().get()) {
            cursorShape = model.shapeOf(target)
            return
        }
        val known = model.spacedWordLength(target) ?: knownMatchLength()
        cursorShape = model.shapeOf(target, known ?: 1)
        if (known != null || key == null) return
        if (spanJobKey == key && spanJob?.isActive == true) return
        spanJobKey = key
        spanJob = scope.launch {
            delay(SPAN_DEBOUNCE_MILLIS.milliseconds)
            val length = resolveMatchLength(model, target) ?: return@launch
            if (positionKey != key) return@launch
            matchKey = key
            matchLength = length
            val current = position ?: return@launch
            cursorShape = (this@LookupCursorController.model ?: model).shapeOf(current, length)
        }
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
            if (host.scrollsInPlace) {
                scrollPastEdge(action, forward)
            } else {
                onEdge(forward)
            }
            return
        }
        applyPosition(model, target)
        keepVisible()
        maybeLookupWhileMoving()
    }

    /** Scrolls the cursor's glyph into view, then re-reads the geometry it moved to. */
    private suspend fun keepVisible() {
        val rect = cursorRect ?: return
        if (!host.ensureVisible(rect)) return
        delay(SCROLL_SETTLE_MILLIS.milliseconds)
        model = null
        ensureModel()
    }

    /** Scrollable text: load the text past the edge, then retry the same move once. */
    private suspend fun scrollPastEdge(action: ControllerAction, forward: Boolean) {
        if (!host.turnPage(forward)) return
        delay(SCROLL_SETTLE_MILLIS.milliseconds)
        model = null
        val reloaded = ensureModel() ?: return
        val current = position ?: return
        val line = reloaded.line(current) ?: return
        val target = when (action) {
            ControllerAction.NEXT_WORD -> reloaded.stepWord(current, forward = true)
            ControllerAction.PREVIOUS_WORD -> reloaded.stepWord(current, forward = false)
            else -> action.cursorStep(line.vertical)?.let { reloaded.step(current, it) }
        } ?: return
        applyPosition(reloaded, target)
        keepVisible()
    }

    private fun onEdge(forward: Boolean) {
        // Never turn the page behind an open dictionary popup: the cursor stays on the edge.
        if (!preferences.cursorTurnsPages().get() || host.isPopupVisible) return
        val placement = if (forward) Placement.START else Placement.END
        pendingPlacement = placement
        if (!host.turnPage(forward)) {
            pendingPlacement = null
        } else {
            clearCursor()
            scheduleRevealIfSilent()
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
        if (host.hideAfterLookup) hideCursor()
    }

    private fun maybeLookupWhileMoving() {
        if (!host.isPopupVisible || !preferences.lookupWhileMoving().get()) return
        lookupJob?.cancel()
        lookupJob = scope.launch {
            // Coalesce held-down keys so slow (e-ink) screens only redraw the final position.
            delay(LOOKUP_DEBOUNCE_MILLIS.milliseconds)
            val model = model ?: return@launch
            lookupNow(model)
        }
    }

    private fun knownMatchLength(): Int? =
        matchLength.takeIf { it > 0 && matchKey != null && matchKey == positionKey }

    private suspend fun resolveMatchLength(model: LookupCursorModel<K>, at: CursorPosition): Int? {
        val text = model.textFrom(at)
        if (text.isBlank()) return null
        return withTimeoutOrNull(MATCH_TIMEOUT_MILLIS.milliseconds) { runCatching { host.matchLength(text) }.getOrNull() }
            ?.takeIf { it > 0 }
    }

    companion object {
        private const val LOOKUP_DEBOUNCE_MILLIS = 140L
        private const val SCROLL_SETTLE_MILLIS = 220L
        private const val SPAN_DEBOUNCE_MILLIS = 120L
        private const val MATCH_TIMEOUT_MILLIS = 600L

        /** Characters read in [elapsedMillis] at [charsPerHour]. */
        fun charsReadIn(elapsedMillis: Long, charsPerHour: Int): Int {
            if (elapsedMillis <= 0 || charsPerHour <= 0) return 0
            return (elapsedMillis.toDouble() / 3_600_000.0 * charsPerHour).toInt()
        }
    }
}
