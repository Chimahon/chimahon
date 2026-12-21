package chimahon.novel.ui.reader

import android.content.Context
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import chimahon.DictionaryRepository
import chimahon.anki.AnkiCardCreator
import chimahon.anki.AnkiDroidBridge
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryPaths
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
internal fun frequencyLimit(): Int {
    val prefs = remember { Injekt.get<DictionaryPreferences>() }
    return prefs.novelFrequencyLimit().collectAsState().value
}

@Composable
internal fun FrequencyControls() {
    val limit = frequencyLimit()
    var value by remember(limit) { mutableFloatStateOf(limit.toFloat()) }
    Text(if (value < 500) "Word highlights · off" else "Highlight unmined words up to rank ${value.toInt()}")
    Slider(
        value = value,
        valueRange = 0f..50000f,
        steps = 99,
        onValueChange = { value = it },
        onValueChangeFinished = { Injekt.get<DictionaryPreferences>().novelFrequencyLimit().set(value.toInt()) },
    )
    Text("Requires a frequency dictionary and AnkiDroid access. Lower ranks mean more common words.")
}

internal data class RankedTerm(val expression: String, val matched: String, val rank: Int?)
internal data class WordSpan(val offset: Int, val codePoints: Int, val expression: String)

internal suspend fun findRankedWords(text: String, limit: Int, lookup: (String) -> RankedTerm?): List<WordSpan> {
    if (limit <= 0) return emptyList()
    val result = mutableListOf<WordSpan>()
    var index = 0
    while (index < text.length) {
        currentCoroutineContext().ensureActive()
        val cp = text.codePointAt(index)
        val next = index + Character.charCount(cp)
        if (!Character.isLetterOrDigit(cp)) {
            index = next
            continue
        }
        var end = (index + 48).coerceAtMost(text.length)
        if (end < text.length && text[end].isLowSurrogate()) end--
        val query = text.substring(index, end)
        val word = lookup(query)
        if (word == null || word.matched.isEmpty() || !query.startsWith(word.matched)) {
            index = next
            continue
        }
        // Step past the complete expression even when the term is already mined or too rare.
        if (word.rank != null && word.rank in 1..limit) {
            result += WordSpan(index, word.matched.codePointCount(0, word.matched.length), word.expression)
        }
        index += word.matched.length
    }
    return result
}

internal suspend fun unminedWords(context: Context, text: String, limit: Int): List<WordSpan> {
    if (!AnkiDroidBridge(context).hasPermission()) return emptyList()
    val profile = Injekt.get<DictionaryPreferences>().profileStore.getActiveProfile()
    val paths = getDictionaryPaths(context, profile)
    if (paths.freqPaths.isEmpty() || paths.termPaths.isEmpty()) return emptyList()
    val repo = Injekt.get<DictionaryRepository>()
    val spans = findRankedWords(text, limit) { query ->
        val entry = repo.lookupWithSearchResolution(query, paths, profile, maxResults = 6)
            .results.filter { query.startsWith(it.matched) }.maxByOrNull { it.matched.length }
        entry?.let {
            val rank = it.term.frequencies.flatMap { group -> group.frequencies.asList() }
                .map { freq -> freq.value }.filter { n -> n > 0 }.minOrNull()
            RankedTerm(it.term.expression, it.matched, rank)
        }
    }
    val mined = mutableSetOf<String>()
    for (batch in spans.map { it.expression }.distinct().chunked(40)) {
        currentCoroutineContext().ensureActive()
        mined += AnkiCardCreator.checkExistingCardIds(context, batch, profile.ankiDeck, profile.ankiDupScope).keys
    }
    return spans.filterNot { it.expression in mined }
}
