package eu.kanade.tachiyomi.ui.dictionary.compose

import android.content.Context
import android.graphics.Typeface
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import chimahon.DictionaryStyle
import chimahon.LookupResult
import chimahon.anki.AnkiProfile
import chimahon.diagnostics.LookupProfiler
import chimahon.novel.data.FontManager
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.createDictionaryTitleSnapshot
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryColorScheme
import eu.kanade.tachiyomi.ui.dictionary.getDictionarySourceTitle
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryTitle
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import tachiyomi.presentation.core.util.collectAsState
import androidx.compose.runtime.getValue
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.IdentityHashMap

private val definitionTagWhitespace = Regex("\\s+")
private val NOOP_PLAN_CALLBACK: (RenderPlan) -> Unit = {}

internal data class DictionaryRenderAppearance(
    val colorScheme: ColorScheme, val isDark: Boolean, val isAmoled: Boolean,
    val seedColor: Int, val bg: Color, val onBg: Color, val accent: Color,
    val secondary: Color, val border: Color, val hover: Color, val variables: Map<String, String>,
    val eInk: Boolean = false,
)

@Composable
internal fun rememberDictionaryRenderAppearance(eInkMode: Boolean): DictionaryRenderAppearance {
    val environment = LocalDictionaryRenderEnvironment.current
    val prefs = remember { Injekt.get<DictionaryPreferences>() }
    val themeMode by prefs.themeMode().collectAsState()
    val customColor by prefs.customColor().collectAsState()
    val uiPrefs = remember { Injekt.get<UiPreferences>() }
    val appThemeMode by uiPrefs.themeMode().collectAsState()
    val seed = environment?.seedColor ?: if (customColor != 0) customColor else uiPrefs.colorTheme().get()
    val systemDark = isSystemInDarkTheme()
    val appDark = when (appThemeMode) {
        eu.kanade.domain.ui.model.ThemeMode.DARK -> true
        eu.kanade.domain.ui.model.ThemeMode.LIGHT -> false
        eu.kanade.domain.ui.model.ThemeMode.SYSTEM -> systemDark
    }
    val amoled = environment?.amoled ?: (themeMode == "pure_black")
    val dark = environment?.dark ?: when (themeMode) {
        "app" -> appDark
        "dark", "pure_black" -> true
        "light" -> false
        else -> if (customColor != 0 && !eInkMode) Color(seed).luminance() < 0.5f else systemDark
    }
    return remember(dark, amoled, seed, eInkMode) {
        val colors = getDictionaryColorScheme(dark, amoled, seed)
        val fg = if (eInkMode) { if (dark) Color.White else Color.Black } else colors.onSurface
        DictionaryRenderAppearance(colors, dark, amoled, seed,
            if (eInkMode) { if (dark) Color.Black else Color.White } else if (amoled && dark) Color.Black else colors.surface,
            fg, if (eInkMode) fg else colors.primary, if (eInkMode) fg else colors.onSurfaceVariant,
            if (eInkMode) fg else if (amoled && dark) Color.White.copy(alpha = 0.10f) else colors.outlineVariant,
            if (eInkMode) { if (dark) Color.Black else Color.White } else if (amoled && dark) Color.White.copy(alpha = 0.07f) else colors.surfaceVariant,
            dictionaryThemeVars(colors, dark, amoled), eInkMode)
    }
}

@Composable
internal fun rememberDictionaryPlanBuilder(width: Int, fontSize: Int, eInkMode: Boolean,
    customCss: String, profile: AnkiProfile, groupTerms: Boolean,
    cardOptions: NativeCardOptions = NativeCardOptions(),
    suppliedAppearance: DictionaryRenderAppearance? = null,
    compactGlossary: Boolean = false,
    compactTags: Boolean = false): DictionaryPlanBuilder {
    val context = LocalContext.current
    val environment = LocalDictionaryRenderEnvironment.current
    val appearance = suppliedAppearance ?: rememberDictionaryRenderAppearance(eInkMode)
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val resolver = LocalFontFamilyResolver.current
    val prefs = remember { Injekt.get<DictionaryPreferences>() }
    val fontFamily by prefs.fontFamily().collectAsState()
    val customFont = remember(context, fontFamily) {
        FontManager.getFontFile(context, fontFamily)
            ?.takeIf { runCatching { Typeface.createFromFile(it) }.isSuccess }
    }
    val fontFiles = customFont?.let { listOf(it.absolutePath to 0) } ?: emptyList()
    val isSystemSerif = fontFamily == "System Serif"
    val defaultFontFamily = if (isSystemSerif) "serif" else "sans-serif"
    val customFamily = remember(customFont, isSystemSerif) {
        customFont?.let { runCatching { FontFamily(Font(it)) }.getOrNull() }
            ?: if (isSystemSerif) FontFamily.Serif else null
    }
    val language = nativeLanguageTag(profile.languageCode)
    return remember(context, environment, appearance, density, direction, resolver, width, fontSize, customCss, profile, groupTerms, cardOptions, fontFamily, customFont, customFamily, defaultFontFamily, compactGlossary, compactTags) {
        DictionaryPlanBuilder(context, appearance,
            NativeGlossaryLayoutContext(dictionaryBaseStyle(appearance.onBg, fontSize, customFamily), density, direction,
                resolver, appearance.secondary, appearance.border, width, fontFiles, language, customFamily,
                compactGlossary, compactTags, defaultFontFamily, eInk = eInkMode), customCss, profile, groupTerms, cardOptions) { name ->
            if (environment == null) getDictionaryTitle(context, name) else environment.dictionaryTitles[name] ?: name
        }
    }
}

/** One lookup's job; no cross-term cache and no mutable renderer resources cross worker threads. */
class DictionaryPlanPreparation internal constructor(
    private val builder: DictionaryPlanBuilder, private val results: List<LookupResult>,
    private val styles: List<DictionaryStyle>, private val entryJsons: List<String>?,
    private val task: Deferred<Result<RenderPlan>>,
    internal val planId: Long = 0L,
) {
    internal fun matches(builder: DictionaryPlanBuilder, results: List<LookupResult>, styles: List<DictionaryStyle>, entryJsons: List<String>?) =
        this.builder.compatible(builder) && this.results === results && this.styles == styles && this.entryJsons == entryJsons && !task.isCancelled
    internal suspend fun await(): RenderPlan = task.await().getOrThrow()
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    internal fun ready(): RenderPlan? = if (task.isCompleted && !task.isCancelled) task.getCompleted().getOrNull() else null
    internal fun cancel() = task.cancel()

    internal fun mismatchReasons(builder: DictionaryPlanBuilder, results: List<LookupResult>, styles: List<DictionaryStyle>, entryJsons: List<String>?) = buildList {
        addAll(this@DictionaryPlanPreparation.builder.differences(builder))
        if (this@DictionaryPlanPreparation.results !== results) add("resultsIdentity")
        if (this@DictionaryPlanPreparation.styles != styles) add("styles")
        if (this@DictionaryPlanPreparation.entryJsons != entryJsons) add("entryJsons")
        if (task.isCancelled) add("cancelled")
    }
}

/** One live history frame owns its preparation, including environment-triggered replacements. */
class DictionaryPlanSlot internal constructor(private val scope: CoroutineScope,
    private var preparation: DictionaryPlanPreparation? = null) {
    /** First card published before the plan is complete; the popup shows it while it waits. */
    internal val partial = androidx.compose.runtime.mutableStateOf<RenderPlan?>(null)
    /** Counted down by DictionaryEntryCompose once Card 0 paints so remaining cards don't contend. */
    internal val firstFrame = java.util.concurrent.CountDownLatch(1)
    internal fun current(): DictionaryPlanPreparation? = preparation
    internal fun matching(builder: DictionaryPlanBuilder, results: List<LookupResult>,
        styles: List<DictionaryStyle>, entryJsons: List<String>?): DictionaryPlanPreparation? =
        preparation?.takeIf { it.matches(builder, results, styles, entryJsons) }

    internal fun start(builder: DictionaryPlanBuilder, results: List<LookupResult>, styles: List<DictionaryStyle>,
        id: Long, entryJsons: List<String>?,
        onPartial: (RenderPlan) -> Unit = {},
        firstFrame: java.util.concurrent.CountDownLatch = this.firstFrame,
        onComplete: (RenderPlan) -> Unit = NOOP_PLAN_CALLBACK,
        viewportHeightPx: Int = 0): DictionaryPlanPreparation {
        matching(builder, results, styles, entryJsons)?.let { return it }
        preparation?.cancel()
        return builder.start(scope, results, styles, id, entryJsons,
            onPartial = { published -> partial.value = published; onPartial(published) },
            firstFrame,
            onComplete = onComplete,
            viewportHeightPx = viewportHeightPx).also { preparation = it }
    }

    internal fun cancel() {
        firstFrame.countDown()
        preparation?.cancel()
    }
}

internal class DictionaryPlanBuilder(
    private val context: Context, val appearance: DictionaryRenderAppearance,
    val layout: NativeGlossaryLayoutContext, private val customCss: String,
    private val profile: AnkiProfile, private val groupTerms: Boolean,
    private val cardOptions: NativeCardOptions = NativeCardOptions(),
    private val resolveTitle: (String) -> String,
) {
    fun differences(other: DictionaryPlanBuilder): List<String> = buildList {
        if (context !== other.context) add("contextIdentity")
        if (appearance.variables != other.appearance.variables) add("themeVariables")
        if (customCss != other.customCss) add("customCss")
        if (profile != other.profile) add("profile")
        if (groupTerms != other.groupTerms) add("groupTerms")
        if (cardOptions != other.cardOptions) add("cardOptions")
        if (layout.style != other.layout.style) add("textStyle")
        if (layout.density != other.layout.density) add("density")
        if (layout.direction != other.layout.direction) add("direction")
        if (layout.resolver !== other.layout.resolver) add("fontResolverIdentity")
        if (layout.viewportWidth != other.layout.viewportWidth) add("width:${layout.viewportWidth}->${other.layout.viewportWidth}")
        if (layout.secondary != other.layout.secondary) add("secondaryColor")
        if (layout.border != other.layout.border) add("borderColor")
        if (layout.fontFiles != other.layout.fontFiles) add("fontFiles")
        if (layout.language != other.layout.language) add("language")
        if (layout.defaultFontFamily != other.layout.defaultFontFamily) add("defaultFontFamily")
        if (layout.compactGlossary != other.layout.compactGlossary) add("compactGlossary")
        if (layout.compactTags != other.layout.compactTags) add("compactTags")
    }

    fun compatible(other: DictionaryPlanBuilder): Boolean = context === other.context &&
        appearance.variables == other.appearance.variables && customCss == other.customCss && profile == other.profile && groupTerms == other.groupTerms && cardOptions == other.cardOptions &&
        layout.style == other.layout.style && layout.density == other.layout.density && layout.direction == other.layout.direction &&
        layout.resolver === other.layout.resolver && layout.viewportWidth == other.layout.viewportWidth &&
        layout.secondary == other.layout.secondary && layout.border == other.layout.border &&
        layout.fontFiles == other.layout.fontFiles && layout.language == other.layout.language &&
        layout.defaultFontFamily == other.layout.defaultFontFamily &&
        layout.compactGlossary == other.layout.compactGlossary && layout.compactTags == other.layout.compactTags

    fun withViewportWidth(widthPx: Int, targetProfile: AnkiProfile = profile): DictionaryPlanBuilder {
        if (layout.viewportWidth == widthPx && profile == targetProfile) return this
        val targetLang = if (profile == targetProfile) layout.language else nativeLanguageTag(targetProfile.languageCode)
        return DictionaryPlanBuilder(
            context = context,
            appearance = appearance,
            layout = NativeGlossaryLayoutContext(
                style = layout.style,
                density = layout.density,
                direction = layout.direction,
                resolver = layout.resolver,
                secondary = layout.secondary,
                border = layout.border,
                viewportWidth = widthPx,
                fontFiles = layout.fontFiles,
                language = targetLang,
                fontFamily = layout.fontFamily,
                compactGlossary = layout.compactGlossary,
                compactTags = layout.compactTags,
                defaultFontFamily = layout.defaultFontFamily,
                eInk = layout.eInk,
            ),
            customCss = customCss,
            profile = targetProfile,
            groupTerms = groupTerms,
            cardOptions = cardOptions,
            resolveTitle = resolveTitle,
        )
    }

    fun start(scope: CoroutineScope, results: List<LookupResult>, styles: List<DictionaryStyle>, id: Long,
        entryJsons: List<String>?,
        onPartial: (RenderPlan) -> Unit = {},
        firstFrame: java.util.concurrent.CountDownLatch = java.util.concurrent.CountDownLatch(0),
        onComplete: (RenderPlan) -> Unit = NOOP_PLAN_CALLBACK,
        viewportHeightPx: Int = 0): DictionaryPlanPreparation {
        val planId = NativeRenderDiagnostics.nextPlanId()
        NativeRenderDiagnostics.mark(id, planId, "plan.queued", "origin=popup-result")
        return DictionaryPlanPreparation(this, results, styles, entryJsons, scope.async(glossaryPrimaryWorker) {
            try {
                val finished = prepare(results, styles, id, entryJsons, planId, onPartial, firstFrame, viewportHeightPx)
                if (onComplete !== NOOP_PLAN_CALLBACK) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        onComplete(finished)
                    }
                }
                Result.success(finished)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
        }, planId)
    }

    suspend fun prepare(results: List<LookupResult>, styles: List<DictionaryStyle>, id: Long,
        entryJsons: List<String>?, planId: Long = NativeRenderDiagnostics.nextPlanId(),
        onPartial: (RenderPlan) -> Unit = {},
        firstFrame: java.util.concurrent.CountDownLatch = java.util.concurrent.CountDownLatch(0),
        viewportHeightPx: Int = 0): RenderPlan {
        NativeRenderDiagnostics.mark(id, planId, "plan.config", "schema=native-cpp-draw-v1 widthPolicy=assigned tablePolicy=allocated-grid rubyLookup=base-only workerLimit=$glossaryWorkerCount popupWidth=${layout.viewportWidth} fontSize=${layout.style.fontSize.value} density=${layout.density.density} fontScale=${layout.density.fontScale} direction=${layout.direction} compact=${layout.compactGlossary} compactTags=${layout.compactTags} results=${results.size}")
        val plan = NativeRenderDiagnostics.elapsed(id, planId, "plan.prepare") {
            val titleMemo = HashMap<String, String>()
            val fastResolveTitle: (String) -> String = { name ->
                titleMemo.getOrPut(name) { resolveTitle(name) }
            }
            val titleSnapshot = createDictionaryTitleSnapshot(context)
            val priority = buildMap {
                profile.dictionaryOrder.forEachIndexed { index, dirName ->
                    val sourceTitle = titleSnapshot.sourceTitle(dirName)
                    putIfAbsent(sourceTitle, index)
                    putIfAbsent(dirName, index)
                }
            }
            val cssMap = NativeRenderDiagnostics.section(id, planId, "plan.css") {
                buildParsedCssMap(styles, customCss, context, appearance.variables)
            }
            // Build Card 0 directly from the leading LookupResult(s) in Kotlin (< 0.5ms) instead of
            // blocking Frame 1 on full 20-card JNI serialization + UTF-8 decode.
            val firstCardEndIndex = if (results.isEmpty()) 0 else if (!groupTerms) 1 else {
                val expr0 = results[0].term.expression
                val read0 = results[0].term.reading
                var end = 1
                while (end < results.size &&
                    results[end].term.expression == expr0 &&
                    results[end].term.reading == read0
                ) {
                    end++
                }
                end
            }
            val hasMoreCards = firstCardEndIndex < results.size
            val card0Term = if (firstCardEndIndex > 0) {
                NativeRenderDiagnostics.elapsed(id, planId, "plan.card0.parse") {
                    buildCards(results.subList(0, firstCardEndIndex), groupTerms, fastResolveTitle, priority, id).firstOrNull()
                }
            } else {
                null
            }
            val documents = IdentityHashMap<List<StructuredNode>, NativeGlossaryDocument>()
            val presentation = ArrayList<TermCardPresentation>(if (results.isEmpty()) 0 else 8)
            val cardPieces = ArrayList<List<NativeCardPiece>>(if (results.isEmpty()) 0 else 8)
            val seen = IdentityHashMap<List<StructuredNode>, Boolean>()
            var glossCount = 0
            val cardCss = cssMap[""] ?: ParsedCss.EMPTY
            val chromeStyle = if (customCss.isBlank()) {
                NativeChromeStyle.defaults(
                    appearance.onBg, appearance.bg, appearance.border,
                    appearance.accent, appearance.colorScheme.onPrimary,
                )
            } else {
                NativeChromeStyle.resolve(
                    css = cardCss.nativeSourceCss,
                    fontSize = layout.style.fontSize.value * layout.density.fontScale,
                    dark = appearance.isDark,
                    eInk = appearance.eInk,
                    compactGlossary = layout.compactGlossary,
                    defaultFg = appearance.onBg,
                    defaultBg = appearance.bg,
                    defaultBorder = appearance.border,
                    defaultAccent = appearance.accent,
                    defaultOnAccent = appearance.colorScheme.onPrimary,
                )
            }
            val useNativeHeaders = !hasCustomHeaderCss(customCss) && styles.none { hasCustomHeaderCss(it.styles) }
            val headerTypeface = if (useNativeHeaders) resolveHeaderTypeface(layout) else null
            val headerTextColor = appearance.onBg.toArgb()

            fun buildAndCollectWork(card: TermCard): ArrayList<GlossaryLayoutWork> {
                val built = buildCard(
                    card, cssMap, layout, profile, cardCss, chromeStyle, cardOptions,
                    fastResolveTitle, useNativeHeaders, headerTypeface, headerTextColor,
                )
                presentation.add(built.shown)
                cardPieces.add(built.pieces)
                val items = ArrayList<GlossaryLayoutWork>()
                for (piece in built.pieces) {
                    val prebuilt = piece.prebuilt
                    if (prebuilt != null) {
                        documents[piece.nodes] = prebuilt
                        continue
                    }
                    if (piece.action == "process-details") continue
                    if (piece.action == "process" && piece.expanded == true) continue
                    if (piece.group >= 0 && piece.expanded != null && piece.expanded != built.groups[piece.group].initiallyExpanded) continue
                    if (seen.put(piece.nodes, true) != null) continue
                    items.add(GlossaryLayoutWork(piece.nodes, piece.dictionary, nativeCoreSourceSize(piece.nodes),
                        piece.css, piece.width, glossCount++, piece.definitionIndex))
                }
                return items
            }

            val planCards = ArrayList<TermCard>(if (card0Term != null) 1 else 0)
            if (card0Term != null) planCards.add(card0Term)

            fun nativeCardsFor(range: IntRange): List<NativeTermCard> = range.map { i ->
                val own = IdentityHashMap<List<StructuredNode>, NativeGlossaryDocument>()
                cardPieces[i].forEach { piece -> documents[piece.nodes]?.let { own[piece.nodes] = it } }
                NativeTermCard(planCards[i], cardPieces[i], presentation[i], layout, own, id, appearance, i, chromeStyle)
            }
            fun planFor(count: Int, cardsOut: List<NativeTermCard>): RenderPlan {
                /* A published plan must own an immutable snapshot: the worker keeps filling
                   `documents` for the final plan. */
                val snapshot = IdentityHashMap<List<StructuredNode>, NativeGlossaryDocument>()
                snapshot.putAll(documents)
                return RenderPlan(entryJsons?.mapNotNull { parseKanjiEntryJson(it) } ?: emptyList(), cssMap,
                    planCards.take(count), snapshot, presentation.take(count), layout,
                    nativeCards = cardsOut, profilingPlanId = planId, chromeStyle = chromeStyle)
            }
            suspend fun prepareWorkParallel(work: List<GlossaryLayoutWork>): List<IdentityHashMap<List<StructuredNode>, NativeGlossaryDocument>> {
                if (work.isEmpty()) return emptyList()
                if (work.size == 1 || glossaryWorkerCount <= 1) {
                    val iterator = work.iterator()
                    return listOf(prepareGlossaryBatch(id, { if (iterator.hasNext()) iterator.next() else null }, layout, planId))
                }
                return coroutineScope {
                    val count = minOf(glossaryWorkerCount, work.size).coerceAtLeast(1)
                    // Balance text, not DOM size. A markup-heavy gloss has a large sourceWeight
                    // with almost no text (124 utf16), while a bucket of small glosses costs far
                    // more; text plus a per-document constant tracks the measured cost.
                    val buckets = List(count) { ArrayList<GlossaryLayoutWork>(work.size / count + 1) }
                    val weights = LongArray(count)
                    for (item in work.sortedByDescending { it.sourceLength }) {
                        val worker = weights.indices.minBy { weights[it] }
                        buckets[worker].add(item)
                        weights[worker] += nativeCoreTextSize(item.nodes) + 1024
                    }
                    buckets.mapIndexed { worker, bucket ->
                        val queued = NativeRenderDiagnostics.now()
                        async(glossaryPreparationDispatcher) {
                            NativeRenderDiagnostics.queueStarted(id, planId, worker, queued)
                            val iterator = bucket.iterator()
                            prepareGlossaryBatch(id, { if (iterator.hasNext()) iterator.next() else null }, layout, planId, worker)
                        }
                    }.awaitAll()
                }
            }
            // Build, compile, and tile-0 pre-rasterize Card 0 on the single pinned `glossaryPrimaryWorker`
            // so C++ thread_local FontCache (FreeType/HarfBuzz/glyph outlines/AGG masks) stays 100% hot
            // across taps and never triggers 4-thread font-open contention or cold-thread preraster spikes.
            var firstNativeCard: NativeTermCard? = null
            if (card0Term != null) {
                val firstWork = NativeRenderDiagnostics.elapsed(id, planId, "plan.work.build") {
                    buildAndCollectWork(card0Term)
                }
                if (firstWork.isNotEmpty()) {
                    kotlinx.coroutines.withContext(glossaryPrimaryWorker) {
                        val firstBatch = NativeRenderDiagnostics.elapsed(id, planId, "plan.first.batch") {
                            val iterator = firstWork.iterator()
                            prepareGlossaryBatch(id, { if (iterator.hasNext()) iterator.next() else null }, layout, planId, workerId = 0)
                        }
                        documents.putAll(firstBatch)
                        // Viewport-sized tile-0 pre-rasterization (like NativeContinuousView): only
                        // rasterize the visible first popup height into pooled bitmaps, never 1800px+.
                        val preRasterBudget = if (viewportHeightPx > 0) {
                            viewportHeightPx.coerceIn(320, 960)
                        } else {
                            (layout.viewportWidth * 1.05f).toInt().coerceIn(500, 880)
                        }
                        val firstVisibleDocs = ArrayList<Pair<NativeGlossaryDocument, Int>>()
                        var budgetLeft = preRasterBudget
                        for (item in firstWork) {
                            if (budgetLeft <= 0) break
                            val doc = documents[item.nodes] ?: continue
                            val slice = minOf(doc.height, budgetLeft)
                            if (slice > 0) {
                                firstVisibleDocs.add(doc to slice)
                                budgetLeft -= slice
                            }
                        }
                        if (firstVisibleDocs.isNotEmpty()) {
                            NativeRenderDiagnostics.elapsed(id, planId, "plan.first.preraster") {
                                for ((doc, slice) in firstVisibleDocs) {
                                    doc.preRasterize(slice)
                                }
                            }
                        }
                    }
                }
                NativeRenderDiagnostics.mark(id, planId, "plan.first.ready", "documents=${documents.size}")
                if (hasMoreCards) {
                    val card0 = nativeCardsFor(0..0).single()
                    firstNativeCard = card0
                    val partialPlan = planFor(1, listOf(card0))
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        onPartial(partialPlan)
                    }
                    /* Let Card 0 reach the screen before parsing & compiling Cards 1..N. */
                    if (firstFrame.count > 0) {
                        firstFrame.await(150, java.util.concurrent.TimeUnit.MILLISECONDS)
                    }
                }
            }
            if (hasMoreCards) {
                val tailCards = NativeRenderDiagnostics.elapsed(id, planId, "plan.cards_parse") {
                    buildCards(results.subList(firstCardEndIndex, results.size), groupTerms, fastResolveTitle, priority, id)
                        .map { tc ->
                            tc.copy(resultIndex = if (tc.resultIndex >= 0) tc.resultIndex + firstCardEndIndex else -1)
                        }
                }
                planCards.addAll(tailCards)
            }
            val remaining = if (planCards.size > 1) {
                val out = ArrayList<GlossaryLayoutWork>()
                for (i in 1 until planCards.size) {
                    out.addAll(buildAndCollectWork(planCards[i]))
                }
                out
            } else {
                emptyList()
            }
            val batches = if (remaining.isEmpty()) emptyList() else
                NativeRenderDiagnostics.elapsed(id, planId, "plan.batches.await") {
                    prepareWorkParallel(remaining)
                }
            NativeRenderDiagnostics.section(id, planId, "plan.documents.merge") {
                for (batch in batches) documents.putAll(batch)
            }
            NativeRenderDiagnostics.mark(id, planId, "plan.work", "documents=${documents.size} glosses=$glossCount batches=${batches.size} scheduling=text-weight")
            val nativeCards = NativeRenderDiagnostics.section(id, planId, "plan.native.cards") {
                val reused = firstNativeCard
                if (reused != null && planCards.size > 1) {
                    buildList(planCards.size) {
                        add(reused)
                        addAll(nativeCardsFor(1 until planCards.size))
                    }
                } else {
                    nativeCardsFor(planCards.indices)
                }
            }
            NativeRenderDiagnostics.section(id, planId, "plan.assemble") {
                planFor(planCards.size, nativeCards)
            }
        }
        NativeRenderDiagnostics.section(id, planId, "plan.diagnostics.flush") { LookupProfiler.flush() }
        NativeRenderDiagnostics.mark(id, planId, "plan.ready")
        return plan
    }
}

private class BuiltCard(
    val shown: TermCardPresentation,
    val groups: List<GlossaryPresentation>,
    val pieces: List<NativeCardPiece>,
)

/** One card's presentation and native pieces; independent of every other card. */
private fun buildCard(card: TermCard, cssMap: Map<String, ParsedCss>,
    layout: NativeGlossaryLayoutContext, profile: AnkiProfile,
    cardCss: ParsedCss, chromeStyle: NativeChromeStyle, cardOptions: NativeCardOptions,
    resolveTitle: (String) -> String,
    useNativeHeaders: Boolean = true,
    headerTypeface: android.graphics.Typeface? = null,
    headerTextColor: Int = layout.style.color.toArgb()): BuiltCard {
    val customOpen = customOpenDictionaryNames(card, profile, resolveTitle)
    val groups = ArrayList<GlossaryPresentation>(card.dictGroups.size)
    for ((groupIndex, group) in card.dictGroups.withIndex()) {
        val expanded = dictionaryInitiallyExpanded(group, groupIndex, profile.dictionaryCollapseMode, customOpen)
        val css = cssMap[group.dictName] ?: cssMap[group.dictName.lowercase()] ?: cssMap[""] ?: ParsedCss.EMPTY
        val width = layout.glossaryWidth(group.glosses.size != 1)
        val seenTags = if (layout.compactTags) HashSet<String>() else null
        val definitionTags = group.glosses.map { gloss ->
            val tags = gloss.definitionTags.split(definitionTagWhitespace).filter { it.isNotBlank() }
            if (seenTags == null) {
                tags.take(8)
            } else {
                // Keep the first occurrence of a repeated tag within this dictionary group.
                val shown = tags.distinct().filter { it !in seenTags }.take(8)
                seenTags.addAll(shown)
                shown
            }
        }
        groups.add(GlossaryPresentation(css, width, expanded, definitionTags))
    }
    val shown = TermCardPresentation(customOpen, groups)
    return BuiltCard(
        shown,
        groups,
        nativeCardPieces(
            card, shown, layout, cardCss, chromeStyle, cardOptions, resolveTitle,
            useNativeHeaders = useNativeHeaders,
            headerTypeface = headerTypeface,
            headerTextColor = headerTextColor,
        ),
    )
}
