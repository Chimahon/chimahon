package eu.kanade.tachiyomi.ui.dictionary.compose

import android.util.Base64
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import chimahon.GlossaryEntry
import chimahon.MorphemePart
import chimahon.MorphemeTag
import chimahon.renderer.DictionaryCore
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URLEncoder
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
    val definitionIndex: Int = 0, val prebuilt: NativeGlossaryDocument? = null)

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
        val sepPadTopPx = if (index > 0) ((chromeStyle.entrySepPadTopDp ?: 6f) * density).roundToInt().coerceAtLeast(0) else 0
        val firstCardTopPx = if (index == 0) ((chromeStyle.entryPadTopDp ?: 4f) * density).roundToInt().coerceAtLeast(0) else sepMarginTopPx + sepHeightPx + sepPadTopPx
        val cardPadBottomPx = ((chromeStyle.entryPadBottomDp ?: 4f) * density).roundToInt().coerceAtLeast(0)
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

private val customHeaderCssPattern = Regex(
    """dictionary-header|dictionary-group|dict-arrow|dict-name-label""",
    RegexOption.IGNORE_CASE,
)

internal fun hasCustomHeaderCss(customCss: String): Boolean =
    customCss.isNotBlank() && customHeaderCssPattern.containsMatchIn(customCss)

internal fun resolveHeaderTypeface(layout: NativeGlossaryLayoutContext): android.graphics.Typeface {
    val base = layout.fontFiles.firstOrNull()?.first?.let { path ->
        runCatching { android.graphics.Typeface.createFromFile(path) }.getOrNull()
    } ?: if (layout.defaultFontFamily == "serif") android.graphics.Typeface.SERIF else android.graphics.Typeface.SANS_SERIF
    return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
        android.graphics.Typeface.create(base, 600, false)
    } else {
        android.graphics.Typeface.create(base, android.graphics.Typeface.BOLD)
    }
}

private fun buildNativeHeaderDocument(
    nodes: List<StructuredNode>,
    css: ParsedCss,
    width: Int,
    title: String,
    expanded: Boolean,
    layout: NativeGlossaryLayoutContext,
    textColor: Int,
    chevronColor: Int,
    typeface: android.graphics.Typeface,
    profilingId: Long = 0L,
): NativeGlossaryDocument {
    val density = layout.density.density
    val fontScale = layout.density.fontScale
    // Match base.css `.dictionary-header { font-size: 0.9em; font-weight: 600; padding: 2px 0 2px 8px; }`
    val textSizePx = (layout.style.fontSize.value * 0.9f * density * fontScale).coerceAtLeast(10f)
    val padVerticalPx = (2f * density).roundToInt().coerceAtLeast(1)
    val chevronGapPx = (3f * density).roundToInt().coerceAtLeast(1)
    val chevronSize = textSizePx * 1.05f
    val availableTextW = (width - (chevronSize + chevronGapPx)).toInt().coerceAtLeast(1)

    val tp = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textSize = textSizePx
        this.typeface = typeface
    }
    val singleW = tp.measureText(title)
    val textHeightPx = if (singleW <= availableTextW || title.isEmpty()) {
        val fm = tp.fontMetrics
        kotlin.math.ceil((fm.descent - fm.ascent).toDouble()).toInt().coerceAtLeast(textSizePx.roundToInt())
    } else {
        android.text.StaticLayout.Builder
            .obtain(title, 0, title.length, tp, availableTextW)
            .setIncludePad(false)
            .build()
            .height
    }
    val contentHeight = maxOf(textHeightPx, kotlin.math.ceil(chevronSize.toDouble()).toInt())
    val totalHeight = (contentHeight + padVerticalPx * 2).coerceAtLeast(1)
    val item = NativeCardHeaderItem(
        x = 0,
        y = 0,
        width = width,
        height = totalHeight,
        title = title,
        expanded = expanded,
        textSizePx = textSizePx,
        textColor = textColor,
        chevronColor = chevronColor,
        typeface = typeface,
        padVerticalPx = padVerticalPx,
        chevronGapPx = chevronGapPx,
    )
    return NativeGlossaryDocument(
        nodes = nodes,
        css = css,
        style = layout.style,
        ancestors = emptyList(),
        density = layout.density,
        direction = layout.direction,
        resolver = layout.resolver,
        secondary = layout.secondary,
        border = layout.border,
        width = width,
        height = totalHeight,
        items = listOf(item),
        profilingId = profilingId,
    )
}

internal fun nativeCardPieces(card: TermCard, presentation: TermCardPresentation,
    layout: NativeGlossaryLayoutContext, cardCss: ParsedCss, chromeStyle: NativeChromeStyle,
    options: NativeCardOptions,
    resolveTitle: (String) -> String = { it },
    useNativeHeaders: Boolean = true,
    headerTypeface: android.graphics.Typeface? = null,
    headerTextColor: Int = layout.style.color.toArgb()): List<NativeCardPiece> {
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
                        breakdown.sameFormOtherPart(alternative).forEach { part ->
                            element("div", "morpheme-kind") {
                                text(listOf(part.kind, part.gloss).filter { it.isNotBlank() }.joinToString(" \u00b7 "))
                            }
                        }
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
                        text(if (expanded) "$summary \u25BE" else "$summary \u25B8")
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
    if (frequencies.isNotEmpty()) add(before = 2, after = 2) {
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
        val shownPitches = pitches.filter { it.second.isNotEmpty() }
        if (shownPitches.isNotEmpty()) add(before = 2) {
            val shown = shownPitches.size
            val compact = shown == 1
            val columns = shown >= 2 && layout.style.fontSize.value <= 22f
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
                        for (rowEntries in shownPitches.chunked(2)) {
                            element("tr") {
                                for ((name, positions) in rowEntries) {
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
                    }
                } else {
                    element("ul", "pronunciation-group-list") {
                        attribute("style", "list-style:none;padding:0;margin:0")
                        for ((name, positions) in shownPitches) {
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
    val resolvedHeaderTypeface = if (useNativeHeaders) (headerTypeface ?: resolveHeaderTypeface(layout)) else null
    val chevronArgb = layout.secondary.toArgb()
    card.dictGroups.forEachIndexed { groupIndex, group ->
        val beforePx = px(if (groupIndex == 0) 2 else 3)
        val afterPx = 0
        if (useNativeHeaders && resolvedHeaderTypeface != null) {
            for (expanded in listOf(true, false)) {
                val markerNodes = listOf<StructuredNode>(StructuredNode.Text(group.title))
                val prebuilt = buildNativeHeaderDocument(
                    nodes = markerNodes,
                    css = css,
                    width = width,
                    title = group.title,
                    expanded = expanded,
                    layout = layout,
                    textColor = headerTextColor,
                    chevronColor = chevronArgb,
                    typeface = resolvedHeaderTypeface,
                )
                parts.add(
                    NativeCardPiece(
                        nodes = markerNodes,
                        css = css,
                        width = width,
                        group = groupIndex,
                        expanded = expanded,
                        left = 0,
                        before = beforePx,
                        after = afterPx,
                        action = "group:$groupIndex",
                        prebuilt = prebuilt,
                    ),
                )
            }
        } else {
            for (expanded in listOf(true, false)) add(group = groupIndex, expanded = expanded,
                before = if (groupIndex == 0) 2 else 3, after = 0, action = "group:$groupIndex") {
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
        }
        val groupInitiallyExpanded = presentation.groups[groupIndex].initiallyExpanded
        if (compact && groupInitiallyExpanded) {
            val combined = compactGlossarySource(group.glosses, layout.compactTags)
            if (combined != null) {
                parts.add(NativeCardPiece(nativeCoreSource(combined), presentation.groups[groupIndex].css,
                    width, group.dictName, groupIndex, true, 0, px(2), px(2), definitionIndex = 1))
                return@forEachIndexed
            }
        }
        group.glosses.forEachIndexed { glossIndex, _ ->
            val defTags = presentation.groups[groupIndex].definitionTags[glossIndex]
            val left = if (group.glosses.size == 1) 0 else multiDefIndentDp
            val glossWidth = (width - px(left)).coerceAtLeast(1)
            if (defTags.isNotEmpty()) add(group = groupIndex, expanded = true, left = left, before = 2, after = 2,
                assignedWidth = glossWidth) {
                element("div", "definition-tag-list") { defTags.forEach { tagChip(it) } }
            }
            parts.add(NativeCardPiece(group.parsedGlosses[glossIndex], presentation.groups[groupIndex].css,
                glossWidth, group.dictName, groupIndex, true, px(left),
                if (defTags.isEmpty()) px(2) else 0, px(2), definitionIndex = glossIndex + 1))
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
