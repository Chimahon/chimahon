package eu.kanade.tachiyomi.ui.dictionary.compose

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import chimahon.anki.AnkiProfile
import eu.kanade.tachiyomi.ui.controller.ControllerAction
import eu.kanade.tachiyomi.ui.controller.ControllerPreferences
import eu.kanade.tachiyomi.ui.controller.Direction
import eu.kanade.tachiyomi.ui.controller.PopupControls
import eu.kanade.tachiyomi.ui.controller.WordFinder
import eu.kanade.tachiyomi.ui.controller.wordFinder
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.abs

/** What buttons can do in the entries of a popup. */
internal class EntryControls(
    private val preferences: ControllerPreferences,
    private val scope: CoroutineScope,
    private val list: LazyListState,
    wordFinder: () -> WordFinder,
) : PopupControls {
    var cards by mutableStateOf(emptyList<NativeTermCard>())
    var instant = false
    var addToAnki: (NativeTermCard, selection: String?) -> Unit = { _, _ -> }

    val definitions = DefinitionCursor(scope, wordFinder, list) { cards }

    override val situation get() = definitions.situation

    /** The one with the cursor, or the closest to the top. */
    private val currentEntry
        get() = definitions.entry ?: list.layoutInfo.visibleItemsInfo.minByOrNull { abs(it.offset) }?.index

    override fun perform(action: ControllerAction, direction: Direction?): Boolean {
        when (action) {
            ControllerAction.POPUP_SCROLL_UP -> scrollScreen(-1)
            ControllerAction.POPUP_SCROLL_DOWN -> scrollScreen(1)
            ControllerAction.ENTRY_PREV -> goToEntry(-1)
            ControllerAction.ENTRY_NEXT -> goToEntry(1)
            ControllerAction.DEFINITION_PREV -> goToDefinition(forward = false)
            ControllerAction.DEFINITION_NEXT -> goToDefinition(forward = true)
            ControllerAction.ANKI_ADD, ControllerAction.DEF_SELECTION_CONFIRM_ANKI -> {
                currentEntry?.let(cards::getOrNull)?.let { addToAnki(it, definitions.selectedText(it.index)) }
                definitions.cancelSelection()
            }
            else -> return definitions.perform(action, direction)
        }
        return true
    }

    private fun scrollScreen(direction: Int) = scope.launch {
        val step = direction * list.layoutInfo.viewportSize.height * preferences.popupScrollPercent().get() / 100f
        if (instant) list.scrollBy(step) else list.animateScrollBy(step)
        definitions.followScroll()
    }

    private fun goToEntry(delta: Int) = scope.launch {
        val target = currentEntry?.plus(delta)?.coerceIn(0, list.layoutInfo.totalItemsCount - 1) ?: return@launch
        definitions.follow(target)
        scrollTo(target)
    }

    /** Stays within the entry, as the others have their own buttons. */
    private fun goToDefinition(forward: Boolean) = scope.launch {
        val entry = list.firstVisibleItemIndex
        val scrolled = list.firstVisibleItemScrollOffset
        // The first definition counts from the headword.
        val tops = listOf(0) + definitions.definitionTops(entry).drop(1)
        val top = if (forward) tops.firstOrNull { it > scrolled + 1 } else tops.lastOrNull { it < scrolled - 1 }
        scrollTo(entry, top ?: return@launch)
        definitions.followScroll()
    }

    private suspend fun scrollTo(entry: Int, offset: Int = 0) =
        if (instant) list.scrollToItem(entry, offset) else list.animateScrollToItem(entry, offset)
}

/** Null if there are no buttons to use: without a listener, or with the controller switched off. */
@Composable
internal fun rememberEntryControls(
    list: LazyListState,
    cards: List<NativeTermCard>,
    profile: AnkiProfile,
    scrollBehavior: String,
    pendingExpressions: Set<String>,
    existingExpressions: Set<String>,
    cardStates: Map<Int, NativeCardUiState>?,
    onAnkiLookup: ((Int, Int?, String?, String?, Boolean) -> Unit)?,
    onControlsReady: ((PopupControls?) -> Unit)?,
): EntryControls? {
    val preferences = remember { Injekt.get<ControllerPreferences>() }
    if (onControlsReady == null || !preferences.enabled().get()) return null
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestProfile by rememberUpdatedState(profile)
    val controls = remember(list) {
        EntryControls(preferences, scope, list) { context.wordFinder(latestProfile) }
    }
    SideEffect {
        controls.cards = cards
        controls.instant = scrollBehavior == DictionaryPreferences.SCROLL_INSTANT
        controls.addToAnki = { card, selection ->
            // The same limits as for the card's own button.
            when (card.card.expression) {
                in pendingExpressions -> Unit
                in existingExpressions if profile.ankiDupAction == "prevent" ->
                    context.toast(MR.strings.anki_card_exists)
                else ->
                    onAnkiLookup
                        ?.invoke(card.card.resultIndex, null, cardStates?.get(card.index)?.selected, selection, false)
                        ?: context.toast(MR.strings.anki_not_configured)
            }
        }
    }
    DisposableEffect(controls) {
        onControlsReady(controls)
        onDispose { onControlsReady(null) }
    }
    return controls
}
