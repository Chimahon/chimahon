package eu.kanade.tachiyomi.ui.dictionary.compose

import android.util.Base64
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import chimahon.GlossaryEntry
import chimahon.MorphemePart
import chimahon.MorphemeTag
import chimahon.anki.AnkiProfile
import chimahon.diagnostics.LookupProfiler
import chimahon.renderer.DictionaryCore
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import java.util.IdentityHashMap
import kotlin.math.roundToInt

internal data class NativeCardOptions(val harmonic: Boolean = false, val average: Boolean = false,
    val pitchDiagram: Boolean = true, val pitchNumber: Boolean = true, val pitchText: Boolean = true,
    val groupPitches: Boolean = false,
    /** Morpheme breakdowns start with their rows shown instead of the one-line summary. */
    val breakdownExpanded: Boolean = false,
    /** Starts a breakdown's line for another reading of the word ("or"). */
    val breakdownAlternativeLabel: String = "or")

data class NativeCardUiState(
    val open: Set<Int>,
    val processDetails: Boolean,
    val selected: String?,
    val detailsState: Map<Int, Set<Int>>,
)

internal class NativeCardPiece(val nodes: List<StructuredNode>, val css: ParsedCss, val width: Int,
    val dictionary: String = "", val group: Int = -1, val expanded: Boolean? = null,
    val left: Int = 0, val before: Int = 0, val after: Int = 0, val action: String? = null,
    val definitionIndex: Int = 0)

/**
 * Whether the piece shows with the dictionary groups in [open] expanded and the details (process or
 * breakdown rows) [details] shown. Plan preparation compiles what this shows at first.
 */
internal fun NativeCardPiece.visible(open: Set<Int>, details: Boolean): Boolean = when {
    action == "process-details" || action == "breakdown-details" -> details
    action == "process" -> expanded == details
    group < 0 || expanded == null -> true
    else -> (group in open) == expanded
}

internal class NativeTermCard(val card: TermCard, val pieces: List<NativeCardPiece>,
    val presentation: TermCardPresentation, val layout: NativeGlossaryLayoutContext,
    val documents: Map<List<StructuredNode>, NativeGlossaryDocument>, val profilingId: Long,
    val appearance: DictionaryRenderAppearance, val index: Int,
    val chromeStyle: NativeChromeStyle = NativeChromeStyle.defaults(
        appearance.onBg, appearance.bg, appearance.border, appearance.accent, appearance.colorScheme.onPrimary),
    /** Whether the process / breakdown details start shown (the expand-breakdown switch). */
    val initialDetails: Boolean = false) {
    val initiallyOpen = card.dictGroups.indices.filter { presentation.groups[it].initiallyExpanded }.toSet()
    /* Only the visible card is ever shown, so flattening every card's pieces during plan assembly
       is wasted work; build it on first use instead. */
    val initial: NativeGlossaryDocument by lazy { assemble(documents, initiallyOpen, initialDetails) }

    fun assemble(ready: Map<List<StructuredNode>, NativeGlossaryDocument>, open: Set<Int>, details: Boolean,
        selected: String? = null,
        detailsDocuments: Map<Int, NativeGlossaryDocument> = emptyMap()): NativeGlossaryDocument {
        val density = layout.density.density
        val sepMarginTopPx = if (index > 0) ((chromeStyle.entrySepMarginTopDp ?: 2f) * density).roundToInt().coerceAtLeast(0) else 0
        val sepHeightPx = if (index > 0) ((chromeStyle.entrySepWidthDp ?: 2f) * density).roundToInt().coerceAtLeast(0) else 0
        val sepPadTopPx = if (index > 0) ((chromeStyle.entrySepPadTopDp ?: 10f) * density).roundToInt().coerceAtLeast(0) else 0
        val firstCardTopPx = if (index == 0) ((chromeStyle.entryPadTopDp ?: 10f) * density).roundToInt().coerceAtLeast(0) else sepMarginTopPx + sepHeightPx + sepPadTopPx
        val cardPadBottomPx = ((chromeStyle.entryPadBottomDp ?: 8f) * density).roundToInt().coerceAtLeast(0)
        val padLeft = ((chromeStyle.entriesPadLeftDp ?: 4f) * density).roundToInt().coerceAtLeast(0)
        val padRight = ((chromeStyle.entriesPadRightDp ?: 12f) * density).roundToInt().coerceAtLeast(0)
        val contentWidth = (layout.viewportWidth - padLeft - padRight).coerceAtLeast(1)
        val visiblePieces = pieces.mapIndexedNotNull { pieceIndex, piece ->
            if (!piece.visible(open, details)) return@mapIndexedNotNull null
            val document = detailsDocuments[pieceIndex] ?: checkNotNull(ready[piece.nodes])
            Triple(pieceIndex, piece, document)
        }
        val fragments = visiblePieces.mapIndexed { idx, (pieceIndex, piece, document) ->
            // Breakdown rows carry links, so they are not one tap target the way a toggle row is.
            val action = piece.action?.takeIf { it != "breakdown-details" }?.let { name -> StructuredNode.Element(StructuredTag.Summary,
                listOf(StructuredNode.Text(if (piece.group >= 0) card.dictGroups[piece.group].title else card.expression)),
                StructuredAttributes(properties = mapOf("cardAction" to name))) }
            val highlighted = piece.action?.startsWith("group:") == true && card.dictGroups[piece.group].dictName == selected
            val before = if (idx == 0) firstCardTopPx else piece.before
            val after = if (idx == visiblePieces.lastIndex) piece.after + cardPadBottomPx else piece.after
            NativeCardFragment(document, piece.dictionary, piece.left, before, after, action,
                headword = if (piece === pieces.first()) card.expression else null,
                background = if (highlighted) appearance.hover.toArgb() else 0,
                stripe = if (highlighted) appearance.accent.toArgb() else 0,
                tint = if (highlighted) appearance.accent.toArgb() else null,
                pieceIndex = pieceIndex)
        }
        if (fragments.isEmpty()) {
            return NativeGlossaryDocument(emptyList(), ParsedCss.EMPTY, layout.style, emptyList(), layout.density,
                layout.direction, layout.resolver, layout.secondary, layout.border, contentWidth, 1, emptyList(), profilingId)
        }
        return placeNativeCard(fragments, BooleanArray(fragments.size) { fragments[it].document.height > 0 },
            contentWidth, profilingId,
            separator = if (index > 0 && sepHeightPx > 0) chromeStyle.entrySepColor.toArgb() else 0,
            separatorHeightPx = sepHeightPx,
            separatorMarginTopPx = sepMarginTopPx)
    }
}

private fun Color.cssHex(): String = "#" + Integer.toUnsignedString(toArgb() and 0xFFFFFF, 16).padStart(6, '0')

private val cardTagWhitespace = Regex("\\s+")
private fun NativeCardBuilder.tagChip(value: String) {
    element("span", "tag") {
        attribute("data-category", DictionaryTagColors.resolveCategory(value))
        element("span", "tag-label") { text(value) }
    }
}

private fun NativeCardBuilder.chevronImage(expanded: Boolean, color: String) {
    val path = if (expanded) {
        "M16.59 8.59L12 13.17 7.41 8.59 6 10l6 6 6-6z"
    } else {
        "M10 6L8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z"
    }
    val svg = "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24'><path fill='$color' transform='translate(0,4)' d='$path'/></svg>"
    element("img") {
        property("path", "data:image/svg+xml;base64," + Base64.encodeToString(svg.toByteArray(), Base64.NO_WRAP))
        property("width", "1.15"); property("height", "1.15"); property("sizeUnits", "em")
        text("")
    }
}

internal fun nativeCardPieces(card: TermCard, presentation: TermCardPresentation,
    layout: NativeGlossaryLayoutContext, cardCss: ParsedCss, chromeStyle: NativeChromeStyle,
    options: NativeCardOptions,
    resolveTitle: (String) -> String = { it }): List<NativeCardPiece> {
    val parts = ArrayList<NativeCardPiece>()
    val scale = layout.density.density
    fun px(dp: Int) = (dp * scale).roundToInt()
    val padLeft = ((chromeStyle.entriesPadLeftDp ?: 4f) * scale).roundToInt().coerceAtLeast(0)
    val padRight = ((chromeStyle.entriesPadRightDp ?: 12f) * scale).roundToInt().coerceAtLeast(0)
    val width = (layout.viewportWidth - padLeft - padRight).coerceAtLeast(1)
    val css = cardCss
    val pitchColor = chromeStyle.pitchGraphColor.cssHex()
    val chevronColor = layout.secondary.cssHex()
    fun add(group: Int = -1, expanded: Boolean? = null, left: Int = 0,
        before: Int = 0, after: Int = 0, action: String? = null, assignedWidth: Int = width,
        content: NativeCardBuilder.() -> Unit) {
        parts.add(NativeCardPiece(nativeCardSource(content), css, assignedWidth, group = group, expanded = expanded,
            left = px(left), before = px(before), after = px(after), action = action))
    }
    fun addSource(nodes: List<StructuredNode>, group: Int = -1, expanded: Boolean? = null, left: Int = 0,
        before: Int = 0, after: Int = 0, action: String? = null, assignedWidth: Int = width) {
        parts.add(NativeCardPiece(nodes, css, assignedWidth, group = group,
            expanded = expanded, left = px(left), before = px(before), after = px(after), action = action))
    }
    val tags = card.termTags.split(cardTagWhitespace).filter { it.isNotBlank() }.distinct()
    val headClass = when {
        tags.any { it.contains("popular", true) } -> "headword-term popular"
        tags.any { it.contains("rare", true) || it.contains("arch", true) || it.contains("obs", true) } -> "headword-term rare"
        else -> "headword-term"
    }
    val iconReserveDp = if (chromeStyle.iconGroupHidden || (chromeStyle.audioBtnHidden && chromeStyle.ankiAddHidden && chromeStyle.ankiOpenHidden)) 0 else 84
    addSource(headwordCardSource(card.expression, card.reading, headClass),
        before = 0, after = 4, assignedWidth = (width - px(iconReserveDp)).coerceAtLeast(1))
    if (tags.isNotEmpty()) add(before = 2, after = 2) {
        element("div", "headword-tag-list") { tags.take(8).forEach { tagChip(it) } }
    }
    val breakdown = card.breakdown
    // A breakdown names the same steps as the deinflection rows, so a card shows one or the other.
    if (breakdown != null) {
        // The line goes on from the headword above, unless the headword is another word.
        val lemma = breakdown.lemma.takeUnless { it.isEmpty() || it == card.expression || it == card.reading }
        val lead = breakdown.lemma.isNotEmpty()
        for (expanded in listOf(false, true)) add(before = 2, action = "process", expanded = expanded) {
            element("div", "morpheme-summary") {
                morphemeChain(lemma, lead, breakdown.parts, arrow = if (expanded) "\u25be" else "\u25b8")
                breakdown.tags.forEach { morphemeTag(it) }
            }
        }
        add(before = 2, action = "breakdown-details") {
            element("div", "morpheme-details") {
                breakdown.parts.forEach { morphemeRow(it, inner = false) }
                breakdown.fullForm?.let { full -> element("div", "morpheme-full") { text("= $full") } }
                breakdown.alternatives.forEach { alternative ->
                    element("div", "morpheme-alternative") {
                        element("span", "morpheme-or") { text(options.breakdownAlternativeLabel + " ") }
                        morphemeChain(lemma, lead, alternative.parts, arrow = null)
                        alternative.tags.forEach { morphemeTag(it) }
                    }
                }
            }
        }
    } else if (card.process.isNotEmpty() && card.process.map { it.name } != listOf(card.expression)) {
        if (card.process.all { it.description.isBlank() }) {
            add(before = 2, after = 4) {
                element("div", "entry-deinflection-row") {
                    card.process.forEach { step ->
                        element("div", "deinflection-label") { text(step.name) }
                    }
                }
            }
        } else {
            val summary = card.process.asReversed().joinToString(" \u00bb ") { it.name }
            for (expanded in listOf(false, true)) add(before = 2, after = 4, action = "process", expanded = expanded) {
                element("div", "entry-deinflection-row") {
                    element("span", "deinflection-label") {
                        text("$summary ")
                        chevronImage(expanded, chevronColor)
                    }
                }
            }
            val rules = card.rules.split(cardTagWhitespace).filter { it.isNotBlank() }.distinct()
            add(before = 2, action = "process-details") {
                element("div", "inflection-details") {
                    if (rules.isNotEmpty()) element("div", "inflection-rules-row") {
                        rules.forEach { rule ->
                            element("span", "deinflection-tag tag") {
                                element("span", "tag-label") { text(rule) }
                            }
                        }
                    }
                    card.process.asReversed().forEachIndexed { stepIdx, step ->
                        element("div", "inflection-step-card") {
                            element("div", "inflection-step-header") {
                                element("span", "inflection-step-index") { text((stepIdx + 1).toString()) }
                                element("span", "inflection-step-name") { text(step.name) }
                            }
                            if (step.description.isNotBlank()) {
                                element("p", "inflection-step-desc") { text(step.description) }
                            }
                        }
                    }
                }
            }
        }
    }
    val frequencies = buildFrequencyChips(card.frequencies, options.harmonic, options.average, resolveTitle)
    if (frequencies.isNotEmpty()) add(before = 4, after = 2) {
        element("div", "entry-body-section frequency-top-section") {
            attribute("data-section-type", "frequencies")
            frequencies.forEach { chip ->
                element("span", "tag frequency-group-item") {
                    attribute("data-category", "frequency")
                    val hasBody = !chip.body.isNullOrBlank()
                    element("span", if (hasBody) "tag-label tag-label-paired" else "tag-label") {
                        element("span", "tag-label-content") { text(chip.label) }
                    }
                    if (hasBody) {
                        element("span", "tag-body") {
                            element("span", "tag-body-content") { text(chip.body!!) }
                        }
                    }
                }
            }
        }
    }
    if (options.pitchDiagram || options.pitchNumber || options.pitchText) {
        val reading = card.reading.ifBlank { card.expression }
        val morae = if (reading.isNotBlank()) DictionaryCore.splitMorae(reading).toList() else emptyList()
        val nonEmptyPitches = card.pitches.filter { it.pitchPositions.isNotEmpty() }
        val pitches = if (options.groupPitches) {
            if (nonEmptyPitches.isEmpty()) emptyList()
            else listOf(
                nonEmptyPitches.joinToString(", ") { it.dictName } to
                    nonEmptyPitches.flatMap { it.pitchPositions.toList() }.distinct(),
            )
        } else {
            nonEmptyPitches.map { it.dictName to it.pitchPositions.toList().distinct() }
        }
        if (pitches.any { it.second.isNotEmpty() }) add(before = 2) {
            val shown = pitches.count { it.second.isNotEmpty() }
            val compact = shown == 1
            val columns = shown == 2 && layout.style.fontSize.value <= 22f
            fun NativeCardBuilder.pitchRow(position: Int) {
                val high = DictionaryCore.moraHighFlags(reading, position)
                element("span", "pronunciation-row") {
                    if (options.pitchDiagram && morae.isNotEmpty()) pitchImage(morae, high, pitchColor)
                    if (options.pitchText) {
                        element("span", "pronunciation-text") {
                            morae.forEachIndexed { i, mora ->
                                val isHigh = high[i]
                                val isNextHigh = high[i + 1]
                                element("span", "pronunciation-mora") {
                                    attribute("data-position", i.toString())
                                    attribute("data-pitch", if (isHigh) "high" else "low")
                                    attribute("data-pitch-next", if (isNextHigh) "high" else "low")
                                    element("span", "pronunciation-character") { text(mora) }
                                    element("span", "pronunciation-mora-line") {}
                                }
                            }
                        }
                    }
                    if (options.pitchNumber) {
                        element("span", "pitch-number") { text(" [$position]") }
                    }
                }
            }
            element("div", "entry-body-section pitches-section") {
                attribute("data-section-type", "pronunciations")
                if (compact) attribute("data-compact", "true")
                if (columns) {
                    element("table") {
                        attribute("style", "width:100%;border-collapse:collapse;margin:0")
                        element("tr") {
                            for ((name, positions) in pitches) {
                                if (positions.isEmpty()) continue
                                element("td") {
                                    attribute("style", "border:none;padding:0 12px 4px 0;vertical-align:top")
                                    if (name.isNotBlank()) {
                                        element("div", "pitch-group-tag pronunciation-group-tag-list") { text(name) }
                                    }
                                    positions.forEachIndexed { index, position ->
                                        if (index > 0) element("br") {}
                                        pitchRow(position)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    element("ul", "pronunciation-group-list") {
                        attribute("style", "list-style:none;padding:0;margin:0")
                        for ((name, positions) in pitches) {
                            if (positions.isEmpty()) continue
                            element("li", "pitch-entry") {
                                if (name.isNotBlank()) {
                                    element("span", "pitch-group-tag pronunciation-group-tag-list") {
                                        if (compact) attribute("style", "display:inline-block;margin-right:0.5em")
                                        text(name)
                                    }
                                }
                                if (!compact && name.isNotBlank()) element("br") {}
                                positions.forEachIndexed { index, position ->
                                    if (index > 0) element("br") {}
                                    pitchRow(position)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    val compact = layout.compactGlossary
    val multiDefIndentDp = (chromeStyle.defListPadLeftDp ?: 16f).roundToInt().coerceAtLeast(0)
    card.dictGroups.forEachIndexed { groupIndex, group ->
        for (expanded in listOf(true, false)) add(group = groupIndex, expanded = expanded,
            before = if (groupIndex == 0) 4 else 6, after = 2, action = "group:$groupIndex") {
            element("div", "dictionary-group") {
                attribute("data-dictionary", group.dictName)
                attribute("data-collapsed", if (expanded) "false" else "true")
                element("div", "dictionary-header") {
                    element("span", "dict-arrow") {
                        chevronImage(expanded, chevronColor)
                        text(" ")
                    }
                    element("span", "dict-name-label") { text(group.title) }
                }
            }
        }
        if (compact) {
            val combined = compactGlossarySource(group.glosses, layout.compactTags)
            if (combined != null) {
                parts.add(NativeCardPiece(nativeCoreSource(combined), presentation.groups[groupIndex].css,
                    width, group.dictName, groupIndex, true, 0, px(4), px(4), definitionIndex = 1))
                return@forEachIndexed
            }
        }
        group.glosses.forEachIndexed { glossIndex, _ ->
            val defTags = presentation.groups[groupIndex].definitionTags[glossIndex]
            val left = if (group.glosses.size == 1) 0 else multiDefIndentDp
            val glossWidth = (width - px(left)).coerceAtLeast(1)
            if (defTags.isNotEmpty()) add(group = groupIndex, expanded = true, left = left, before = 4, after = 2,
                assignedWidth = glossWidth) {
                element("div", "definition-tag-list") { defTags.forEach { tagChip(it) } }
            }
            parts.add(NativeCardPiece(group.parsedGlosses[glossIndex], presentation.groups[groupIndex].css,
                glossWidth, group.dictName, groupIndex, true, px(left),
                if (defTags.isEmpty()) px(4) else 0, px(4), definitionIndex = glossIndex + 1))
        }
    }
    return parts
}

/**
 * Compact mode in the WebView is one inline definition list per dictionary group. Native
 * pieces are one document per glossary, so join a group's structured glossaries into one
 * source with the same ` | ` separator. Only structured JSON or plain text is joined;
 * HTML glossaries keep the per-gloss layout instead of losing their markup.
 */
private fun compactGlossarySource(glosses: List<GlossaryEntry>, compactTags: Boolean): String? {
    if (glosses.isEmpty()) return null
    val content = JSONArray()
    val seenTags = if (compactTags) HashSet<String>() else null
    for ((index, gloss) in glosses.withIndex()) {
        val raw = gloss.glossary
        val trimmed = raw.trimStart()
        if (trimmed.startsWith("<")) return null
        val parsed = runCatching { JSONTokener(raw).nextValue() }.getOrNull()
        val items: List<Any?> = when (parsed) {
            is JSONObject -> {
                val inner = parsed.opt("content")
                when (inner) {
                    null -> listOf(parsed)
                    is JSONArray -> List(inner.length()) { inner.opt(it) }
                    else -> listOf(inner)
                }
            }
            is JSONArray -> List(parsed.length()) { parsed.opt(it) }
            null -> if (trimmed.isEmpty()) emptyList() else listOf(raw)
            else -> listOf(parsed)
        }
        if (items.isEmpty()) continue
        if (content.length() > 0) {
            content.put(JSONObject().put("tag", "span")
                .put("style", JSONObject().put("color", "var(--secondary)"))
                .put("content", " | "))
        }
        val tags = gloss.definitionTags.split(cardTagWhitespace).filter { it.isNotBlank() }
        val shownTags = if (seenTags == null) {
            tags.take(8)
        } else {
            // Inline compact mode joins the group into one line, so only the first
            // occurrence of each tag needs to be printed.
            val shown = tags.distinct().filter { it !in seenTags }.take(8)
            seenTags.addAll(shown)
            shown
        }
        if (shownTags.isNotEmpty()) content.put(shownTags.joinToString(" ") + " ")
        val isMultiEntryArray = parsed is JSONArray && items.size > 1 && items.all {
            it is String || (it is JSONObject && it.optString("type") == "structured-content")
        }
        if (isMultiEntryArray) {
            items.forEachIndexed { itemIndex, item ->
                if (item == null || item == JSONObject.NULL) return@forEachIndexed
                if (itemIndex > 0) {
                    content.put(JSONObject().put("tag", "span")
                        .put("style", JSONObject().put("color", "var(--secondary)"))
                        .put("content", " | "))
                }
                val unwrapped = (item as? JSONObject)
                    ?.takeIf { it.optString("type") == "structured-content" }
                    ?.opt("content")
                    ?: item
                content.put(unwrapped)
            }
        } else {
            items.forEach { item -> if (item != null && item != JSONObject.NULL) content.put(item) }
        }
    }
    if (content.length() == 0) return null
    return JSONObject().put("type", "structured-content")
        .put("content", JSONObject().put("tag", "span").put("content", content))
        .toString()
}

/**
 * `+ -었- + -다고 하다 + -더- + -ㄴ데 ▸`: the forms the word used, hyphens and plus signs muted.
 * [lemma] is shown first when the card's headword is another word; [lead] starts the line with `+`
 * because it goes on from a lemma. Each `+ part` stays on one line when the chain wraps.
 */
private fun NativeCardBuilder.morphemeChain(lemma: String?, lead: Boolean, parts: List<MorphemePart>, arrow: String?) {
    if (lemma != null) element("span", "morpheme-lemma") { text(lemma) }
    parts.forEachIndexed { i, part ->
        if (i > 0 || lemma != null) text(" ")
        element("span", "morpheme-unit") {
            if (i > 0 || lead) element("span", "morpheme-plus") { text("+ ") }
            morphemeForm(part.form, part.unwritten)
            if (arrow != null && i == parts.lastIndex) element("span", "morpheme-arrow") { text(" $arrow") }
        }
    }
}

/** `-었-` with its hyphens muted; an unwritten part (the Korean copula `(이)`) muted whole. */
private fun NativeCardBuilder.morphemeForm(form: String, unwritten: Boolean) {
    if (unwritten) {
        element("span", "morpheme-unwritten") { text(form) }
        return
    }
    val before = if (form.length > 1 && form.startsWith("-")) "-" else ""
    val after = if (form.length > 2 && form.endsWith("-")) "-" else ""
    if (before.isNotEmpty()) element("span", "morpheme-hyphen") { text(before) }
    element("span", "morpheme-part") { text(form.substring(before.length, form.length - after.length)) }
    if (after.isNotEmpty()) element("span", "morpheme-hyphen") { text(after) }
}

/** A breakdown tag, coloured like the dictionaries' own tags of its category. */
private fun NativeCardBuilder.morphemeTag(tag: MorphemeTag) {
    element("span", "tag morpheme-tag") {
        tag.category?.let { attribute("data-category", it) }
        element("span", "tag-label") { text(tag.label) }
    }
}

/**
 * One expanded row: the full pattern and its meaning, then its kind and notes. The whole row
 * opens the morpheme's dictionary entry when a dictionary has one.
 */
private fun NativeCardBuilder.morphemeRow(part: MorphemePart, inner: Boolean) {
    val classes = buildString {
        append("morpheme-row")
        if (inner) append(" morpheme-inner")
    }
    val lookup = part.lookup
    element(if (lookup != null) "a" else "div", classes) {
        if (lookup != null) attribute("href", "?query=" + URLEncoder.encode(lookup, "UTF-8"))
        element("div", "morpheme-line") {
            element("span", if (lookup != null) "morpheme-pattern morpheme-link" else "morpheme-pattern") { text(part.pattern) }
            if (part.gloss.isNotBlank()) element("span", "morpheme-gloss") { text(part.gloss) }
        }
        element("div", "morpheme-kind") { text((listOf(part.kind) + part.notes).joinToString(" \u00b7 ")) }
    }
    part.inner.forEach { morphemeRow(it, inner = true) }
}

private fun NativeCardBuilder.pitchImage(morae: List<String>, high: BooleanArray, color: String) {
    val slots = morae.size
    if (slots == 0) return
    fun isHigh(i: Int) = high.getOrElse(i) { false }
    val points = (0 until slots).joinToString(" L") { i ->
        "${i * 50 + 25} ${if (isHigh(i)) 25 else 75}"
    }
    val tailX = slots * 50 + 25
    val tailY = if (isHigh(slots)) 25 else 75
    val lastX = (slots - 1) * 50 + 25
    val lastY = if (isHigh(slots - 1)) 25 else 75
    val dots = (0 until slots).joinToString("") { i ->
        val x = i * 50 + 25
        val y = if (isHigh(i)) 25 else 75
        if (isHigh(i) && !isHigh(i + 1)) {
            "<circle cx='$x' cy='$y' r='15' fill='none' stroke='$color' stroke-width='5'/>" +
                "<circle cx='$x' cy='$y' r='5' fill='$color'/>"
        } else {
            "<circle cx='$x' cy='$y' r='15' fill='$color' stroke='$color' stroke-width='5'/>"
        }
    }
    /* base.css sizes the WebView's inline SVG with height:1.2em and lets the 50*n viewBox
       supply the width, so a 3-mora graph is 2.4em wide. The card chrome is compiled without
       base.css, so the same 2.4em/1.2em box is requested here in em units; sizing it in px
       made the graph resolve against the container default and fill the whole column. */
    val svg = "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 ${50 * (slots + 1)} 100'>" +
        "<path d='M$points' fill='none' stroke='$color' stroke-width='5'/>" +
        "<path d='M$lastX $lastY L$tailX $tailY' fill='none' stroke='$color' stroke-width='5'" +
        " stroke-dasharray='5 5'/>" +
        "<path d='M0 13 L15 -13 L-15 -13 Z' fill='none' stroke='$color' stroke-width='5'" +
        " transform='translate($tailX,$tailY)'/>" +
        dots + "</svg>"
    element("img") {
        property("path", "data:image/svg+xml;base64," + Base64.encodeToString(svg.toByteArray(), Base64.NO_WRAP))
        property("width", (0.6 * (slots + 1)).toString()); property("height", "1.2"); property("sizeUnits", "em")
        text("")
    }
}

@Composable
internal fun NativeTermCardContent(model: NativeTermCard, profile: AnkiProfile,
    onAnkiLookup: ((Int, Int?, String?, String?, Boolean) -> Unit)?,
    onRecursiveLookup: ((String, String?, Int?, Float?, Float?, String?) -> Unit)?,
    audioEnabled: Boolean, autoplay: Boolean, accent: Color, onBg: Color,
    onTextSelectionActiveChange: ((Boolean) -> Unit)? = null,
    onSelectionControllerChanged: ((NativeSelectionController?) -> Unit)? = null,
    cardStates: MutableMap<Int, NativeCardUiState>? = null) {
    val persisted = remember(model, cardStates) { cardStates?.get(model.index) }
    var open by remember(model, cardStates) { mutableStateOf(persisted?.open ?: model.initiallyOpen) }
    var processDetails by remember(model, cardStates) { mutableStateOf(persisted?.processDetails ?: model.initialDetails) }
    var selected by remember(model, cardStates) { mutableStateOf<String?>(persisted?.selected) }
    var selectedText by remember(model) { mutableStateOf<String?>(null) }
    var detailsState by remember(model, cardStates) { mutableStateOf<Map<Int, Set<Int>>>(persisted?.detailsState ?: emptyMap()) }
    val detailsCache = remember(model) {
        java.util.concurrent.ConcurrentHashMap<Pair<Int, Set<Int>>, NativeGlossaryDocument>()
    }
    var document by remember(model) { mutableStateOf(model.initial) }
    var ready by remember(model) { mutableStateOf(model.documents) }

    fun persistUiState(
        nextOpen: Set<Int> = open,
        nextProcess: Boolean = processDetails,
        nextSelected: String? = selected,
        nextDetails: Map<Int, Set<Int>> = detailsState,
    ) {
        val store = cardStates ?: return
        if (nextOpen == model.initiallyOpen && nextProcess == model.initialDetails && nextSelected == null && nextDetails.isEmpty()) {
            store.remove(model.index)
        } else {
            store[model.index] = NativeCardUiState(nextOpen, nextProcess, nextSelected, nextDetails)
        }
    }

    fun initialOpenDetails(pieceIndex: Int): Set<Int> {
        val piece = model.pieces.getOrNull(pieceIndex) ?: return emptySet()
        val source = ready[piece.nodes] ?: model.documents[piece.nodes] ?: return emptySet()
        return source.details.filter { it.open }.mapTo(HashSet()) { it.index }
    }

    LaunchedEffect(model, open, processDetails, selected, detailsState) {
        if (open == model.initiallyOpen && processDetails == model.initialDetails && selected == null && detailsState.isEmpty() &&
            document === model.initial) return@LaunchedEffect
        val snapshot = ready
        val wantedOpen = open
        val wantedDetails = processDetails
        val wantedSelection = selected
        val wantedDetailsState = detailsState
        val result = withContext(glossaryPreparationDispatcher) {
            val caller = currentCoroutineContext()
            val preparedDocuments = IdentityHashMap<List<StructuredNode>, NativeGlossaryDocument>().apply { putAll(snapshot) }
            val missing = model.pieces.filter { it.visible(wantedOpen, wantedDetails) && !preparedDocuments.containsKey(it.nodes) }
            if (missing.isNotEmpty()) NativeCoreCompiler(model.layout.density, model.layout.direction, model.layout.resolver,
                model.layout.secondary, model.layout.border, fontFiles = model.layout.fontFiles,
                language = model.layout.language, compactGlossary = model.layout.compactGlossary,
                defaultFontFamily = model.layout.defaultFontFamily, eInkMode = model.layout.eInk).use { core ->
                val prepared = core.prepareBatch(missing.map { NativeDrawingInput(nativeCoreRaw(it.nodes), it.css.nativeSourceCss,
                    it.width, it.nodes, it.css, it.definitionIndex) }, model.layout.style, dark = model.appearance.isDark,
                    checkCancellation = { caller.ensureActive() })
                missing.forEachIndexed { i, part -> preparedDocuments[part.nodes] = prepared[i] }
            }
            val detailsDocuments = HashMap<Int, NativeGlossaryDocument>()
            for ((pieceIndex, openSet) in wantedDetailsState) {
                val piece = model.pieces.getOrNull(pieceIndex) ?: continue
                val key = pieceIndex to openSet
                detailsCache[key]?.let { detailsDocuments[pieceIndex] = it; continue }
                NativeCoreCompiler(model.layout.density, model.layout.direction, model.layout.resolver,
                    model.layout.secondary, model.layout.border, fontFiles = model.layout.fontFiles,
                    language = model.layout.language, compactGlossary = model.layout.compactGlossary,
                    openDetails = openSet.sorted().toIntArray(),
                    defaultFontFamily = model.layout.defaultFontFamily, eInkMode = model.layout.eInk).use { core ->
                    val prepared = core.prepareBatch(listOf(NativeDrawingInput(nativeCoreRaw(piece.nodes),
                        piece.css.nativeSourceCss, piece.width, piece.nodes, piece.css, piece.definitionIndex)), model.layout.style,
                        dark = model.appearance.isDark, checkCancellation = { caller.ensureActive() }).single()
                    detailsCache[key] = prepared
                    detailsDocuments[pieceIndex] = prepared
                }
            }
            preparedDocuments to model.assemble(preparedDocuments, wantedOpen, wantedDetails, wantedSelection, detailsDocuments)
        }
        ready = result.first
        document = result.second
    }
    val sink = rememberUpdatedState(onRecursiveLookup)
    val lookup = remember(model) { { text: String -> sink.value?.invoke(text, null, null, null, null, "term"); Unit } }
    Box(Modifier.fillMaxWidth()) {
        NativeDocumentContent(document, model.card.expression, lookup, onAction = { node ->
            val action = node.attributes.properties["cardAction"].orEmpty()
            if (action == "process") {
                val next = !processDetails
                processDetails = next
                persistUiState(nextProcess = next)
            } else if (action.startsWith("group:")) {
                val group = action.substringAfter(':').toInt()
                val next = if (group in open) open - group else open + group
                open = next
                persistUiState(nextOpen = next)
            }
        }, onLongAction = { node ->
            node.attributes.properties["cardAction"]?.removePrefix("group:")?.toIntOrNull()?.let { group ->
                val name = model.card.dictGroups[group].dictName
                val next = if (selected == name) null else name
                selected = next
                persistUiState(nextSelected = next)
            }
        }, onKanjiLookup = { text -> sink.value?.invoke(text, null, null, null, null, "kanji") },
            onRecursiveLookup = { hit -> hit.lookup?.let { text ->
                sink.value?.invoke(text, hit.sentence, hit.sentenceOffset, hit.tapX, hit.tapY, if (hit.kanji) "kanji" else "term")
            } },
            onDetails = { details ->
                val pieceIndex = details.pieceIndex
                if (pieceIndex >= 0) {
                    val baseline = initialOpenDetails(pieceIndex)
                    val current = detailsState[pieceIndex] ?: baseline
                    val nextSet = if (details.index in current) current - details.index else current + details.index
                    val nextMap = if (nextSet == baseline) detailsState - pieceIndex else detailsState + (pieceIndex to nextSet)
                    detailsState = nextMap
                    persistUiState(nextDetails = nextMap)
                }
            },
            onTextSelectionChanged = { text ->
                selectedText = text
                onTextSelectionActiveChange?.invoke(!text.isNullOrEmpty())
            },
            onSelectionControllerChanged = onSelectionControllerChanged)
        val headHeight = with(model.layout.density) { model.documents.getValue(model.pieces.first().nodes).height.toDp() }
        val chromeStyle = model.chromeStyle
        val btnSize = (chromeStyle.actionBtnSizeDp ?: 28f).dp
        val iconSize = (chromeStyle.actionIconSizeDp ?: 20f).dp
        val btnGap = (chromeStyle.iconGroupGapDp ?: 2f).dp
        val btnColor = chromeStyle.actionBtnColor ?: onBg
        val topOffset = if (model.index == 0) {
            (chromeStyle.entryPadTopDp ?: 10f).dp
        } else {
            ((chromeStyle.entrySepMarginTopDp ?: 2f) + (chromeStyle.entrySepWidthDp ?: 2f) + (chromeStyle.entrySepPadTopDp ?: 10f)).dp
        }
        /* Chrome follows the drawing by one frame: the first composition of a card then only builds
           the native view, which is what the popup must show; the audio and Anki controls arrive on
           the next frame instead of delaying the first draw. */
        var chrome by remember(model) { mutableStateOf(false) }
        LaunchedEffect(model) { androidx.compose.runtime.withFrameNanos { }; chrome = true }
        if (chrome && !chromeStyle.iconGroupHidden && headHeight > 0.dp) Row(
            modifier = Modifier.align(Alignment.TopEnd).offset(y = topOffset + ((headHeight - btnSize) / 2).coerceAtLeast(0.dp)),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(btnGap),
        ) {
            if (onAnkiLookup != null && (!chromeStyle.ankiAddHidden || !chromeStyle.ankiOpenHidden)) {
                TermCardAnkiActions(model.card.resultIndex, model.card.expression,
                    selected, profile.ankiDupAction, onAnkiLookup, btnColor, popupSelection = selectedText,
                    hideAdd = chromeStyle.ankiAddHidden, hideOpen = chromeStyle.ankiOpenHidden,
                    buttonSize = btnSize, iconSize = iconSize, buttonColor = chromeStyle.actionBtnColor)
            }
            if (audioEnabled && !chromeStyle.audioBtnHidden) {
                WordAudioButton(model.card.expression, model.card.reading, accent, btnColor, autoplay,
                    Modifier.size(btnSize), iconSize = iconSize, buttonColor = chromeStyle.actionBtnColor)
            }
        }
    }
}
